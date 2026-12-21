package ai.bluefox

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.time.Instant
import java.time.ZoneId

internal enum class RecordKind { NOTE, TODO, REMINDER }

internal data class Record(
    val id: Int,
    val text: String,
    val state: String,
    val schedule: RecordSchedule?,
    val due: Long,
) {
    fun describe(): String = buildString {
        append("#$id $state")
        if (schedule != null) {
            append(" ${Instant.ofEpochMilli(due).atZone(schedule.zone)} ${schedule.repeat}")
        }
        append(": $text")
    }
}

private const val DB_NAME = "records.db"

private class RecordDatabase(context: Context) : SQLiteOpenHelper(
    context, context.noBackupFilesDir.resolve(DB_NAME).absolutePath, null, 1,
) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE records (
            id INTEGER PRIMARY KEY AUTOINCREMENT CHECK(id <= 2147483647),
            kind TEXT NOT NULL, body TEXT NOT NULL, state TEXT NOT NULL,
            anchor TEXT, zone TEXT, cadence TEXT, due INTEGER)""")
        db.execSQL("CREATE TABLE imports (source TEXT PRIMARY KEY)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) =
        error("Unsupported records schema: $oldVersion -> $newVersion")
}

// Serialize receiver and tool operations, including the corresponding AlarmManager calls.
private val recordLock = Any()

internal fun <T> Context.withRecords(kind: RecordKind, block: RecordStore.() -> T): T = synchronized(recordLock) {
    RecordDatabase(this).use { helper ->
        val db = helper.writableDatabase
        db.beginTransaction()
        try {
            val store = RecordStore(db, kind)
            if (kind == RecordKind.NOTE) store.importNotes(this)
            store.block().also { db.setTransactionSuccessful() }
        } finally {
            db.endTransaction()
        }
    }
}

internal class RecordStore(private val db: SQLiteDatabase, private val kind: RecordKind) {
    // The marker and every imported line commit together. Equal lines are distinct old notes.
    fun importNotes(context: Context) {
        check(kind == RecordKind.NOTE)
        if (db.rawQuery("SELECT 1 FROM imports WHERE source='notes.txt'", null).use { it.moveToFirst() }) return
        val file = context.noBackupFilesDir.resolve("notes.txt")
        if (file.exists()) file.forEachLine { if (it.isNotBlank()) save(null, it) }
        db.execSQL("INSERT INTO imports VALUES ('notes.txt')")
    }

    private fun target(id: Int) = arrayOf(kind.name, id.toString())

    fun save(id: Int?, text: String, schedule: RecordSchedule? = null): Int? {
        check((kind == RecordKind.REMINDER) == (schedule != null))
        val values = ContentValues().apply {
            put("kind", kind.name)
            put("body", text)
            if (id == null || schedule != null) put("state", "active")
            if (schedule != null) {
                put("anchor", schedule.anchor.toString())
                put("zone", schedule.zone.id)
                put("cadence", schedule.repeat)
                put("due", schedule.first)
            }
        }
        if (id == null) return db.insertOrThrow("records", null, values).toInt()
        return id.takeIf { db.update("records", values, "kind=? AND id=?", target(id)) == 1 }
    }

    fun setState(id: Int, state: String, next: Long? = null): Boolean {
        val values = ContentValues().apply {
            put("state", state)
            if (next != null) put("due", next)
        }
        return db.update("records", values, "kind=? AND id=?", target(id)) == 1
    }

    fun delete(id: Int) = db.delete("records", "kind=? AND id=?", target(id)) == 1

    fun search(query: String): List<Record> = rows(
        "kind=? AND instr(lower(body), lower(?)) > 0 ORDER BY id DESC LIMIT 10",
        arrayOf(kind.name, if (query == "*") "" else query),
    )

    fun active(id: Int): Record? = rows("kind=? AND id=? AND state='active'", target(id)).singleOrNull()

    fun restore(schedule: (Int, Long) -> Unit) {
        db.rawQuery("SELECT id,due FROM records WHERE kind=? AND state='active'", arrayOf(kind.name)).use {
            while (it.moveToNext()) schedule(it.getInt(0), it.getLong(1))
        }
    }

    private fun rows(where: String, args: Array<String>): List<Record> = db.rawQuery(
        "SELECT id,body,state,anchor,zone,cadence,due FROM records WHERE $where", args,
    ).use { cursor ->
        buildList {
            while (cursor.moveToNext()) {
                val schedule = if (kind != RecordKind.REMINDER) null else RecordSchedule(
                    java.time.LocalDateTime.parse(cursor.getString(3)), ZoneId.of(cursor.getString(4)), cursor.getString(5),
                )
                add(Record(cursor.getInt(0), cursor.getString(1), cursor.getString(2), schedule, cursor.getLong(6)))
            }
        }
    }
}
