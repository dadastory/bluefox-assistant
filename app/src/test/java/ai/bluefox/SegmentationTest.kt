package ai.bluefox

import org.junit.Assert.*
import org.junit.Test

class SegmentationTest {
    @Test fun timeUnitStaysWithNumber() {
        val text = "今天下午三点十五分，记得带上雨伞。"
        assertEquals(listOf(text), SpeechSegments().parts(text).toList())
    }

    @Test fun completeSentenceIsNotCutAfterKnownPrefix() {
        val text = "建议你先检查一下手机的网络连接。"
        assertEquals(listOf(text), SpeechSegments().parts(text).toList())
    }

    @Test fun keepDecimalPercentTogether() {
        val text = "今天设备剩余电量是87.5%，请及时充电。"
        val parts = SpeechSegments().parts(text).toList()
        assertTrue(parts.any { "87.5%" in it })
        assertEquals(text, parts.joinToString(""))
    }

    @Test fun cumulativeChunksDoNotDuplicate() {
        val text = "今天下午三点十五分，记得带上雨伞。建议你先检查一下手机的网络连接。"
        val segments = SpeechSegments()
        val result = buildString {
            for (i in 1..text.length) append(segments.accept(text.take(i)))
            append(segments.accept(text, final=true))
        }
        assertEquals(text, result)
    }
}
