package ai.bluefox

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.*
import androidx.compose.animation.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.draw.clipToBounds
import com.shuhart.stepview.StepView
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.res.stringResource
import org.json.JSONObject

private val Mist = lightColorScheme(
    primary = Color(0xFF1458C9), onPrimary = Color.White,
    primaryContainer = Color(0xFFDCEAFF), onPrimaryContainer = Color(0xFF103A75),
    surface = Color(0xFFF4F8FF), onSurface = Color(0xFF10243E),
    surfaceContainer = Color.White, surfaceVariant = Color(0xFFE7EFFB),
    onSurfaceVariant = Color(0xFF485D76), outline = Color(0xFF70839B)
)
private val Ocean = darkColorScheme(
    primary = Color(0xFFA2CBFF), onPrimary = Color(0xFF002E68),
    primaryContainer = Color(0xFF184478), onPrimaryContainer = Color(0xFFE1EFFF),
    surface = Color(0xFF081322), onSurface = Color(0xFFE5EFFF),
    surfaceContainer = Color(0xFF111F32), surfaceVariant = Color(0xFF1B2C42),
    onSurfaceVariant = Color(0xFFB0C2DA), outline = Color(0xFF8AA0BB)
)
private enum class Page(val title: Int) {
    Chat(R.string.ui_name), Settings(R.string.ui_settings), Guide(R.string.ui_guide),
    Voice(R.string.fox_voice), Model(R.string.ui_service), Tools(R.string.fox_tools),
    Orb(R.string.fox_orb), Personal(R.string.fox_personal), About(R.string.fox_about)
}
private typealias Action = (String, String) -> Unit
private val ScreenState.active get() = busy || speaking || recording || awake

