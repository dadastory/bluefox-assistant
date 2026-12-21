package ai.bluefox

import com.google.adk.kt.tools.BaseTool
import com.google.adk.kt.types.Type
import java.time.LocalDateTime
import java.time.ZoneId

private data class RecordOps(
    val kind: RecordKind, val label: Int, val create: Op, val read: Op, val edit: Op, val delete: Op,
)

internal fun DeviceTools.recordTools(): List<BaseTool> = buildList {
    val groups = listOf(
        RecordOps(RecordKind.NOTE, R.string.record_note, Op.NOTE_CREATE, Op.NOTE_READ, Op.NOTE_EDIT, Op.NOTE_DELETE),
        RecordOps(RecordKind.TODO, R.string.record_todo, Op.TODO_CREATE, Op.TODO_READ, Op.TODO_EDIT, Op.TODO_DELETE),
        RecordOps(RecordKind.REMINDER, R.string.record_reminder, Op.REMIND_CREATE, Op.REMIND_READ, Op.REMIND_EDIT, Op.REMIND_DELETE),
    )
    val idField = "id" to Type.INTEGER
    val ids = 1..Int.MAX_VALUE
    val missing = context.getString(R.string.record_missing)
    val changed = context.getString(R.string.record_changed)
    for (ops in groups) {
        val kind = ops.kind
        val key = kind.name.lowercase()
        val name = context.getString(ops.label)
        val reminder = kind == RecordKind.REMINDER
        val searchLabel = context.getString(R.string.record_search, name)
        add(tool("search_${key}s", searchLabel, "query" to Type.STRING) { args ->
            val query = args.string("query", 100)
            permit(ops.read, context.getString(R.string.record_share, host, name, query)) {
                context.withRecords(kind) {
                    search(query).joinToString("\n") { it.describe() }.ifEmpty { missing }
                }
            }
        })
        for (editing in listOf(false, true)) {
            val fields = buildList {
                if (editing) add(idField)
                add("text" to Type.STRING)
                if (reminder) {
                    add("start" to Type.STRING)
                    add("repeat" to Type.STRING)
                }
            }
            val action = if (editing) "edit" else "create"
            val label = context.getString(if (editing) R.string.record_edit else R.string.record_create, name)
            val description = if (reminder) label + " " + context.getString(R.string.record_format) else label
            add(tool("${action}_$key", description, *fields.toTypedArray()) { args ->
                val id = if (editing) args.number("id", ids) else null
                val text = args.string("text", 500)
                val time = if (reminder) RecordSchedule(
                    LocalDateTime.parse(args.string("start", 16)), ZoneId.systemDefault(), args.string("repeat", 6),
                ) else null
                if (time != null) require(time.first > System.currentTimeMillis())
                val prompt = buildString {
                    append("$host\n$label")
                    if (id != null) append(" #$id")
                    if (time != null) append("\n${time.anchor} ${time.zone} ${time.repeat}")
                    append("\n$text")
                }
                permit(if (editing) ops.edit else ops.create, prompt) {
                    val alarms = if (reminder) RecordAlarms(context) else null
                    if (alarms != null && !alarms.enabled()) return@permit context.getString(R.string.record_blocked)
                    context.withRecords(kind) {
                        if (time != null) require(time.first > System.currentTimeMillis())
                        val saved = save(id, text, time) ?: return@withRecords missing
                        if (time != null) checkNotNull(alarms).schedule(saved, time.first)
                        context.getString(if (reminder) R.string.record_scheduled else R.string.record_saved, saved)
                    }
                }
            })
        }
        val deleteLabel = context.getString(R.string.record_delete, name)
        add(tool("delete_$key", deleteLabel, idField) { args ->
            val id = args.number("id", ids)
            permit(ops.delete, "$host\n$deleteLabel #$id?") {
                context.withRecords(kind) {
                    if (!delete(id)) return@withRecords missing
                    if (reminder) RecordAlarms(context).clear(id)
                    changed
                }
            }
        })
    }
    val complete = context.getString(R.string.record_complete)
    add(tool("complete_todo", complete, idField) { args ->
        val id = args.number("id", ids)
        permit(Op.TODO_EDIT, "$host\n$complete #$id?") {
            context.withRecords(RecordKind.TODO) { if (setState(id, "done")) changed else missing }
        }
    })
    val cancel = context.getString(R.string.record_cancel)
    add(tool("cancel_reminder", cancel, idField) { args ->
        val id = args.number("id", ids)
        permit(Op.REMIND_EDIT, "$host\n$cancel #$id?") {
            context.withRecords(RecordKind.REMINDER) {
                if (!setState(id, "cancelled")) return@withRecords missing
                RecordAlarms(context).clear(id)
                changed
            }
        }
    })
}
