package ai.bluefox

import android.Manifest
import android.content.ContentProviderOperation
import android.content.ContentUris
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.CalendarContract
import android.provider.CalendarContract.Calendars
import android.provider.CalendarContract.Events
import android.provider.CalendarContract.Instances
import android.provider.CalendarContract.Reminders
import com.google.adk.kt.tools.BaseTool
import com.google.adk.kt.types.Type
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset

private const val DAY = 86_400_000L

// Date-only inputs denote floating calendar days. The provider stores these at UTC midnight.
private data class Slot(val start: Long, val end: Long, val allDay: Boolean, val zone: ZoneId) {
    fun display(): String = if (allDay) {
        "${LocalDate.ofEpochDay(start / DAY)} → ${LocalDate.ofEpochDay(end / DAY)}"
    } else {
        "${Instant.ofEpochMilli(start).atZone(zone)} → ${Instant.ofEpochMilli(end).atZone(zone)}"
    }

    fun local(ms: Long): Long = if (!allDay) ms else
        LocalDate.ofEpochDay(Math.floorDiv(ms, DAY)).atStartOfDay(zone).toInstant().toEpochMilli()

    fun values(title: String, rule: String? = null) = ContentValues().apply {
        put(Events.TITLE, title)
        put(Events.DTSTART, start)
        put(Events.EVENT_TIMEZONE, if (allDay) "UTC" else zone.id)
        put(Events.ALL_DAY, if (allDay) 1 else 0)
        if (rule == null) put(Events.DTEND, end) else {
            put(Events.RRULE, rule)
            put(Events.DURATION, if (allDay) "P${(end - start) / DAY}D" else "PT${(end - start) / 1000}S")
        }
    }
}

private fun DeviceTools.slot(args: Map<String, Any?>): Slot {
    val zone = ZoneId.systemDefault()
    val start = args.string("start", 16)
    val end = args.string("end", 16)
    val allDay = start.length == 10
    require(end.length == start.length && start.length in listOf(10, 16))
    fun parse(value: String): Long {
        val local = if (allDay) LocalDate.parse(value).atStartOfDay() else LocalDateTime.parse(value)
        require(local.year in 1970..2100)
        val offset = if (allDay) ZoneOffset.UTC else requireNotNull(zone.rules.getValidOffsets(local).singleOrNull())
        return local.toInstant(offset).toEpochMilli()
    }
    val slot = Slot(parse(start), parse(end), allDay, zone)
    require(slot.end - slot.start in 1L..(31 * DAY + 3_600_000L) && slot.local(slot.end) > slot.local(slot.start))
    return slot
}

private fun String.safeLabel() = take(120).map {
    if (it.isISOControl() || it.category == CharCategory.FORMAT || it == '\u2028' || it == '\u2029') ' ' else it
}.joinToString("")

private fun DeviceTools.instances(window: Slot, conflictsOnly: Boolean, skip: Long? = null): String {
    val from = window.local(window.start)
    val until = window.local(window.end)
    // Include UTC day boundaries either side, then filter in local time, end exclusive.
    val uri = Instances.CONTENT_URI.buildUpon().also {
        ContentUris.appendId(it, (from - DAY).coerceAtLeast(0))
        ContentUris.appendId(it, until + DAY)
    }.build()
    val columns = arrayOf(Instances.EVENT_ID, Instances.BEGIN, Instances.END, Instances.ALL_DAY,
        Instances.STATUS, Instances.AVAILABILITY, Instances.RRULE, Instances.RDATE, Instances.TITLE)
    val lines = mutableListOf<String>()
    checkNotNull(context.contentResolver.query(uri, columns, "${Instances.VISIBLE}=1", null, Instances.BEGIN)).use { rows ->
        while (rows.moveToNext()) {
            val id = rows.getLong(0)
            if (id == skip || rows.getInt(4) == Events.STATUS_CANCELED) continue
            if (conflictsOnly && rows.getInt(5) == Events.AVAILABILITY_FREE) continue
            val item = Slot(rows.getLong(1), rows.getLong(2), rows.getInt(3) != 0, window.zone)
            if (item.local(item.start) >= until || item.local(item.end) <= from) continue
            if (conflictsOnly) return context.getString(R.string.cal_overlap)
            if (lines.size == 30) {
                lines.add(context.getString(R.string.cal_more))
                break
            }
            val series = !rows.getString(6).isNullOrEmpty() || !rows.getString(7).isNullOrEmpty()
            val suffix = if (series) context.getString(R.string.cal_series) else ""
            lines.add("#$id ${item.display()} $suffix «${rows.getString(8).orEmpty().safeLabel()}»")
        }
    }
    if (conflictsOnly) return context.getString(R.string.cal_clear)
    return lines.joinToString("\n").ifEmpty { context.getString(R.string.cal_empty) }
}