@Composable
fun AssistantScreen(state: ScreenState, act: (String, String) -> Unit) {
    val setup = !state.setupComplete
    var page by rememberSaveable(setup) { mutableStateOf(Page.Chat) }
    var lastChatRequest by rememberSaveable { mutableStateOf(0) }
    LaunchedEffect(state.chatRequest) {
        if (state.chatRequest != lastChatRequest) { page=Page.Chat; lastChatRequest=state.chatRequest }
    }
    val pages = rememberSaveableStateHolder()
    var draft by rememberSaveable { mutableStateOf("") }
    var pending by remember(setup, state.onboardingStep) { mutableStateOf("") }
    val focus = LocalFocusManager.current
    fun navigate(to: Page) {
        focus.clearFocus()
        page = to
    }
    fun back() {
        focus.clearFocus()
        if ((!setup && state.recording) || (setup && state.active && !state.recording)) act("cancel", "")
        if (setup) act("setupBack", "") else navigate(when (page) {
            Page.Guide -> Page.Voice
            Page.Settings, Page.Chat -> Page.Chat
            else -> Page.Settings
        })
    }
    BackHandler(if (setup) state.onboardingStep > 0 else page != Page.Chat) { back() }
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) Ocean else Mist) {
        Surface(Modifier.fillMaxSize()) {
            Column(
                Modifier.safeDrawingPadding().imePadding().widthIn(max = 680.dp)
                    .fillMaxSize().padding(horizontal = 16.dp)
            ) {
                if (setup) {
                    Setup(state, act, ::back) { pending = it }
                } else {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        if (page != Page.Chat) TextButton(onClick = ::back) { Text(stringResource(R.string.ui_back)) }
                        else if (state.messages.isNotEmpty()) Echo(state, 44.dp)
                        Text(stringResource(page.title), Modifier.weight(1f).padding(4.dp).semantics { heading() },
                            style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        if (page == Page.Chat) TextButton(onClick = { navigate(Page.Settings) }) {
                            Text(stringResource(R.string.ui_settings))
                        }
                    }
                    if (state.status.isNotBlank() || state.active) Status(state, act)
                }
                if (setup) return@Column
                if (page == Page.Chat) {
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        if (state.messages.isEmpty()) Welcome(state)
                        else Conversation(state.messages)
                    }
                    val ready = draft.isNotBlank() && !state.active
                    fun send() {
                        if (!ready) return
                        act("send", draft.trim())
                        draft = ""
                        focus.clearFocus()
                    }
                    if (!state.awake) Row(Modifier.fillMaxWidth().padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextField(draft, { draft = it }, Modifier.weight(1f), maxLines = 3,
                            placeholder = { Text(stringResource(R.string.ui_prompt)) }, shape = RoundedCornerShape(20.dp),
                            colors = TextFieldDefaults.colors(focusedIndicatorColor = Color.Transparent,
                                unfocusedIndicatorColor = Color.Transparent),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                            keyboardActions = KeyboardActions(onSend = { send() }))
                        MicButton(enabled = !state.active) {
                            focus.clearFocus()
                            act("mic", "")
                        }
                        Button(onClick = { send() }, enabled = ready, modifier = Modifier.heightIn(min = 48.dp)) {
                            Text(stringResource(R.string.ui_send))
                        }
                    }
                } else if (page == Page.Guide) {
                    Column(Modifier.verticalScroll(rememberScrollState())) { Guide(state, act) { navigate(Page.Chat) } }
                } else {
                    pages.SaveableStateProvider(page.name) {
                        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(16.dp)) {
                            when (page) {
                                Page.Settings -> Categories(state, ::navigate)
                                Page.Voice -> VoiceSettings(state, act, { navigate(Page.Guide) }) { pending = it }
                                Page.Model -> ModelSettings(state, act) { pending = it }
                                Page.Tools -> ToolSettings(state, act)
                                Page.Orb -> OrbSettings(state, act)
                                Page.Personal -> {
                                    PreferencePicker(stringResource(R.string.fox_language), state.language,
                                        listOf("zh" to stringResource(R.string.ui_chinese), "system" to stringResource(R.string.ui_system),
                                            "en" to stringResource(R.string.ui_english)), !state.active) { act("language", it) }
                                    Text(stringResource(R.string.fox_language_help), style = MaterialTheme.typography.bodySmall)
                                    PersonalSettings(state, act)
                                }
                                Page.About -> About(state, act) { pending = "clear" }
                                else -> Unit
                            }
                        }
                    }
                }
            }
        }
        when {
            !setup && state.awake -> VoiceTurn(state) { act("cancel", "") }
            !setup && state.launchPrompt != null && state.confirmation != null -> AlertDialog(
                onDismissRequest = { act("deny", "") }, title = { Text(stringResource(R.string.ui_allow_title)) },
                text = { Text(state.confirmation.orEmpty()) },
                confirmButton = { Column(horizontalAlignment=Alignment.End) {
                    Button(onClick={ act("confirm", "") }) { Text(stringResource(R.string.launch_once)) }
                    TextButton(onClick={ act("rememberLaunch", "") }) { Text(stringResource(R.string.launch_remember)) }
                    TextButton(onClick={ act("deny", "") }) { Text(stringResource(R.string.ui_deny)) }
                } })
            !setup && state.confirmation != null -> Question(stringResource(R.string.ui_allow_title), state.confirmation.orEmpty(), stringResource(R.string.ui_allow),
                { act("confirm", "") }, { act("deny", "") }, stringResource(R.string.ui_deny))
            state.error != null -> Question(stringResource(R.string.ui_error), state.error.orEmpty(), stringResource(R.string.ui_ok),
                { act("dismissError", "") }, { act("dismissError", "") }, null, state)
            pending.isNotEmpty() -> {
                val (title, detail, button) = when (pending) {
                    "clear" -> Triple(stringResource(R.string.ui_clear_title), stringResource(R.string.ui_clear_detail), stringResource(R.string.ui_clear))
                    "deleteVoice" -> Triple(stringResource(R.string.ui_delete_title), stringResource(R.string.ui_delete_detail), stringResource(R.string.ui_delete))
                    "forgetKey" -> Triple(stringResource(R.string.ui_forget_title), stringResource(R.string.ui_forget_detail), stringResource(R.string.ui_delete))
                    else -> Triple(stringResource(R.string.ui_test_title), stringResource(R.string.ui_cost, providerLabel(state.provider, state.english)), stringResource(R.string.ui_test))
                }
                Question(title, detail, button, {
                    val event = pending
                    pending = ""
                    act(event, "")
                }, { pending = "" })
            }
        }
    }
}

@Composable
private fun MicButton(enabled: Boolean, label: String = stringResource(R.string.turn_ui_mic), diameter: Dp = 48.dp, start: () -> Unit) {
    FilledIconButton(onClick = start, enabled = enabled,
        modifier = Modifier.size(diameter).semantics { contentDescription = label }) {
        val ink = LocalContentColor.current
        Canvas(Modifier.size(24.dp)) {
            val unit = size.minDimension / 24f
            drawLine(ink, Offset(12*unit, 5*unit), Offset(12*unit, 11*unit), 6*unit, StrokeCap.Round)
            drawArc(ink, 0f, 180f, false, Offset(5*unit, 4*unit), Size(14*unit, 14*unit),
                style = Stroke(2*unit, cap = StrokeCap.Round))
            drawLine(ink, Offset(12*unit, 18*unit), Offset(12*unit, 21*unit), 2*unit, StrokeCap.Round)
        }
    }
}

