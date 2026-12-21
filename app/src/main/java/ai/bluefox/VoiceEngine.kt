package ai.bluefox

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.os.SystemClock
import com.k2fsa.sherpa.onnx.*
import kotlin.math.sqrt
import java.io.DataInputStream
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel

/** Blocking. Serialize calls on the audio worker; cancel with active before closing. */
class VoiceEngine(context: Context, private val english: Boolean = false, wakeChoice: String = wakeOptions(english).first(), private val ttsThreads: Int = if (english) 3 else if (android.os.Build.MODEL == "NX1") 6 else 4) : AutoCloseable {
    private companion object {
        const val RATE = 16000
        const val FRAME = RATE / 50 // 20 ms
        const val MATCH = 0.55f
        const val KWS_SUFFIX = "epoch-12-avg-2-chunk-16-left-64.int8.onnx"
    }

    private val assets = context.applicationContext.assets
    private val root = if (english) "voice/en" else "voice"
    private val preset = wakePreset(english, wakeChoice)
    private var closed = false
    private val speaker = lazy {
        SpeakerEmbeddingExtractor(assets, SpeakerEmbeddingExtractorConfig(
            model = "voice/speaker/3dspeaker_speech_campplus_sv_zh_en_16k-common_advanced.onnx",
        ))
    }
    private val spotter = lazy {
        KeywordSpotter(assets, KeywordSpotterConfig(
            modelConfig = OnlineModelConfig(
                transducer = OnlineTransducerModelConfig(
                    encoder = "$root/kws/encoder-$KWS_SUFFIX",
                    decoder = "$root/kws/decoder-$KWS_SUFFIX",
                    joiner = "$root/kws/joiner-$KWS_SUFFIX",
                ), tokens = "$root/kws/tokens.txt", modelType = "zipformer2",
            ),
            keywordsScore = if (english) 2f else 1.5f,
            keywordsThreshold = if (english) 0.15f else 0.25f,
            keywordsFile = preset.keywordsFile,
        ))
    }
    private val input = lazy { StreamingInput(context.applicationContext) }
    fun warmInput() = input.value.warm()
    private val tts = lazy {
        OfflineTts(assets, OfflineTtsConfig(
            model = OfflineTtsModelConfig(
                vits = OfflineTtsVitsModelConfig(
                    model = if (english) "$root/tts/en_US-amy-medium.onnx" else "$root/tts/model.onnx",
                    lexicon = "$root/tts/lexicon.txt",
                    tokens = "$root/tts/tokens.txt",
                ), numThreads = ttsThreads,
            ), ruleFsts = if (english) "" else "voice/tts/phone.fst,voice/tts/date.fst,voice/tts/number.fst,voice/tts/new_heteronym.fst",
        ))
    }

    private fun dot(a: FloatArray, b: FloatArray): Float {
        require(a.size == b.size)
        var sum = 0f
        for (i in a.indices) sum += a[i] * b[i]
        return sum
    }

    private fun unit(vector: FloatArray): FloatArray {
        val norm = sqrt(dot(vector, vector))
        require(norm.isFinite() && norm > 0f) { "无效声纹，请重新录制" }
        return FloatArray(vector.size) { vector[it] / norm }
    }

    private fun embedding(samples: FloatArray): FloatArray {
        val extractor = speaker.value
        val stream = extractor.createStream()
        try {
            stream.acceptWaveform(samples, RATE)
            stream.inputFinished()
            require(extractor.isReady(stream)) { "录音太短" }
            return unit(extractor.compute(stream))
        } finally {
            stream.release()
        }
    }

    fun enroll(samples: List<FloatArray>): FloatArray {
        check(!closed)
        require(samples.size == 3) { "请录制三次唤醒词" }
        val vectors = samples.map {
            require(it.size >= RATE / 2 && voiced(it)) { "录音太短或音量过低" }
            embedding(it)
        }
        for (i in vectors.indices) for (j in 0 until i) {
            require(dot(vectors[i], vectors[j]) >= MATCH) { "声纹不一致，请在安静环境重录" }
        }
        return unit(FloatArray(vectors.first().size) { i -> vectors.sumOf { it[i].toDouble() }.toFloat() })
    }