private data class Destination(val id: Long, val name: String)

// Do not guess between accounts. Let the user choose in the editor instead.
private fun DeviceTools.destination(): Destination? {
    val columns = arrayOf(Calendars._ID, Calendars.CALENDAR_DISPLAY_NAME)
    val where = "${Calendars.VISIBLE}=1 AND ${Calendars.CALENDAR_ACCESS_LEVEL}>=?"
    val args = arrayOf(Calendars.CAL_ACCESS_CONTRIBUTOR.toString())
    return context.contentResolver.query(Calendars.CONTENT_URI, columns, where, args, null)?.use {
        if (it.count != 1 || !it.moveToFirst()) null else Destination(it.getLong(0), it.getString(1).orEmpty().safeLabel())
    }
}

private fun DeviceTools.hasCalendar(write: Boolean = false): Boolean {
    fun granted(permission: String) = context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
    return granted(Manifest.permission.READ_CALENDAR) && (!write || granted(Manifest.permission.WRITE_CALENDAR))
}

private suspend fun DeviceTools.createEvent(args: Map<String, Any?>): String {
    val time = slot(args)
    val title = args.string("title", 120)
    val minutes = args.number("reminderMinutes", -1..10080)
    val repeat = args.string("repeat", 8).uppercase()
    require(repeat in setOf("NONE", "DAILY", "WEEKLY", "MONTHLY", "YEARLY"))
    val rule = if (repeat == "NONE") null else "FREQ=$repeat"
    val reminder = if (minutes < 0) context.getString(R.string.cal_none) else context.getString(R.string.cal_minutes, minutes)
    val details = context.getString(R.string.cal_details, title, time.display(), repeat, reminder)
    var target: Destination? = null
    var overlap = ""
    if (hasCalendar(write = true)) {
        var allowed = false
        val result = permit(Op.CAL_READ, context.getString(R.string.cal_check, host, time.display())) {
            target = destination()
            if (target != null) overlap = instances(time, conflictsOnly = true)
            allowed = true
            ""
        }
        if (!allowed) return result
    }
    val calendar = target
    if (calendar == null) {
        return permit(Op.CAL_CREATE, context.getString(R.string.cal_editor_prompt, host, details)) {
            val intent = Intent(Intent.ACTION_INSERT).setType("vnd.android.cursor.dir/event")
                .putExtra(Events.TITLE, title)
                .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, time.start)
                .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, time.end)
                .putExtra(CalendarContract.EXTRA_EVENT_ALL_DAY, time.allDay)
            if (rule != null) intent.putExtra(Events.RRULE, rule)
            context.getString(R.string.cal_editor_result, launch(intent))
        }
    }
    val prompt = context.getString(R.string.cal_create_prompt, host, calendar.name, calendar.id, details, overlap)
    return permit(Op.CAL_CREATE, prompt) {
        if (!hasCalendar(write = true)) return@permit context.getString(R.string.cal_permissions)
        val values = time.values(title, rule).apply {
            put(Events.CALENDAR_ID, calendar.id)
            put(Events.HAS_ALARM, if (minutes >= 0) 1 else 0)
        }
        val operations = arrayListOf(ContentProviderOperation.newInsert(Events.CONTENT_URI).withValues(values).build())
        if (minutes >= 0) {
            operations.add(ContentProviderOperation.newInsert(Reminders.CONTENT_URI)
                .withValueBackReference(Reminders.EVENT_ID, 0)
                .withValue(Reminders.MINUTES, minutes)
                .withValue(Reminders.METHOD, Reminders.METHOD_ALERT).build())
        }
        val results = context.contentResolver.applyBatch(CalendarContract.AUTHORITY, operations)
        val event = results.firstOrNull()?.uri
        if (event == null || results.size != operations.size || results.any { it.uri == null }) {
            context.getString(R.string.cal_unverified)
        } else context.getString(R.string.cal_saved, ContentUris.parseId(event), overlap)
    }
}

