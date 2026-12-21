package ai.bluefox
import android.app.Instrumentation
import android.os.Bundle
import android.os.SystemClock.elapsedRealtimeNanos
class CacheBench : Instrumentation() {
    override fun onCreate(arguments: Bundle?) { start() }
    override fun onStart() {
        val report=StringBuilder()
        fun micros()=elapsedRealtimeNanos()/1000
        for (en in listOf(false,true)) VoiceEngine(targetContext,en).use { v ->
            check(v.cached(listOf("missing"))==null)
            for (clock in listOf(false,true)) {
                val values=(0..40).map { i ->
                    val keys=if (clock) clockClips(i%24,i*7%60,en) else batteryClips(i*7%101,en)
                    val start=micros(); val clip=checkNotNull(v.cached(keys)); val total=micros()-start
                    check(clip.samples.isNotEmpty() && clip.samples.any { it>.01f }); total
                }.sorted()
                report.append("\nen=$en clock=$clock us p50=${values[20]} p95=${values[38]} max=${values.last()}")
            }
        }
        VoiceEngine(targetContext,false,4).use { v ->
            val start=micros();v.warmSpeech();report.append("\nFP32 load=${(micros()-start)/1000}ms ")
            repeat(4) {
                for(line in listOf("手机当前的电量是","手机当前的电量是百分之八十，可以继续正常使用。")) {
                    val t=micros();val clip=v.synthesize(line);val ms=(micros()-t)/1000
                    check(clip.samples.all { it.isFinite() } && clip.samples.any { it>.01f })
                    report.append("$ms/${clip.samples.size*1000L/clip.sampleRate} ")
                }
            }
        }
        finish(-1,Bundle().apply { putString("result",report.toString()) })
    }
}