@Composable
private fun Question(title: String, detail: String, button: String, accept: () -> Unit,
                     dismiss: () -> Unit, negative: String? = stringResource(R.string.ui_cancel), failure: ScreenState? = null) {
    AlertDialog(onDismissRequest = dismiss, title = { Text(title) },
        icon = if (failure != null) { { Echo(failure, 64.dp) } } else null,
        text = { Text(detail, Modifier.verticalScroll(rememberScrollState())) },
        confirmButton = { Button(onClick = accept) { Text(button) } },
        dismissButton = { if (negative != null) TextButton(onClick = dismiss) { Text(negative) } })
}

@Composable
private fun Echo(state: ScreenState, diameter: Dp) {
    val colors = MaterialTheme.colorScheme
    val mode = when {
        state.error != null -> R.string.fox_failure
        state.recording || state.awake -> R.string.fox_hearing
        state.speaking -> R.string.fox_speaking
        state.busy -> R.string.fox_thinking
        state.listening -> R.string.ui_waiting
        else -> R.string.fox_idle
    }
    val moving = state.motion && state.active && state.error == null
    val phase = if (moving && !state.recording && !state.awake) rememberInfiniteTransition(label = "Fox").animateFloat(
        0f, 360f, infiniteRepeatable(tween(1800, easing = LinearEasing)), label = "Halo") else null
    Box(Modifier.size(diameter), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val r = size.minDimension / 2
            val stroke = r * .055f
            drawCircle(colors.primaryContainer, r * .90f)
            val angle = phase?.value ?: 0f
            when (mode) {
                R.string.fox_hearing -> drawCircle(colors.primary,
                    r * (.89f + if (moving) .08f * state.level.coerceIn(0f, 1f) else 0f),
                    style = Stroke(stroke))
                R.string.fox_thinking -> repeat(3) {
                    drawArc(colors.primary, angle + it * 120, 72f, false, center * .07f,
                        Size(r * 1.86f, r * 1.86f), style = Stroke(stroke, cap = StrokeCap.Round))
                }
                R.string.fox_speaking -> repeat(2) {
                    val sweep = 54f + 24f * kotlin.math.sin(Math.toRadians(angle.toDouble()).toFloat())
                    drawArc(colors.primary, it * 180f - sweep / 2, sweep, false, center * .05f,
                        Size(r * 1.9f, r * 1.9f), style = Stroke(stroke, cap = StrokeCap.Round))
                }
                R.string.fox_failure -> drawCircle(colors.error, r * .94f, style = Stroke(stroke * 1.5f))
            }
        }
        Image(painterResource(R.drawable.bluefox), stringResource(R.string.fox_status, stringResource(mode)),
            Modifier.fillMaxSize(.80f))
    }
}

@Composable
private fun Welcome(state: ScreenState) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val diameter = (maxHeight * .43f).coerceIn(100.dp, 240.dp)
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Echo(state, diameter)
            Text(if (state.awake) stringResource(R.string.ui_awake) else if (state.listening) stringResource(R.string.fox_say, state.wakeChoice) else stringResource(R.string.ui_hello), fontSize = 26.sp,
                lineHeight = 36.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)

        }
    }
}

@Composable
private fun Conversation(messages: List<Pair<Boolean, String>>) {
    val scroll = rememberLazyListState()
    LaunchedEffect(messages.size) { scroll.scrollToItem(0) }
    LazyColumn(Modifier.fillMaxSize(), state = scroll, reverseLayout = true,
        contentPadding = PaddingValues(vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.Bottom)) {
        items(messages.size) { index ->
            val (mine, text) = messages[messages.lastIndex - index]
            Column(Modifier.fillMaxWidth(), horizontalAlignment = if (mine) Alignment.End else Alignment.Start) {
                Text(if (mine) stringResource(R.string.ui_me) else stringResource(R.string.ui_name), Modifier.padding(bottom = 4.dp),
                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Surface(Modifier.widthIn(max = 540.dp), shape = RoundedCornerShape(
                    if (mine) 20.dp else 4.dp, if (mine) 4.dp else 20.dp, 20.dp, 20.dp),
                    color = if (mine) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer,
                    contentColor = if (mine) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface) {
                    SelectionContainer { Text(text, Modifier.padding(16.dp, 12.dp), lineHeight = 26.sp) }
                }
            }
        }
    }
}

@Composable
internal fun Section(title: String, detail: String, content: @Composable ColumnScope.() -> Unit) {
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainer, contentColor = MaterialTheme.colorScheme.onSurface) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, Modifier.semantics { heading() }, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
            Text(detail, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            content()
        }
    }
}

