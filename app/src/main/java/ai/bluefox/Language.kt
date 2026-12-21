package ai.bluefox

import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import java.util.Locale

fun Context.languageChoice(): String = if (Build.VERSION.SDK_INT >= 33) {
    getSystemService(LocaleManager::class.java)?.applicationLocales?.get(0)?.language ?: "system"
} else getSharedPreferences("assistant", Context.MODE_PRIVATE).getString("locale", "system") ?: "system"

fun useEnglish(choice: String, system: String) = (if (choice == "system") system else choice) != "zh"
fun Context.englishFor(choice: String): Boolean {
    val system = if (Build.VERSION.SDK_INT >= 33) getSystemService(LocaleManager::class.java)?.systemLocales
        else resources.configuration.locales
    return useEnglish(choice,system?.get(0)?.language ?: "en")
}
fun Context.translated(choice: String): Context = createConfigurationContext(Configuration().apply {
    setLocale(if (englishFor(choice)) Locale.ENGLISH else Locale.SIMPLIFIED_CHINESE)
})

enum class LocalIntent { TIME, BATTERY }
// Whole-request matching only: conditions, future times and follow-up actions belong to ADK.
private val zhTime = Regex("(?:请问|请告诉我|告诉我|帮我看一下|帮我看看)?(?:现在|当前)?(?:是)?(?:几点(?:了|钟了?|几分)?|时间(?:是多少)?|的时间)(?:啊|呢)?")
private val zhBattery = Regex("(?:请问|请告诉我|告诉我|帮我看一下|帮我看看)?(?:现在|当前)?(?:我的?|这台)?(?:手机)?(?:现在|当前)?(?:还剩多少电量?|还有多少电量?|剩下多少电量?|剩余电量|电量(?:还剩|还有|是|剩余|剩下|剩)?(?:多少)?)(?:啊|呢|了)?")
private val enTime = Regex("(?:time|whattimeisit|what(?:s|is)the(?:current)?time|tellmethetime)(?:rightnow|now)?")
private val enBattery = Regex("(?:(?:what(?:s|is)|tellme|check)?(?:my|the)?(?:phones?)?battery(?:level|percentage|status)?|howmuch(?:battery|charge)(?:doihave|isleft|doesmyphonehave)(?:left)?)(?:now)?")
fun localIntent(input: String, english: Boolean): LocalIntent? {
    val text = input.lowercase().replace(Regex("[\\s，。？,.?!！’']"), "")
    val request = if (english) text.removePrefix("please").removeSuffix("please") else text
    return when {
        (if (english) enTime else zhTime).matches(request) -> LocalIntent.TIME
        (if (english) enBattery else zhBattery).matches(request) -> LocalIntent.BATTERY
        else -> null
    }
}

internal data class LocalReply(val text: String, val clips: List<String> = emptyList())
internal fun clockClips(hour: Int, minute: Int, english: Boolean): List<String> {
    require(hour in 0..23 && minute in 0..59)
    if (!english) return listOf("zh_h$hour", "zh_m$minute")
    val suffix = if (hour < 12) "am" else "pm"
    return listOf("en_h${hour%12}", "en_m$minute$suffix")
}
internal fun batteryClips(n: Int, english: Boolean) = if (n in 0..100)
    listOf((if (english) "en_b" else "zh_b") + n) else emptyList()

private val small = "zero one two three four five six seven eight nine ten eleven twelve thirteen fourteen fifteen sixteen seventeen eighteen nineteen".split(' ')
private val tens = "zero ten twenty thirty forty fifty sixty seventy eighty ninety".split(' ')
fun numberWords(n: Int): String = when {
    n == 100 -> "one hundred"
    n < 20 -> small[n]
    n % 10 == 0 -> tens[n/10]
    else -> "${tens[n/10]} ${small[n%10]}"
}
fun spokenTime(hour: Int, minute: Int): String {
    val h = numberWords((hour+11)%12+1)
    val m = when { minute == 0 -> ""; minute < 10 -> " oh ${numberWords(minute)}"; else -> " ${numberWords(minute)}" }
    return "$h$m " + if (hour < 12) "a m" else "p m"
}
