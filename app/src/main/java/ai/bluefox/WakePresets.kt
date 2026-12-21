package ai.bluefox

// Each file contains exactly one preset. The decoder tag is also its stable ID.
internal data class WakePreset(val display: String, val keywordsFile: String) {
    val label = display.replace(" ", "")
}

private val chinesePresets = listOf(
    WakePreset("小蓝小蓝", "voice/kws/keywords.txt"),
    WakePreset("你好小蓝", "wake-presets/nihao.txt"),
    WakePreset("蓝狐蓝狐", "wake-presets/lanhu.txt"),
)
private val englishPresets = listOf(
    WakePreset("Hey Blue", "voice/en/kws/keywords.txt"),
    WakePreset("Hi Blue", "wake-presets/hi.txt"),
    WakePreset("Hello Blue", "wake-presets/hello.txt"),
)

private fun presets(english: Boolean) = if (english) englishPresets else chinesePresets

fun wakeOptions(english: Boolean): List<String> = presets(english).map { it.display }

internal fun wakePreset(english: Boolean, choice: String): WakePreset {
    val options = presets(english)
    return options.firstOrNull { it.display == choice } ?: options.first()
}
