package ai.bluefox

import android.content.Context
import com.k2fsa.sherpa.onnx.*

/** One background worker per instance. Cancel via active before closing. */
class StreamingInput(context: Context) : AutoCloseable {
    private val assets = context.assets
    private val root = "voice/stream"
    private var closed = false
    private val recognizer = lazy {
        OnlineRecognizer(assets, OnlineRecognizerConfig(
            modelConfig = OnlineModelConfig(
                transducer = OnlineTransducerModelConfig(
                    encoder = "$root/encoder-epoch-99-avg-1.int8.onnx",
                    decoder = "$root/decoder-epoch-99-avg-1.int8.onnx",
                    joiner = "$root/joiner-epoch-99-avg-1.int8.onnx",
                ),
                tokens = "$root/tokens.txt", modelType = "zipformer", numThreads = 2,
            ),
            // Never force a reset mid-word on the default 20 s rule.
            endpointConfig = EndpointConfig(rule3 = EndpointRule(false, 0.8f, 20f)),
        ))
    }
    private val detector = lazy {
        Vad(assets, VadModelConfig(sileroVadModelConfig = SileroVadModelConfig(
            model = "$root/silero_vad.onnx", minSpeechDuration = 0.12f,
            minSilenceDuration = 0.2f, windowSize = 512,
        )))
    }

    @Synchronized fun warm() {
        check(!closed)
        recognizer.value
        detector.value
    }

    // Enrollment keeps its own silence cutoff and original PCM for speaker verification.
    // Tap the same frames for captions without starting another recorder or retaining text.
    @Synchronized internal fun <T> captionFrames(
        active: () -> Boolean, caption: (String) -> Unit,
        capture: ((FloatArray) -> Unit) -> T,
    ): T {
        check(!closed)
        val asr = recognizer.value
        val stream = asr.createStream()
        try {
            return capture { frame ->
                stream.acceptWaveform(frame, 16000)
                while (active() && asr.isReady(stream)) {
                    asr.decode(stream)
                    caption(asr.getResult(stream).text)
                }
            }
        } finally {
            stream.release()
        }
    }

    @Synchronized fun recognize(
        next: () -> FloatArray,
        active: () -> Boolean,
        update: (String, Boolean) -> Unit,
        followUp: Boolean,
    ): String {
        if (!active()) return ""
        warm()
        val asr = recognizer.value
        val vad = detector.value
        val turn = StreamingTurn(followUp)
        val stream = asr.createStream()
        try {
            var speech = false
            val window = FloatArray(512)
            var used = 0
            while (active()) {
                val frame = next()
                if (!active()) return ""
                require(frame.size == 320)
                val before = turn.text
                val waiting = turn.waiting
                val copied = minOf(frame.size, window.size - used)
                frame.copyInto(window, used, 0, copied)
                used += copied
                if (used == window.size) {
                    vad.acceptWaveform(window)
                    speech = vad.isSpeechDetected()
                    while (!vad.empty()) vad.pop()
                    frame.copyInto(window, 0, copied)
                    used = frame.size - copied
                }
                turn.frame(speech)
                // Feed even before VAD fires, preserving quiet onsets. Real trailing
                // silence already exceeds multiple 320 ms decoder chunks at finish.
                stream.acceptWaveform(frame, 16000)
                while (asr.isReady(stream)) {
                    if (!active()) return ""
                    asr.decode(stream)
                    turn.hypothesis(asr.getResult(stream).text)
                    if (turn.waiting && asr.isEndpoint(stream)) {
                        turn.seal()
                        asr.reset(stream)
                    }
                }
                if (!active()) return ""
                if (turn.text != before || turn.waiting != waiting) update(turn.text, turn.waiting)
                // Commit the same stable hypothesis just published to the live caption.
                if (turn.done) return if (active()) turn.result else ""
            }
            return ""
        } finally {
            stream.release()
            vad.reset()
        }
    }

    @Synchronized override fun close() {
        if (closed) return
        closed = true
        if (detector.isInitialized()) detector.value.release()
        if (recognizer.isInitialized()) recognizer.value.release()
    }
}
