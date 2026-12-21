package ai.bluefox

import android.app.Instrumentation
import android.icu.text.Transliterator
import android.os.Bundle
import android.os.SystemClock.elapsedRealtime
import java.text.BreakIterator
import java.util.Locale

// Debug only. The model scores ICU boundaries; the original text is never rewritten.
internal class PauseProbe(private val weights: Map<String, Double>) {
    private val pinyin = Transliterator.getInstance("Han-Latin; Latin-ASCII; Lower")
    private val words = BreakIterator.getWordInstance(Locale.SIMPLIFIED_CHINESE)
    private val lines = BreakIterator.getLineInstance(Locale.SIMPLIFIED_CHINESE)
    fun split(text: String, threshold: Double = 1.4): List<String> {
        val fallback = SpeechSegments().parts(text).toList()
        if (weights.isEmpty() || text.length < 9 || !text.all { it in '一'..'鿿' }) return fallback
        val phones = pinyin.transliterate(text).split(' ')
        if (phones.size != text.length) return fallback
        words.setText(text); lines.setText(text)
        var best = threshold
        var at = -1
        for (i in 5..minOf(text.length-4,16)) {
            if (!words.isBoundary(i) || !lines.isBoundary(i)) continue
            val w = phones.subList(i-3,i+3)
            var score = weights.getValue("bias") + (weights["index=$i"] ?: 0.0)
            for (j in w.indices) score += weights["$j=${w[j]}"] ?: 0.0
            for (j in 0..4) score += weights["p$j=${w[j]}_${w[j+1]}"] ?: 0.0
            if (score > best) { best=score; at=i }
        }
        return if (at < 0) fallback else listOf(text.take(at),text.drop(at))
    }
}

class CacheBench : Instrumentation() {
    override fun onCreate(args: Bundle?) { start() }
    override fun onStart() {
        val report=StringBuilder()
        val texts=listOf("建议你先检查一下手机的网络连接","今天下午三点十五分记得带上雨伞","如果你需要帮助可以随时联系我","现在已经为你打开了手机上的日历","天气预报显示明天上午可能会下雨","在开始之前请先确认网络连接正常","根据目前的情况我们需要重新安排时间","如果还有其他问题请随时告诉我","请在手机设置中打开麦克风权限","现在可以使用蓝牙耳机播放音乐")
        val t=elapsedRealtime()
        val weights=targetContext.assets.open("pause.txt").bufferedReader().useLines { lines -> lines.associate { it.substringBefore(' ') to it.substringAfter(' ').toDouble() } }
        val probe=PauseProbe(weights)
        val empty=PauseProbe(emptyMap())
        report.append("init=${elapsedRealtime()-t}\n")
        for (line in texts+listOf("The value is 3.14.","现在电量是87.5%")) {
            val fallback=SpeechSegments().parts(line).toList()
            check(empty.split(line)==fallback && probe.split(line,Double.POSITIVE_INFINITY)==fallback)
            val parts=probe.split(line)
            check(parts.joinToString("")==line)
            report.append("$parts\n")
        }
        val start=elapsedRealtime()
        repeat(10) { for (text in texts) probe.split(text) }
        report.append("100 predictions=${elapsedRealtime()-start}ms\n")
        for ((basic,threads) in listOf(false to 4,true to 4,false to 6,false to 5,false to 4)) {
            VoiceEngine(targetContext,false,threads,basic).use { engine ->
                val before=elapsedRealtime();engine.warmSpeech()
                report.append("basic=$basic threads=$threads load=${elapsedRealtime()-before} ")
                repeat(3) {
                    for (line in listOf("你好，我是小蓝。","今天下午三点十五分，记得带上雨伞。")) {
                        val begin=elapsedRealtime();val clip=engine.synthesize(line)
                        val elapsed=elapsedRealtime()-begin
                        check(clip.sampleRate==16000 && clip.samples.all { it.isFinite() } && clip.samples.any { it>.01f })
                        report.append("$elapsed/${clip.samples.size*1000L/clip.sampleRate} ")
                    }
                }
                report.append("\n")
            }
        }
        finish(-1,Bundle().apply { putString("result",report.toString()) })
    }
}
