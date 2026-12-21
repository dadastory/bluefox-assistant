package ai.bluefox

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun PreferenceRow(title: String, detail: String, index: Int, open: (() -> Unit)?) {
    val colors = MaterialTheme.colorScheme
    val icons = listOf(R.drawable.pref_voice, R.drawable.pref_model, R.drawable.pref_tools,
        R.drawable.pref_orb, R.drawable.pref_personal, R.drawable.pref_about)
    Row(Modifier.fillMaxWidth().then(if (open == null) Modifier else Modifier.clickable(role = Role.Button, onClick = open))
        .padding(horizontal = 14.dp, vertical = 16.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Surface(shape = RoundedCornerShape(12.dp), color = colors.primaryContainer) {
            Icon(painterResource(icons[index]), null, Modifier.size(38.dp).padding(8.dp), tint = colors.primary)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleMedium)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        }
        if (open != null) Text("›", Modifier.clearAndSetSemantics {}, fontSize = 24.sp, color = colors.outline)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PreferencePicker(title: String, value: String, options: List<Pair<String,String>>,
                              enabled: Boolean, select: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    Surface(onClick = { open = true }, enabled = enabled && options.isNotEmpty(),
        color = colors.surfaceContainer, shape = RoundedCornerShape(16.dp)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(12.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                Text(options.firstOrNull { it.first == value }?.second ?: value,
                    color = colors.primary, style = MaterialTheme.typography.bodyMedium)
            }
            Text("⌄", Modifier.clearAndSetSemantics {}, color = colors.onSurfaceVariant, fontSize = 20.sp)
        }
    }
    if (open) ModalBottomSheet(onDismissRequest = { open = false }, containerColor = colors.surfaceContainer) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).selectableGroup().padding(20.dp, 0.dp, 20.dp, 20.dp)) {
            Text(title, Modifier.padding(bottom = 12.dp).semantics { heading() }, style = MaterialTheme.typography.titleLarge)
            options.forEach { (id, name) ->
                val checked = id == value
                Surface(shape = RoundedCornerShape(16.dp), color = if (checked) colors.primaryContainer else colors.surfaceContainer) {
                    Row(Modifier.fillMaxWidth().selectable(checked, enabled, Role.RadioButton) {
                        open = false
                        if (!checked) select(id)
                    }.heightIn(min = 56.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(name, Modifier.weight(1f), fontWeight = if (checked) FontWeight.SemiBold else FontWeight.Normal)
                        if (checked) Text("✓", Modifier.clearAndSetSemantics {}, color = colors.primary, fontSize = 20.sp)
                    }
                }
            }
        }
    }
}
