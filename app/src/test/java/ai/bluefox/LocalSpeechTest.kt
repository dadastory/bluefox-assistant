package ai.bluefox

import org.junit.Assert.*
import org.junit.Test
import java.io.File

class LocalSpeechTest {
    @Test fun standalone() {
        for (q in listOf("现在几点了？", "请问现在几点钟", "现在的时间")) assertEquals(LocalIntent.TIME,localIntent(q,false))
        for (q in listOf("我手机现在还有多少电？", "剩余电量", "手机还剩多少电量")) assertEquals(LocalIntent.BATTERY,localIntent(q,false))
        assertEquals(LocalIntent.TIME,localIntent("What time is it now?",true))
        assertEquals(LocalIntent.BATTERY,localIntent("How much battery do I have left?",true))
    }
    @Test fun compoundsRemainWithAgent() {
        for (q in listOf("如果电量低于三十请提醒我", "现在几点了，帮我设一个闹钟", "明天几点开会", "查一下电量和时间")) assertNull(localIntent(q,false))
        for (q in listOf("Check my battery and set an alarm", "Tell me the time in Paris", "Battery health", "If battery is low remind me")) assertNull(localIntent(q,true))
    }
    @Test fun mapsEveryMinuteAndLevel() {
        val names=mutableSetOf<String>()
        for (en in listOf(false,true)) {
            val times=mutableSetOf<List<String>>()
            for(h in 0..23) for(m in 0..59) times.add(clockClips(h,m,en))
            assertEquals(1440,times.size)
            times.forEach { names.addAll(it) }
            for(n in 0..100) names.addAll(batteryClips(n,en))
            assertTrue(batteryClips(-1,en).isEmpty())
        }
        assertEquals(418,names.size)
        assertEquals(names,File("src/main/assets/local").listFiles()!!.map { it.nameWithoutExtension }.toSet())
        assertEquals(listOf("en_h0","en_m0am"),clockClips(0,0,true))
        assertEquals(listOf("en_h0","en_m0pm"),clockClips(12,0,true))
    }
}
