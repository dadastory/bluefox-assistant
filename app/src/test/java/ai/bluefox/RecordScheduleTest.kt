package ai.bluefox

import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RecordScheduleTest {
    private val zone = ZoneId.of("America/New_York")
    private fun schedule(start: String, repeat: String) = RecordSchedule(LocalDateTime.parse(start), zone, repeat)
    private fun millis(value: String) = LocalDateTime.parse(value).atZone(zone).toInstant().toEpochMilli()

    @Test fun oneShotDoesNotRecur() {
        val once = schedule("2026-01-01T09:00", "once")
        assertNull(once.nextAfter(once.first))
    }

    @Test fun lateWeeklyAlarmSkipsMissedWeeks() {
        val weekly = schedule("2026-01-01T09:00", "weekly")
        assertEquals(millis("2026-01-29T09:00"), weekly.nextAfter(millis("2026-01-22T09:00")))
    }

    @Test fun dailyReturnsToOriginalHourAfterSpringGap() {
        val daily = schedule("2026-03-07T02:30", "daily")
        val gap = millis("2026-03-08T03:30")
        assertEquals(gap, daily.nextAfter(daily.first))
        assertEquals(millis("2026-03-09T02:30"), daily.nextAfter(gap))
    }

    @Test fun invalidRepeatAndAmbiguousOrMissingStartAreRejected() {
        assertTrue(runCatching { schedule("2026-01-01T09:00", "hourly") }.isFailure)
        assertTrue(runCatching { schedule("2026-03-08T02:30", "daily") }.isFailure)
        assertTrue(runCatching { schedule("2026-11-01T01:30", "daily") }.isFailure)
    }
}