@Composable
private fun Toggle(label: String, checked: Boolean, enabled: Boolean, change: () -> Unit) {
    Row(Modifier.fillMaxWidth().toggleable(checked, enabled = enabled, role = Role.Switch,
        onValueChange = { change() }).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Switch(checked, onCheckedChange = null, enabled = enabled)
    }
}

@Composable
private fun VoiceSettings(state: ScreenState, act: Action, guide: () -> Unit, ask: (String) -> Unit) {
    WakeChoices(state, act)
    Section(stringResource(R.string.ui_wake), if (state.enrolled) stringResource(R.string.fox_mic, state.wakeChoice)
        else stringResource(R.string.ui_samples)) {
        FilledTonalButton(onClick = guide) { Text(if (state.enrolled) stringResource(R.string.ui_guide) else stringResource(R.string.ui_setup)) }
        Toggle(stringResource(R.string.ui_listen), state.listening, state.listening || (state.enrolled && !state.active)) { act("listen", "") }
        if (state.enrolled || state.enrollment > 0) {
            TextButton(onClick = { ask("deleteVoice") }, enabled = !state.active && !state.listening) {
                Text(if (state.listening) stringResource(R.string.ui_disable_first) else stringResource(R.string.ui_delete_voice))
            }
        }
    }
    Section(stringResource(R.string.turn_ui_assistant), stringResource(
        if (state.assistantDefault) R.string.turn_ui_default else R.string.turn_ui_choose)) {
        FilledTonalButton(onClick = { act("assistantSettings", "") }, enabled = !state.active) {
            Text(stringResource(R.string.turn_ui_assistant_settings))
        }
        TextButton(onClick = { act("defaultApps", "") }, enabled = !state.active) {
            Text(stringResource(R.string.assistant_default_apps))
        }
    }
}

