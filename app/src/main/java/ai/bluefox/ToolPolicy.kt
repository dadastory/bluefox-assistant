package ai.bluefox

import android.content.Context

enum class Grant(val title: Int) {
    ASK(R.string.grant_ask), DENY(R.string.grant_deny), SESSION(R.string.grant_session), ALWAYS(R.string.grant_always)
}

enum class Op(val title: Int, val sensitive: Boolean = false) {
    ALARM_CREATE(R.string.op_alarm_create), ALARM_SHOW(R.string.op_alarm_show), ALARM_DISMISS(R.string.op_alarm_dismiss,true),
    TIMER_CREATE(R.string.op_timer_create), TIMER_SHOW(R.string.op_timer_show),
    CAL_READ(R.string.op_cal_read,true), CAL_CREATE(R.string.op_cal_create), CAL_EDIT(R.string.op_cal_edit,true), CAL_DELETE(R.string.op_cal_delete,true),
    NOTE_CREATE(R.string.op_note_create), NOTE_READ(R.string.op_note_read,true), NOTE_EDIT(R.string.op_note_edit,true), NOTE_DELETE(R.string.op_note_delete,true),
    TODO_CREATE(R.string.op_todo_create), TODO_READ(R.string.op_todo_read,true), TODO_EDIT(R.string.op_todo_edit,true), TODO_DELETE(R.string.op_todo_delete,true),
    REMIND_CREATE(R.string.op_remind_create), REMIND_READ(R.string.op_remind_read,true), REMIND_EDIT(R.string.op_remind_edit,true), REMIND_DELETE(R.string.op_remind_delete,true),
    KEEP_CREATE(R.string.op_keep_create,true), VOLUME(R.string.op_volume), TORCH(R.string.op_torch), SETTINGS(R.string.op_settings),
    DEVICE(R.string.op_device,true), APP(R.string.op_app,true);

    fun effective(value: Grant): Grant = if (sensitive && value != Grant.DENY) Grant.ASK else value
}

/** Only explicit persistent choices reach disk. Session permissions live on the main thread. */
internal class ToolPolicy(context: Context) {
    private val saved = context.getSharedPreferences("tool_policy",Context.MODE_PRIVATE)
    private val session = mutableSetOf<Op>()
    fun resetSession() = session.clear()
    fun read(op: Op): Grant = when (saved.getString(op.name,null)) {
        Grant.DENY.name -> Grant.DENY
        Grant.ALWAYS.name -> op.effective(Grant.ALWAYS)
        else -> if (op in session) op.effective(Grant.SESSION) else Grant.ASK
    }
    fun snapshot() = Op.entries.associateWith(::read)
    fun choose(op: Op, value: Grant) {
        require(op.effective(value)==value)
        session.remove(op)
        if (value==Grant.SESSION) session.add(op)
        val persistent = value.takeIf { it==Grant.DENY || it==Grant.ALWAYS }
        saved.edit().putString(op.name,persistent?.name).apply()
    }
}
