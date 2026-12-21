package ai.bluefox

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs

class SpeechTest {
    @Test fun boostsQuietSpeechButDoesNotClip() {
        val samples = floatArrayOf(0f, .04f, -.04f, .08f, -.08f, 1f, -1f) + FloatArray(500) { .04f }
        enhanceSpeech(samples)
        assertEquals(0f, samples[0],0f)
        assertTrue(samples[1] > .10f)
        assertEquals(samples[1],-samples[2],.0001f)
        assertTrue(samples.all { it.isFinite() && abs(it) < 1f })
    }
    @Test fun silenceStaysSilent() {
        val silence = FloatArray(128)
        enhanceSpeech(silence)
        assertTrue(silence.all { it == 0f })
    }
    @Test fun firstPhraseDoesNotWaitForFinalAndIsNotRepeated() {
        val speech = SpeechSegments()
        assertEquals("",speech.accept("你好"))
        assertEquals("",speech.accept("你好，我是"))
        assertEquals("你好，我是小蓝。",speech.accept("你好，我是小蓝。下一句"))
        assertEquals("下一句",speech.accept("你好，我是小蓝。下一句",true))
    }
    @Test fun handlesDecimalsAndMissingFinalPunctuation() {
        val speech = SpeechSegments(true)
        assertEquals("",speech.accept("It's 3.14"))
        assertEquals("It's 3.14.",speech.accept("It's 3.14. Done"))
        assertEquals("Done",speech.accept("It's 3.14. Done",true))
    }
}