    @SuppressLint("MissingPermission") // Caller checks RECORD_AUDIO before starting the worker.
    private inline fun <T> microphone(block: (AudioRecord) -> T): T {
        val channel = AudioFormat.CHANNEL_IN_MONO
        val encoding = AudioFormat.ENCODING_PCM_16BIT
        val min = AudioRecord.getMinBufferSize(RATE, channel, encoding)
        check(min > 0) { "不支持 16 kHz 录音" }
        val mic = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE, channel, encoding,
            maxOf(min * 2, RATE * 2))
        try {
            check(mic.state == AudioRecord.STATE_INITIALIZED) { "麦克风初始化失败" }
            mic.startRecording()
            check(mic.recordingState == AudioRecord.RECORDSTATE_RECORDING) { "无法启动麦克风" }
            return block(mic)
        } finally {
            mic.release()
        }
    }

    private class Frames(private val mic: AudioRecord, private val onLevel: (Float) -> Unit) {
        private var energy = 0f
        private var count = 0
        private val pcm = ShortArray(FRAME)
        private val frame = FloatArray(FRAME)
        fun next(): FloatArray {
            var pos = 0
            while (pos < FRAME) {
                val n = mic.read(pcm, pos, FRAME - pos)
                check(n > 0) { "录音中断：$n" }
                pos += n
            }
            for (i in pcm.indices) {
                frame[i] = pcm[i] / 32768f
                energy += frame[i] * frame[i]
            }
            if (++count == 4) { // RMS of four 20 ms frames, with display gain.
                onLevel((sqrt(energy / (4 * FRAME)) * 10f).coerceIn(0f, 1f))
                count = 0
                energy = 0f
            }
            return frame
        }
    }

    private fun voiced(frame: FloatArray) = dot(frame, frame) >= frame.size * 0.006f * 0.006f

    // Allow 5 s to start, keep 160 ms of onset context and stop after 800 ms quiet for enrollment only.
    private fun utterance(frames: Frames, active: () -> Boolean, seconds: Int, feed: (FloatArray) -> Unit): FloatArray {
        val audio = FloatArray((seconds + 5) * RATE)
        var pos = 0
        var start = -1
        var last = 0
        var speech = 0
        while (active() && pos < audio.size) {
            val frame = frames.next()
            feed(frame)
            frame.copyInto(audio, pos)
            if (voiced(frame)) {
                if (start < 0) start = maxOf(0, pos - 8 * FRAME)
                last = pos + FRAME
                speech++
            }
            pos += FRAME
            if (start < 0 && pos >= RATE * 5) break
            if (start >= 0 && (pos - last >= 40 * FRAME || pos - start >= seconds * RATE)) break
        }
        if (!active() || speech < 10) return FloatArray(0)
        return audio.copyOfRange(start, minOf(pos, last + 8 * FRAME))
    }

    fun record(onLevel: (Float) -> Unit, progress: (Int) -> Unit, active: () -> Boolean): FloatArray {
        check(!closed)
        if (!active()) return FloatArray(0)
        var matched = 0
        return input.value.captionFrames(active, { text ->
            val offset = trainingPrefix(preset.display, text)
            if (active() && offset > matched) {
                matched = offset
                progress(offset)
            }
        }) { feed ->
            if (!active()) return@captionFrames FloatArray(0)
            microphone {
                progress(0)
                utterance(Frames(it, onLevel), active, 5, feed)
            }
        }
    }

    private fun awaitOwner(frames: Frames, profile: FloatArray, active: () -> Boolean): Boolean {
        val kws = spotter.value
        val stream = kws.createStream()
        val ring = FloatArray(RATE * 2)
        var pos = 0
        var filled = 0
        try {
            while (active()) {
                val frame = frames.next()
                frame.copyInto(ring, pos)
                pos = (pos + FRAME) % ring.size
                filled = minOf(ring.size, filled + FRAME)
                stream.acceptWaveform(frame, RATE)
                while (kws.isReady(stream)) {
                    kws.decode(stream)
                    val keyword = kws.getResult(stream).keyword.trim()
                    if (keyword.isBlank()) continue
                    kws.reset(stream)
                    if (keyword != preset.label || filled < RATE / 2) continue
                    val wake = FloatArray(filled) { ring[(pos + ring.size - filled + it) % ring.size] }
                    filled = 0
                    if (voiced(wake) && dot(profile, embedding(wake)) >= MATCH) return true
                }
            }
            return false
        } finally {
            stream.release()
        }
    }

    fun awaitWake(profile: FloatArray, active: () -> Boolean): Boolean {
        check(!closed)
        val owner = unit(profile)
        require(owner.size == speaker.value.dim())
        spotter.value
        return active() && microphone { awaitOwner(Frames(it, {}), owner, active) }
    }

    fun capture(follow: Boolean, onReady: () -> Unit, onLevel: (Float) -> Unit,
                update: (String, Boolean) -> Unit, active: () -> Boolean): String {
        check(!closed)
        warmInput()
        if (!active()) return ""
        return microphone { mic ->
            val frames = Frames(mic,onLevel)
            if (!active()) return@microphone ""
            onReady()
            input.value.recognize(frames::next,active,update,follow)
        }
    }

    private val prompts by lazy {
        val language = if (english) "en" else "zh"
        val ctx = context.applicationContext.translated(language)
        listOf(R.string.ack, R.string.unlock_first, R.string.preview_line, R.string.empty_audio,
            R.string.request_timeout, R.string.model_error, R.string.missing_key).associate { id ->
            val name = ctx.resources.getResourceEntryName(id)
            ctx.getString(id) to "prompts/${language}_$name.pcm"
        }
    }
    private var cue: Pair<String, GeneratedAudio>? = null
    internal fun fixed(text: String): GeneratedAudio? {
        val path = prompts[text] ?: return null
        return readClip(path)
    }

    private fun readClip(path: String): GeneratedAudio {
        val bytes = java.nio.ByteBuffer.wrap(assets.open(path).use { it.readBytes() })
        val rate = bytes.int
        val count = bytes.int
        require(rate in 8000..48000 && count in 1..rate*20 && bytes.remaining() == count*2)
        val pcm = bytes.asShortBuffer()
        return GeneratedAudio(FloatArray(count) { pcm.get().toInt()/32768f },rate)
    }

    internal fun cached(keys: List<String>): GeneratedAudio? {
        if (keys.isEmpty()) return null
        return try {
            val parts = keys.map { readClip("local/$it.pcm") }
            val rate = parts.first().sampleRate
            if (parts.any { it.sampleRate != rate }) return null
            if (parts.size == 1) return parts.first()
            val gap = rate / 25
            val samples = FloatArray(parts.sumOf { it.samples.size } + gap * (parts.size-1))
            var offset = 0
            for (part in parts) {
                part.samples.copyInto(samples, offset)
                offset += part.samples.size + gap
            }
            GeneratedAudio(samples,rate)
        } catch (_: java.io.IOException) { null }
          catch (_: IllegalArgumentException) { null }
          catch (_: java.nio.BufferUnderflowException) { null }
    }
    fun warmSpeech() { tts.value }

    internal fun synthesize(part: String): GeneratedAudio {
        val result = tts.value.generate(if (english) part.replace('’', '\'').lowercase().replace(Regex("\\b[0-9]{1,3}\\b")) { m -> m.value.toInt().takeIf { it <= 100 }?.let(::numberWords) ?: m.value } else part)
        enhanceSpeech(result.samples)
        return result
    }

    // Only cache the public wake acknowledgement, never the user's replies.
    fun prepareCue(text: String) {
        check(!closed)
        val generated = fixed(text) ?: synthesize(text)
        check(generated.samples.isNotEmpty())
        cue = text to generated
    }

    fun speak(text: String, keys: List<String> = emptyList(), active: () -> Boolean) {
        check(!closed)
        if (!active()) return
        val clip = cached(keys) ?: cue?.takeIf { it.first == text }?.second ?: fixed(text)
        if (clip != null) {
            Output(active).use { it.write(clip); it.drain() }
        } else runBlocking { stream(active) { emit -> emit(text) } }
    }

    // One turn owns one synthesis producer and one bounded audio consumer across SSE batches.
    suspend fun stream(active: () -> Boolean, produce: suspend (suspend (String) -> Unit) -> Unit) = coroutineScope {
        check(!closed)
        val queue = Channel<GeneratedAudio>(1)
        val player = launch(Dispatchers.IO) {
            Output({ isActive && active() }).use { output ->
                for (clip in queue) if (active()) output.write(clip)
                output.drain()
            }
        }
        try {
            val segmenter = SpeechSegments(english)
            produce { phrase ->
                for (part in segmenter.parts(phrase)) {
                    ensureActive()
                    if (!active()) break
                    if (part.none { it.isLetterOrDigit() }) continue
                    val clip = synthesize(part)
                    if (active() && clip.samples.isNotEmpty()) queue.send(clip)
                }
            }
            queue.close()
            player.join()
        } finally { player.cancel(); queue.cancel() }
    }

    private class Output(val active: () -> Boolean) : AutoCloseable {
        private var track: AudioTrack? = null
        private var written = 0L
        fun write(audio: GeneratedAudio) {
            if (!active()) return
            val player = track ?: AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                    .setSampleRate(audio.sampleRate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setTransferMode(AudioTrack.MODE_STREAM).build().also { track=it; it.play() }
            check(player.sampleRate == audio.sampleRate)
            var pos=0
            while (active() && pos < audio.samples.size) {
                val n=player.write(audio.samples,pos,minOf(1024,audio.samples.size-pos),AudioTrack.WRITE_BLOCKING)
                check(n > 0)
                written += n
                pos += n
            }
        }
        fun drain() {
            val player = track ?: return
            val deadline = SystemClock.elapsedRealtime() + 2000
            while (active() && player.playbackHeadPosition.toLong() < written && SystemClock.elapsedRealtime() < deadline) Thread.sleep(15)
        }
        override fun close() { track?.release() }
    }

    override fun close() {
        if (closed) return
        closed = true
        if (spotter.isInitialized()) spotter.value.release()
        if (speaker.isInitialized()) speaker.value.release()
        if (input.isInitialized()) input.value.close()
        if (tts.isInitialized()) tts.value.release()
    }
}
