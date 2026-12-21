package ai.bluefox

import org.junit.Assert.assertEquals
import org.junit.Test

class TrainingCaptionsTest {
    @Test fun followsChinesePrefixOnly() {
        assertEquals(0, trainingPrefix("小蓝小蓝", ""))
        assertEquals(2, trainingPrefix("小蓝小蓝", "小蓝，"))
        assertEquals(3, trainingPrefix("小蓝小蓝", "小蓝 小"))
        assertEquals(0, trainingPrefix("小蓝小蓝", "你好小蓝"))
        assertEquals(1, trainingPrefix("小蓝小蓝", "小明"))
    }

    @Test fun preservesEnglishDisplayOffsets() {
        assertEquals(3, trainingPrefix("Hey Blue", "HEY"))
        assertEquals(5, trainingPrefix("Hey Blue", "hey b"))
        assertEquals(8, trainingPrefix("Hey Blue", "heyblue!"))
    }

    @Test fun everyPresetCanFinish() {
        for (english in listOf(false, true)) for (phrase in wakeOptions(english)) {
            assertEquals(phrase.length, trainingPrefix(phrase, phrase))
        }
    }
}
