package ai.bluefox

import android.app.Instrumentation
import android.os.Bundle
import android.os.SystemClock.elapsedRealtime
import java.io.DataInputStream

class CacheBench : Instrumentation() {
    override fun onCreate(args: Bundle?) { start() }
    override fun onStart() {
        val report = StringBuilder()
        fun clip(lang: String): FloatArray {
            val input = DataInputStream(targetContext.assets.open("prompts/${lang}_preview_line.pcm").buffered())
            return input.use {
                val rate=it.readInt()
                val data=FloatArray(it.readInt()) { input.readShort()/32768f }
                FloatArray(data.size*16000/rate) { i -> data[(i.toLong()*rate/16000).toInt()] }
            }
        }
        val zh = clip("zh"); val en = clip("en")
        val begin = elapsedRealtime()
        StreamingInput(targetContext).use { recognizer ->
            recognizer.warm()
            report.append("load_ms=${elapsedRealtime()-begin}\n")
            fun test(name: String, data: FloatArray, cancel: Boolean=false, follow: Boolean=false, engine: StreamingInput=recognizer) {
                val frame=FloatArray(320)
                var offset=0; var updates=0; var active=true; var paused=false; var resumed=false
                val start=elapsedRealtime()
                var caption=""
                val result=engine.recognize({
                    check(offset < data.size+16000*11)
                    frame.fill(0f)
                    if (offset<data.size) data.copyInto(frame,0,offset,minOf(offset+320,data.size))
                    offset+=320
                    frame
                }, {active}, {text,waiting ->
                    caption=text
                    if (text.isNotBlank()) { updates++; if(cancel) active=false }
                    if (paused && !waiting) resumed=true
                    if (waiting) paused=true
                },follow)
                report.append("$name fed=${offset/16}ms wall=${elapsedRealtime()-start}ms updates=$updates resumed=$resumed text=$result\n")
                check(if (cancel || data.isEmpty()) result.isEmpty() else result.isNotBlank() && offset>=data.size && updates>1)
                if (result.isNotEmpty()) check(result==caption)
                if (name=="long") check(resumed)
            }
            test("empty",FloatArray(0)); test("follow",FloatArray(0),follow=true)
            test("cancel",zh,cancel=true); test("zh",zh); test("en",en)
            val pair=zh+FloatArray(24000)+en
            test("long",pair+FloatArray(24000)+pair+FloatArray(24000)+pair+FloatArray(24000)+pair)
            test("continuous",zh+zh+zh+zh+zh+zh+zh)
        }
        finish(-1, Bundle().apply { putString("results", report.toString()) })
    }
}
