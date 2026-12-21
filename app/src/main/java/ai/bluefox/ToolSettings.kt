package ai.bluefox

import androidx.compose.foundation.layout.*
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp

import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.semantics.*

private fun Op.category() = when (this) {
    Op.ALARM_CREATE, Op.ALARM_DISMISS, Op.ALARM_SHOW, Op.TIMER_CREATE, Op.TIMER_SHOW -> R.string.fox_clock
    Op.CAL_READ, Op.CAL_CREATE, Op.CAL_EDIT, Op.CAL_DELETE -> R.string.fox_calendar
    Op.NOTE_CREATE, Op.NOTE_READ, Op.NOTE_EDIT, Op.NOTE_DELETE, Op.KEEP_CREATE -> R.string.fox_notes
    Op.TODO_CREATE, Op.TODO_READ, Op.TODO_EDIT, Op.TODO_DELETE,
    Op.REMIND_CREATE, Op.REMIND_READ, Op.REMIND_EDIT, Op.REMIND_DELETE -> R.string.fox_tasks
    Op.VOLUME, Op.TORCH, Op.SETTINGS, Op.DEVICE, Op.APP -> R.string.fox_device
}

@Composable
internal fun ToolSettings(state: ScreenState, act: (String, String) -> Unit) {
    val enabled = !state.busy && !state.recording && !state.awake && !state.speaking
    Text(stringResource(R.string.fox_optional), color = MaterialTheme.colorScheme.primary)
    Text(stringResource(R.string.tools_scope), style = MaterialTheme.typography.bodyMedium)
    for ((label, group) in Op.entries.groupBy { it.category() }) key(label) {
        var expanded by rememberSaveable { mutableStateOf(false) }
        val action = stringResource(if (expanded) R.string.fox_collapse else R.string.fox_expand)
        Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
            Column(Modifier.fillMaxWidth().animateContentSize().padding(8.dp)) {
                TextButton(onClick = { expanded = !expanded },
                    modifier = Modifier.fillMaxWidth().semantics { stateDescription = action }) {
                    Text(stringResource(label), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    Text(if (expanded) "−" else "+", Modifier.clearAndSetSemantics {})
                }
                if (expanded) for (op in group) key(op) {
                    val current = op.effective(state.grants[op] ?: Grant.ASK)
                    PreferencePicker(stringResource(op.title), current.name,
                        Grant.entries.filter { op.effective(it) == it }.map { it.name to stringResource(it.title) },
                        enabled) { act("policy", "${op.name}:$it") }
                }
            }
        }
    }
    Section(stringResource(R.string.tools_system), stringResource(R.string.tools_help)) {
        for ((event, label) in listOf("calendarRead" to R.string.tools_cal_read,
            "calendarWrite" to R.string.tools_cal_write, "cameraGrant" to R.string.tools_camera,
            "notifyGrant" to R.string.tools_notify, "appPermissions" to R.string.tools_android)) {
            TextButton(onClick = { act(event, "") }, enabled = enabled) { Text(stringResource(label)) }
        }
    }
    if (state.trustedApps.isNotEmpty()) {
        Section(stringResource(R.string.launch_trusted), stringResource(R.string.launch_scope)) {
            state.trustedApps.toSortedMap().forEach { (pkg, name) ->
                Text(name)
                Text(pkg, style = MaterialTheme.typography.bodySmall)
                TextButton(onClick = { act("revokeLaunch", pkg) }) { Text(stringResource(R.string.launch_revoke)) }
            }
        }
    }
}
