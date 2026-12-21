package ai.bluefox

import org.junit.Assert.*
import org.junit.Test

class StreamingTurnTest {
    @Test fun noInputIgnoresDecoderNoise() {
        for (followUp in listOf(false, true)) {
            val turn = StreamingTurn(followUp)
            turn.hypothesis("noise")
            repeat(if (followUp) 199 else 349) { turn.frame(false) }
            assertFalse(turn.done)
            turn.frame(false)
            assertTrue(turn.done)
            assertEquals("", turn.result)
        }
    }

    @Test fun longSpeechThenPauseAndContinueAcrossResets() = with(StreamingTurn(false)) {
        hypothesis("tell")
        repeat(6000) { frame(true); assertFalse(done) }
        hypothesis("tell me")
        repeat(75) { frame(false) }
        assertTrue(waiting)
        seal()
        assertFalse(done)
        assertEquals("", result)
        frame(true)
        assertFalse(waiting)
        hypothesis("the time")
        assertEquals("tell me the time", text)
        repeat(75) { frame(false) }
        seal()
        frame(true)
        hypothesis("现在")
        repeat(75) { frame(false) }
        seal()
        frame(true)
        hypothesis("几点")
        repeat(99) { frame(false) }
        seal()
        assertFalse(done)
        frame(false)
        assertEquals("tell me the time现在几点", result)
    }

    @Test fun lateRevisionNeedsFreshStability() = with(StreamingTurn(false)) {
        frame(true)
        hypothesis("one two")
        repeat(130) { frame(false) }
        hypothesis("one two three")
        repeat(39) { frame(false); hypothesis("one two three") }
        assertFalse(done)
        frame(false)
        assertEquals("one two three", result)
    }

    @Test fun shortAnswerGetsMoreTime() = with(StreamingTurn(false)) {
        frame(true)
        hypothesis("是")
        repeat(100) { frame(false) }
        seal()
        assertFalse(done)
        repeat(35) { frame(false) }
        assertEquals("是", result)
    }

    @Test fun speechWithoutWordsExpiresBlank() = with(StreamingTurn(false)) {
        frame(true)
        repeat(160) { frame(false) }
        assertTrue(done)
        assertEquals("", result)
    }
}