private suspend fun DeviceTools.changeEvent(args: Map<String, Any?>, delete: Boolean): String {
    val id = args.string("eventId", 19).toLong()
    require(id > 0)
    val newTime = if (delete) null else slot(args)
    val title = if (delete) "" else args.string("title", 120)
    val uri = ContentUris.withAppendedId(Events.CONTENT_URI, id)
    val columns = arrayOf(Events.TITLE, Events.DTSTART, Events.DTEND, Events.ALL_DAY, Events.CALENDAR_ID,
        Events.RRULE, Events.RDATE, Events.ORIGINAL_ID, Events.ORIGINAL_SYNC_ID, Events.DELETED, Events.STATUS)
    val snapshot = ContentValues()
    var identity: String? = null
    var overlap = ""
    val lookup = permit(Op.CAL_READ, context.getString(R.string.cal_lookup, host, id, newTime?.display().orEmpty())) {
        if (!hasCalendar(write = true)) return@permit context.getString(R.string.cal_permissions)
        checkNotNull(context.contentResolver.query(uri, columns, null, null, null)).use { row ->
            if (row.count != 1 || !row.moveToFirst() || row.getInt(9) != 0 || row.getInt(10) == Events.STATUS_CANCELED) {
                return@permit context.getString(R.string.cal_missing)
            }
            if ((5..8).any { !row.getString(it).isNullOrEmpty() } || row.isNull(2)) {
                return@permit context.getString(R.string.cal_manual)
            }
            columns.forEachIndexed { index, column -> snapshot.put(column, row.getString(index)) }
            val old = Slot(row.getLong(1), row.getLong(2), row.getInt(3) != 0, ZoneId.systemDefault())
            identity = "#$id «${row.getString(0).orEmpty().safeLabel()}» ${old.display()}"
        }
        if (newTime != null) overlap = instances(newTime, conflictsOnly = true, skip = id)
        ""
    }
    val original = identity ?: return lookup
    val prompt = if (delete) context.getString(R.string.cal_delete_prompt, host, original)
        else context.getString(R.string.cal_edit_prompt, host, original, title, newTime!!.display(), overlap)
    return permit(if (delete) Op.CAL_DELETE else Op.CAL_EDIT, prompt) {
        if (!hasCalendar(write = true)) return@permit context.getString(R.string.cal_permissions)
        // Guard against sync or another app replacing the confirmed event while the dialog was open.
        val guard = ContentProviderOperation.newAssertQuery(uri).withValues(snapshot).withExpectedCount(1).build()
        val change = if (delete) ContentProviderOperation.newDelete(uri)
            else ContentProviderOperation.newUpdate(uri).withValues(newTime!!.values(title))
        val results = context.contentResolver.applyBatch(CalendarContract.AUTHORITY,
            arrayListOf(guard, change.withExpectedCount(1).build()))
        if (results.lastOrNull()?.count != 1) context.getString(R.string.cal_unverified)
        else context.getString(if (delete) R.string.cal_deleted else R.string.cal_updated, id, overlap)
    }
}

internal fun DeviceTools.calendarTools(): List<BaseTool> {
    val start = "start" to Type.STRING
    val end = "end" to Type.STRING
    val title = "title" to Type.STRING
    val eventId = "eventId" to Type.STRING
    return listOf(
        tool("calendar_query", context.getString(R.string.cal_query), start, end) { args ->
            val time = slot(args)
            permit(Op.CAL_READ, context.getString(R.string.cal_query_prompt, host, time.display())) {
                if (hasCalendar()) instances(time, conflictsOnly = false) else context.getString(R.string.cal_permissions)
            }
        },
        tool("calendar_create", context.getString(R.string.cal_create), title, start, end,
            "reminderMinutes" to Type.INTEGER, "repeat" to Type.STRING) { createEvent(it) },
        tool("calendar_update", context.getString(R.string.cal_edit), eventId, title, start, end) { changeEvent(it, false) },
        tool("calendar_delete", context.getString(R.string.cal_delete), eventId) { changeEvent(it, true) },
    )
}
