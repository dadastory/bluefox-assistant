package ai.bluefox

import java.text.BreakIterator
import java.util.Locale
import kotlin.math.abs
import kotlin.math.sqrt

// Measure voiced samples, not the pauses. A soft knee protects peaks without
// scaling a whole phrase down because of a single loud consonant.
internal fun enhanceSpeech(samples: FloatArray) {
    var energy = 0.0
    var count = 0
    for (x in samples) if (abs(x) > .003f) {
        energy += x * x
        count++
    }
    if (count == 0) return
    val gain = (.19 / sqrt(energy / count)).toFloat().coerceIn(1f, 4f)
    for (i in samples.indices) {
        val x = samples[i] * gain
        val excess = abs(x) - .70f
        samples[i] = if (excess <= 0) x else {
            val y = .70f + .27f * (excess / (.27f + excess))
            if (x < 0f) -y else y
        }
    }
}

/** Android implements java.text.BreakIterator with ICU. Each turn owns its iterators. */
internal class SpeechSegments(english: Boolean = false) {
    private val locale = if (english) Locale.US else Locale.SIMPLIFIED_CHINESE
    private val sentences = BreakIterator.getSentenceInstance(locale)
    private val words = BreakIterator.getWordInstance(locale)
    private val lines = BreakIterator.getLineInstance(locale)
    private val budget = if (english) 64 else 24
    private var sent = ""

    // The last ICU boundary is always end-of-input. In an SSE snapshot it may
    // still be the middle of a word, so only commit interior breaks until EOF.
    fun accept(text: String, final: Boolean = false): String {
        if (!text.startsWith(sent)) return ""
        val rest = text.substring(sent.length)
        if (rest.isEmpty()) return ""
        val end = if (final) rest.length else cuts(rest, false).lastOrNull() ?: return ""
        sent = text.substring(0, sent.length + end)
        return rest.take(end).trim()
    }

    fun parts(text: String): Sequence<String> = sequence {
        var start = 0
        for (end in cuts(text, true)) {
            yield(text.substring(start, end))
            start = end
        }
    }

    private fun cuts(text: String, complete: Boolean): Sequence<Int> = sequence {
        sentences.setText(text)
        words.setText(text)
        lines.setText(text)
        var start = sentences.first()
        var end = sentences.next()
        while (end != BreakIterator.DONE) {
            // A budget limits synthesis latency, never defines a cut position.
            // Keep only dictionary word boundaries that are also legal line breaks.
            while (end - start > budget) {
                var cut = lines.preceding(start + budget + 1)
                while (cut > start && !words.isBoundary(cut)) cut = lines.previous()
                if (cut <= start) {
                    cut = lines.following(start)
                    while (cut in (start+1) until end && !words.isBoundary(cut)) cut = lines.next()
                }
                if (cut <= start || cut >= end) break
                yield(cut)
                start = cut
            }
            if (complete || end < text.length) yield(end)
            start = end
            end = sentences.next()
        }
    }
}
