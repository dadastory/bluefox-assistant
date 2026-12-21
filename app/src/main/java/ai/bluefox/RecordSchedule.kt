package ai.bluefox

import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit

internal data class RecordSchedule(val anchor: LocalDateTime, val zone: ZoneId, val repeat: String) {
    init {
        require(repeat in setOf("once", "daily", "weekly"))
        require(anchor.year in 1970..2100 && zone.rules.getValidOffsets(anchor).size == 1)
    }

    val first = anchor.atZone(zone).toInstant().toEpochMilli()

    // Skip missed occurrences without drifting past the original wall time after DST changes.
    fun nextAfter(now: Long): Long? {
        if (repeat == "once") return null
        val period = if (repeat == "daily") 1L else 7L
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val days = ChronoUnit.DAYS.between(anchor.toLocalDate(), today).coerceAtLeast(0)
        var candidate = anchor.plusDays(days / period * period)
        while (true) {
            val millis = candidate.atZone(zone).toInstant().toEpochMilli()
            if (millis > now) return millis
            candidate = candidate.plusDays(period)
        }
    }
}