@Composable
private fun PersonalSettings(state: ScreenState, act: Action) {
    Section(stringResource(R.string.fox_motion), stringResource(R.string.fox_motion_detail)) {
        Toggle(stringResource(R.string.fox_motion_enable), state.motion, true) { act("toggleMotion", "") }
    }
    Section(stringResource(R.string.turn_ui_input), stringResource(R.string.turn_ui_input_detail)) {
        Toggle(stringResource(R.string.turn_ui_haptics), state.haptics, true) { act("toggleHaptics", "") }
        Toggle(stringResource(R.string.turn_ui_follow), state.continuous, true) { act("toggleContinuous", "") }
        Text(stringResource(R.string.turn_ui_privacy), style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Section(stringResource(R.string.ui_speech), stringResource(R.string.ui_speech_detail)) {
        if (!state.english) {
            OutlinedButton(onClick={ act("synthPreview", "") },enabled=!state.active) {
                Text(stringResource(R.string.live_preview))
            }
        }
        Toggle(stringResource(R.string.ui_voice_replies), state.voiceReplies, true) { act("toggleVoice", "") }
        Toggle(stringResource(R.string.ui_text_replies), state.voiceEnabled, true) { act("toggleSpeech", "") }
        TextButton(onClick = { act("preview", "") }, enabled = !state.active) { Text(stringResource(R.string.ui_preview)) }
    }
}

@Composable
private fun OrbSettings(state: ScreenState, act: Action) {
    Section(stringResource(R.string.fox_orb), stringResource(R.string.fox_orb_help)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Echo(state, 64.dp)
            Text(stringResource(R.string.fox_gestures), Modifier.weight(1f).padding(start = 8.dp),
                style = MaterialTheme.typography.bodyMedium)
        }
        Toggle(stringResource(R.string.fox_show), state.orbEnabled, !state.active) { act("toggleOrb", "") }
        if (!state.overlay) Text(stringResource(R.string.fox_permission), style = MaterialTheme.typography.bodyMedium)
    }
    Section(stringResource(R.string.ui_overlay), stringResource(R.string.ui_overlay_detail)) {
        TextButton(onClick = { act("overlay", "") }) {
            Text(if (state.overlay) stringResource(R.string.ui_manage) else stringResource(R.string.ui_grant))
        }
    }
}

@Composable
private fun ModelSettings(state: ScreenState, act: Action, onReady: ((Boolean) -> Unit)? = null,
                          ask: (String) -> Unit) {
    val focus = LocalFocusManager.current
    var endpoint by remember(state.provider, state.endpoint) { mutableStateOf(state.endpoint) }
    var model by remember(state.provider, state.model) { mutableStateOf(state.model) }
    // 密钥不进入可恢复状态，也不随服务地址一起迁移。
    var secret by remember(state.provider, endpoint) { mutableStateOf("") }
    var submitted by remember(state.provider) { mutableStateOf(false) }
    val savedMessage = stringResource(R.string.saved_config)
    LaunchedEffect(submitted, state.status, state.error, state.hasKey) {
        if (submitted && state.error != null) submitted = false
        if (submitted && state.hasKey && state.status == savedMessage && state.error == null) {
            secret = ""
            submitted = false
        }
    }
    val changed = endpoint.trim() != state.endpoint
    val saved = state.hasKey && !changed
    val dirty = changed || model.trim() != state.model || secret.isNotEmpty()
    val valid = remember(endpoint) { runCatching { endpointOf(endpoint) }.isSuccess } && model.isNotBlank() &&
        secret.none { it.isISOControl() } && (secret.isNotBlank() || (saved && secret.isEmpty()))
    Section(stringResource(R.string.ui_service), stringResource(R.string.ui_service_detail)) {
        PreferencePicker(stringResource(R.string.ui_service), state.provider,
            state.providers.map { it to providerLabel(it, state.english) }, !state.active) { act("select", it) }
        OutlinedTextField(endpoint, { endpoint = it }, Modifier.fillMaxWidth(), singleLine = true,
            label = { Text(stringResource(R.string.ui_endpoint)) }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
        OutlinedTextField(model, { model = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(stringResource(R.string.ui_model_name)) })
        OutlinedTextField(secret, { secret = it }, Modifier.fillMaxWidth(), singleLine = true,
            label = { Text(if (saved) stringResource(R.string.ui_saved) else stringResource(R.string.ui_key)) },
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
        if (changed) Text(stringResource(R.string.ui_changed), style = MaterialTheme.typography.bodySmall)
        Text(stringResource(when {
            dirty -> R.string.fox_unsaved
            saved -> R.string.fox_saved
            else -> R.string.fox_required
        }), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
        Button(onClick = {
            focus.clearFocus()
            val payload = JSONObject().put("endpoint", endpoint.trim()).put("model", model.trim())
                .put("key", secret.trim()).toString()
            act("save", payload)
            // The parent saves synchronously; clear only after the save response.
            submitted = true
        }, enabled = !state.active && valid && dirty && !submitted, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.ui_save))
        }
        OutlinedButton(onClick = { ask("test") }, modifier = Modifier.fillMaxWidth(),
            enabled = !state.active && !dirty && saved) {
            Text(stringResource(R.string.ui_test_saved))
        }
        if (saved) TextButton(onClick = { ask("forgetKey") }, enabled = !state.active) {
            Text(stringResource(R.string.ui_forget), color = MaterialTheme.colorScheme.error)
        }
    }
    if (onReady != null) SideEffect { onReady(saved && !dirty && valid && !submitted) }
}

@Composable
private fun Languages(state: ScreenState, act: Action) {
    ChoiceWheel(listOf("zh" to stringResource(R.string.ui_chinese), "system" to stringResource(R.string.ui_system),
        "en" to stringResource(R.string.ui_english)), state.language, !state.active) { act("language", it) }
    Text(stringResource(R.string.fox_language_help), Modifier.fillMaxWidth(), textAlign = TextAlign.Center,
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun Guide(state: ScreenState, act: Action, setupAttempted: Boolean = false, done: (() -> Unit)? = null) {
    val count = if (state.enrolled) 3 else state.enrollment.coerceIn(0, 3)
    var attempted by rememberSaveable(count) { mutableStateOf(false) }
    val step = (count + 1).coerceAtMost(3)
    val hint = when {
        state.enrolled && done == null -> stringResource(R.string.fox_reuse)
        state.enrolled && state.awake -> stringResource(R.string.ui_success)
        state.enrolled && state.listening -> stringResource(R.string.ui_try)
        state.enrolled -> stringResource(R.string.ui_complete)
        state.processingVoice -> stringResource(R.string.fox_thinking)
        state.recording && state.trainingOffset < 0 -> stringResource(R.string.preparing_voice)
        state.recording -> stringResource(R.string.ui_recording)
        count == 0 -> stringResource(R.string.ui_first)
        count == 1 -> stringResource(R.string.ui_second)
        else -> stringResource(R.string.ui_third)
    }
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically)) {
        Text(if (state.enrolled) stringResource(R.string.ui_ready) else stringResource(R.string.ui_step, step),
            Modifier.semantics { heading(); liveRegion = LiveRegionMode.Polite },
            style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
        Text(hint, Modifier.fillMaxWidth().heightIn(min = 72.dp).semantics { liveRegion = LiveRegionMode.Polite },
            textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
        TrainingCaptions(state.wakeChoice, count.coerceAtMost(2),
            if (state.enrolled) state.wakeChoice.length else state.trainingOffset)
        Box(Modifier.fillMaxWidth().height(12.dp), contentAlignment = Alignment.Center) {
            if ((state.recording && !state.processingVoice && state.trainingOffset >= 0) || state.awake) {
                val levelLabel = stringResource(R.string.ui_level)
                LinearProgressIndicator(progress = { state.level.coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth(.5f).semantics { contentDescription = levelLabel })
            }
        }
        when {
            done == null -> Unit
            state.enrolled && done != null -> {
                if (!state.listening) Button(onClick = { act("listen", "") }, enabled = !state.active) { Text(stringResource(R.string.ui_trial)) }
                else TextButton(onClick = { act("listen", "") }) { Text(stringResource(R.string.ui_disable)) }
                FilledTonalButton(onClick = done) { Text(stringResource(R.string.ui_chat)) }
            }
            state.recording -> Spacer(Modifier.height(48.dp))
            else -> Button(onClick = {
                attempted = true
                act("record", "")
            }, enabled = !state.active && count < 3) {
                Text(if (attempted) stringResource(R.string.ui_retry) else stringResource(R.string.ui_start))
            }
        }
        if ((attempted || setupAttempted) && !state.enrolled && !state.recording) TextButton(onClick = { act("appPermissions", "") }) {
            Text(stringResource(R.string.fox_mic_help))
        }
        if (state.enrolled && done != null) {
            Section(stringResource(R.string.ui_guide), stringResource(R.string.ui_privacy)) {
                for ((index, tip) in listOf(R.string.ui_first, R.string.ui_second, R.string.ui_third).withIndex()) {
                    Text(stringResource(R.string.ui_step, index + 1), fontWeight = FontWeight.SemiBold)
                    Text(stringResource(tip), style = MaterialTheme.typography.bodyMedium)
                }
            }
        } else Text(stringResource(R.string.ui_privacy), color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
    }
}

@Composable
private fun providerLabel(id: String, english: Boolean): String {
    if (id.isBlank()) return stringResource(R.string.ui_choose)
    if (!english) return id
    return when (id) {
        "自定义" -> stringResource(R.string.ui_provider_custom)
        "通义千问" -> stringResource(R.string.ui_provider_qwen)
        "智谱" -> stringResource(R.string.ui_provider_zhipu)
        else -> id
    }
}


@Composable
private fun Status(state: ScreenState, act: Action) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(state.status.ifBlank { stringResource(if (state.listening) R.string.ui_waiting else R.string.ui_off) },
            Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
            color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall,
            maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (state.active && !state.recording) TextButton(onClick = { act("cancel", "") }) { Text(stringResource(R.string.ui_stop)) }
    }
}

@Composable
private fun WakeChoices(state: ScreenState, act: Action) {
    PreferencePicker(stringResource(R.string.fox_phrase_title), state.wakeChoice,
        state.wakeOptions.map { it to it }, !state.active) { act("wakeChoice", it) }
}

@Composable
private fun Setup(state: ScreenState, act: Action, back: () -> Unit, ask: (String) -> Unit) {
    val step = state.onboardingStep
    val focus = LocalFocusManager.current
    val titles = listOf(R.string.ui_hello, R.string.fox_choose, R.string.ui_setup, R.string.ui_service,
        R.string.fox_personal, R.string.fox_orb, R.string.fox_tools, R.string.fox_check)
    val phraseReady = state.wakeChoice.isNotBlank() && state.wakeChoice in state.wakeOptions
    var modelReady by remember(step, state.provider) { mutableStateOf(false) }
    var attempted by rememberSaveable(step, state.enrollment) { mutableStateOf(false) }
    val transition = updateTransition(step, label = "setup")
    val settled = transition.currentState == step && !transition.isRunning
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            if (step > 0) TextButton(onClick = { if (settled) back() }) { Text(stringResource(R.string.ui_back)) }
            Spacer(Modifier.weight(1f))
            Text(stringResource(R.string.fox_step, step + 1, titles.size), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        }
        SetupSteps(step, titles.size, state.motion)
        transition.AnimatedContent(modifier = Modifier.weight(1f).fillMaxWidth().clipToBounds(), transitionSpec = {
            val direction = if (targetState > initialState) 1 else -1
            if (state.motion) {
                (fadeIn(tween(260, easing = LinearEasing)) + slideInHorizontally(tween(270)) { direction * it / 7 }) togetherWith
                    (fadeOut(tween(220, easing = LinearEasing)) + slideOutHorizontally(tween(200)) { -direction * it / 10 })
            } else EnterTransition.None togetherWith ExitTransition.None
        }) { step ->
            val current = step == state.onboardingStep
            val dispatch = act
            val act: Action = { event, value -> if (current) dispatch(event, value) }
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp, if (step <= 2) Alignment.CenterVertically else Alignment.Top)) {
                if (step == 0) Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { Image(painterResource(R.drawable.bluefox), stringResource(R.string.ui_name), Modifier.size(80.dp)) }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (step > 2 && step != 5) Echo(state, 52.dp)
                    Text(stringResource(titles.getOrElse(step) { R.string.ui_error }),
                        Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold, textAlign = if (step <= 2) TextAlign.Center else TextAlign.Start)
                }
                if (step != 2 && (state.status.isNotBlank() || state.active)) Status(state, act)
                when (step) {
                    0 -> {
                        Text(stringResource(R.string.fox_intro), Modifier.fillMaxWidth(), textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Languages(state, act)
                    }
                    1 -> {
                        ChoiceWheel(state.wakeOptions.map { it to it }, state.wakeChoice, !state.active) { act("wakeChoice", it) }
                        Text(stringResource(R.string.fox_phrase_help), Modifier.fillMaxWidth(), textAlign = TextAlign.Center,
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    2 -> Guide(state, act, attempted)
                    3 -> ModelSettings(state, act, { if (current) modelReady = it }, ask)
                    4 -> PersonalSettings(state, act)
                    5 -> OrbSettings(state, act)
                    6 -> ToolSettings(state, act)
                    7 -> {
                        Text(stringResource(R.string.fox_review_help))
                        Categories(state, null)
                    }
                }
            }
        }
        Box(Modifier.fillMaxWidth().height(88.dp), contentAlignment = Alignment.Center) {
            if (step == 2 && !state.enrolled) {
                MicButton(enabled = !state.active && state.error == null,
                    label = stringResource(if (attempted) R.string.ui_retry else R.string.ui_start), diameter = 64.dp) {
                    if (settled) { attempted = true; act("record", "") }
                }
            } else {
                val allowed = when (step) {
                    1 -> phraseReady
                    3 -> modelReady
                    7 -> phraseReady && state.enrolled && state.hasKey
                    else -> true
                }
                val label = stringResource(when {
                    step == 7 -> R.string.fox_finish
                    step == 5 && !state.orbEnabled -> R.string.fox_leave_off
                    step == 6 -> R.string.fox_keep_tools
                    else -> R.string.fox_next
                })
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    FilledIconButton(onClick = {
                        if (settled) { focus.clearFocus(); act("setupNext", "") }
                    }, enabled = allowed && !state.active && state.error == null,
                        modifier = Modifier.size(64.dp).semantics { contentDescription = label }) {
                        val ink = LocalContentColor.current
                        Canvas(Modifier.size(28.dp)) {
                            val u = size.minDimension / 24f
                            fun line(x: Int, y: Int, endX: Int, endY: Int) = drawLine(ink,
                                Offset(x * u, y * u), Offset(endX * u, endY * u), 2.2f * u, StrokeCap.Round)
                            if (step == 7) {
                                line(4, 12, 10, 18)
                                line(10, 18, 20, 6)
                            } else {
                                line(4, 12, 20, 12)
                                line(13, 5, 20, 12)
                                line(13, 19, 20, 12)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SetupSteps(step: Int, total: Int, motion: Boolean) {
    val colors = MaterialTheme.colorScheme
    key(colors.primary, colors.surface, total) {
        AndroidView(modifier = Modifier.fillMaxWidth().height(36.dp), factory = { context ->
            StepView(context).apply {
                val density = resources.displayMetrics.density
                state.stepsNumber(total).animationType(StepView.ANIMATION_ALL).animationDuration(230)
                    .selectedCircleRadius((12 * density).toInt()).doneCircleRadius((10 * density).toInt())
                    .stepNumberTextSize((13 * density).toInt()).stepLineWidth((2 * density).toInt())
                    .selectedCircleColor(colors.primary.toArgb()).selectedStepNumberColor(colors.onPrimary.toArgb())
                    .doneCircleColor(colors.primary.toArgb()).doneStepMarkColor(colors.onPrimary.toArgb())
                    .doneStepLineColor(colors.primary.toArgb()).nextStepLineColor(colors.outline.toArgb())
                    .nextStepCircleEnabled(true).nextStepCircleColor(colors.surfaceVariant.toArgb())
                    .nextTextColor(colors.onSurfaceVariant.toArgb()).commit()
                importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO
                go(step, false)
                tag = step
            }
        }, update = { view ->
            if (view.tag != step) {
                view.tag = step
                view.go(step, motion && android.animation.ValueAnimator.areAnimatorsEnabled())
            }
        })
    }
}

@Composable
private fun onOff(value: Boolean) = stringResource(if (value) R.string.fox_on else R.string.fox_off)

@Composable
private fun Categories(state: ScreenState, navigate: ((Page) -> Unit)?) {
    val language = stringResource(if (state.english) R.string.ui_english else R.string.ui_chinese)
    val rows = listOf(
        Page.Voice to stringResource(R.string.fox_voice_summary, state.wakeChoice,
            stringResource(if (state.enrolled) R.string.fox_enrolled else R.string.fox_missing), onOff(state.listening)),
        Page.Model to stringResource(R.string.fox_model_summary, providerLabel(state.provider, state.english),
            state.model, stringResource(if (state.hasKey) R.string.fox_key_ok else R.string.fox_missing)),
        Page.Tools to stringResource(R.string.fox_tools_summary, state.grants.values.count { it == Grant.ALWAYS },
            state.grants.values.count { it == Grant.DENY }, state.trustedApps.size),
        Page.Orb to stringResource(R.string.fox_orb_summary, onOff(state.orbEnabled), onOff(state.overlay)),
        Page.Personal to stringResource(R.string.fox_personal_summary, language, onOff(state.voiceReplies), onOff(state.motion)),
        Page.About to stringResource(R.string.fox_about_summary, onOff(state.assistantDefault))
    )
    Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
        Column {
            rows.forEachIndexed { index, (page, detail) ->
                if (index > 0) HorizontalDivider(Modifier.padding(start = 64.dp, end = 16.dp),
                    color = MaterialTheme.colorScheme.outline.copy(alpha = .14f))
                PreferenceRow(stringResource(page.title), detail, index, navigate?.let { go -> { go(page) } })
            }
        }
    }
}

@Composable
private fun About(state: ScreenState, act: Action, clear: () -> Unit) {
    Section(stringResource(R.string.ui_name), stringResource(R.string.fox_diagnostics)) {
        Echo(state, 76.dp)
        Text(stringResource(R.string.build_version, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE),
            style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        Text(stringResource(R.string.fox_about_summary, onOff(state.assistantDefault)))
        Text(stringResource(R.string.fox_orb_summary, onOff(state.orbEnabled), onOff(state.overlay)))
        Text(stringResource(if (state.enrolled) R.string.fox_enrolled else R.string.ui_samples))
        Text(stringResource(if (state.hasKey) R.string.fox_saved else R.string.fox_required))
        FilledTonalButton(onClick = { act("setupReview", "") }, enabled = !state.active) {
            Text(stringResource(R.string.fox_review))
        }
        TextButton(onClick = { act("appPermissions", "") }) { Text(stringResource(R.string.tools_android)) }
        if (state.messages.isNotEmpty()) TextButton(onClick = clear, enabled = !state.active) {
            Text(stringResource(R.string.ui_clear_chat), color = MaterialTheme.colorScheme.error)
        }
    }
}
