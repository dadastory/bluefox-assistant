package ai.bluefox

import android.Manifest.permission.*
import android.app.*
import android.content.Context
import android.content.res.Configuration
import android.os.LocaleList
import android.media.AudioManager
import android.os.BatteryManager
import java.util.Locale
import java.time.LocalTime
import android.content.Intent
import android.content.pm.PackageManager.PERMISSION_GRANTED
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject

class MainActivity : ComponentActivity() {
    private val app get() = application as Bluefox
    private var pendingOrb = false
    private var pending = ""
    private var granted = ""
    private val toolPermissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { results ->
        if (results.values.any { !it }) app.problem(app.label(R.string.agent_permission))
    }
    private val permissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        val request = pending
        pending = ""
        if (checkSelfPermission(RECORD_AUDIO) != PERMISSION_GRANTED) app.problem(app.label(R.string.mic_denied))
        else { granted = request; dispatchMic() }
    }
    private fun requestMic(action: String) {
        if (pending.isNotEmpty() || app.locked) return
        if (!app.state.value.setupComplete && (action != "record" || app.state.value.onboardingStep != 2)) return
        val needed = mutableListOf(RECORD_AUDIO)
        if (action == "listen" && Build.VERSION.SDK_INT >= 33) needed.add(POST_NOTIFICATIONS)
        pending = action
        permissions.launch(needed.toTypedArray())
    }
    private fun dispatchMic() {
        if (!hasWindowFocus() || lifecycle.currentState != androidx.lifecycle.Lifecycle.State.RESUMED) return
        if (granted.isNotEmpty()) {
            val action = granted
            granted = ""
            if (!app.locked && (action != "assistant" || SystemAssistant.canInvoke(this)))
                app.act(if (action == "assistant") "mic" else action, "")
        } else if (!app.state.value.setupComplete) {
            SystemAssistant.clear()
            FoxOrbService.consume(this)
        } else when (FoxOrbService.consume(this)) {
            "mic" -> { app.openChat(); requestMic("mic") }
            "chat" -> app.openChat()
            else -> if (SystemAssistant.consume(this)) requestMic("assistant")
        }
    }
    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); setIntent(intent); dispatchMic() }
    override fun onPostResume() { super.onPostResume(); dispatchMic() }
    override fun onWindowFocusChanged(hasFocus: Boolean) { super.onWindowFocusChanged(hasFocus); if (hasFocus) dispatchMic() }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        setContent {
            val state = app.state.collectAsState().value
            val localized = remember(LocalConfiguration.current, state.english) {
                translated(if (state.english) "en" else "zh")
            }
            CompositionLocalProvider(LocalContext provides localized,
                LocalConfiguration provides localized.resources.configuration) {
                AssistantScreen(state, ::dispatch)
            }
        }
    }
    private fun dispatch(action: String, data: String) {
        when {
            action == "language" -> {
                if (Build.VERSION.SDK_INT >= 33) {
                    getSystemService(LocaleManager::class.java)!!.applicationLocales = when (data) {
                        "system" -> LocaleList.getEmptyLocaleList()
                        "zh" -> LocaleList.forLanguageTags("zh-Hans")
                        else -> LocaleList.forLanguageTags("en")
                    }
                } else {
                    getSharedPreferences("assistant", MODE_PRIVATE).edit().putString("locale", data).apply()
                }
                app.refreshLanguage(data)
            }
            action == "calendarRead" -> toolPermissions.launch(arrayOf(READ_CALENDAR))
            action == "calendarWrite" -> toolPermissions.launch(arrayOf(READ_CALENDAR,WRITE_CALENDAR))
            action == "cameraGrant" -> toolPermissions.launch(arrayOf(CAMERA))
            action == "notifyGrant" && Build.VERSION.SDK_INT >= 33 -> toolPermissions.launch(arrayOf(POST_NOTIFICATIONS))
            action == "appPermissions" || action == "notifyGrant" -> runCatching {
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:$packageName")))
            }.onFailure { app.problem(app.label(R.string.agent_no_handler)) }
            action == "toggleOrb" && !app.state.value.orbEnabled && !Settings.canDrawOverlays(this) -> {
                pendingOrb = true
                runCatching { startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))) }
                    .onFailure { pendingOrb=false; app.problem(app.label(R.string.float_denied)) }
            }
            action == "overlay" -> runCatching {
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            }.onFailure { app.problem(app.label(R.string.float_denied)) }
            action == "assistantSettings" -> if (!SystemAssistant.openAssistantSettings(this)) app.problem(app.label(R.string.assistant_settings_unavailable))
            action == "defaultApps" -> if (!SystemAssistant.openDefaultApps(this)) app.problem(app.label(R.string.assistant_settings_unavailable))
            action == "mic" || action == "record" || (action == "listen" && !app.state.value.listening) -> requestMic(action)
            else -> app.act(action, data)
        }
    }
    override fun onResume() {
        super.onResume()
        app.refreshLanguage(app.languageChoice())
        app.visible = true
        app.resumeSetup(pendingOrb)
        pendingOrb=false
        if (app.state.value.setupComplete && checkSelfPermission(RECORD_AUDIO) == PERMISSION_GRANTED) app.prepareInput()
        app.state.update { it.copy(overlay=Settings.canDrawOverlays(this),assistantDefault=SystemAssistant.isDefault(this)) }
    }
    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) {
            app.visible = false
            FoxOrbService.sync(this)
            granted = ""
            app.leaveForeground()
        }
        if (!isChangingConfigurations && app.state.value.recording) app.act("cancel", "")
    }
}

class Bluefox : Application() {
    private val policies by lazy { ToolPolicy(this) }
    private val vault by lazy { Vault(this) }
    private fun initial(): ScreenState {
        val choice = languageChoice()
        val en = englishFor(choice)
        return vault.config().copy(grants=policies.snapshot(),language=choice,english=en,
            wakeOptions=wakeOptions(en),wakeChoice=vault.phrase(en),overlay=Settings.canDrawOverlays(this))
    }
    val state by lazy { MutableStateFlow(initial()) }
    val localized get() = translated(if (s.english) "en" else "zh")
    fun label(id: Int): String {
        val value = localized.getString(id)
        return when (id) {
            R.string.notification_detail, R.string.waiting_wake, R.string.say_phrase, R.string.empty_audio ->
                value.replace(if (s.english) "Hey Blue" else "小蓝小蓝", s.wakeChoice)
            else -> value
        }
    }
    private val orbIntent get() = Intent(this,FoxOrbService::class.java)
    fun openChat() { state.update { it.copy(chatRequest=it.chatRequest+1) } }
    private fun syncOrb() {
        if (s.orbEnabled && !Settings.canDrawOverlays(this)) {
            vault.orb(false)
            state.update { it.copy(orbEnabled=false,overlay=false) }
        }
        if (!s.setupComplete || !s.orbEnabled) stopService(orbIntent)
        else if (visible && !locked) runCatching { startForegroundService(orbIntent) }.onFailure {
            vault.orb(false)
            state.update { it.copy(orbEnabled=false,error=label(R.string.service_failed)) }
        }
        FoxOrbService.sync(this)
    }
    fun resumeSetup(enableOrb: Boolean) {
        val allowed = Settings.canDrawOverlays(this)
        if (enableOrb && allowed && (s.setupComplete || s.onboardingStep == 5)) vault.orb(true)
        val saved = vault.config()
        if (!saved.setupComplete && s.listening) stopListening()
        state.update { it.copy(overlay=allowed,orbEnabled=saved.orbEnabled,hasKey=saved.hasKey,
            enrolled=saved.enrolled,onboardingStep=saved.onboardingStep,setupComplete=saved.setupComplete) }
        syncOrb()
    }
    private fun setupAction(event: String) {
        if (!visible || locked || s.busy || s.recording || s.awake || s.speaking) return
        val gate = when {
            event=="setupReview" && s.setupComplete -> SetupGate(0,false)
            s.setupComplete -> return
            event=="setupBack" -> SetupGate((s.onboardingStep-1).coerceAtLeast(0),false)
            event=="setupNext" -> {
                val saved = vault.config()
                s.copy(enrolled=saved.enrolled,hasKey=saved.hasKey).nextGate()
            }
            else -> return
        }
        if (!gate.complete && s.listening) stopListening()
        if (gate.step < 2) clearSamples()
        vault.onboarding(gate.step,gate.complete)
        state.update { it.copy(onboardingStep=gate.step,setupComplete=gate.complete,status="",error=null,enrollment=samples.size) }
        syncOrb()
        if (gate.complete && checkSelfPermission(RECORD_AUDIO)==PERMISSION_GRANTED) prepareInput()
    }
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        refreshLanguage(languageChoice())
    }
    fun refreshLanguage(choice: String) {
        val english = englishFor(choice)
        if (s.language == choice && s.english == english) return
        cancelInput()
        val old = turn
        old?.cancel()
        approval?.complete(false)
        if (s.listening) stopListening()
        disposeAgent()
        state.update { it.copy(language=choice,english=english,wakeChoice=vault.phrase(english),wakeOptions=wakeOptions(english),status="",error=null,confirmation=null,level=0f) }
        scope.launch {
            old?.join()
            clearSamples()
            state.update { it.copy(enrollment=0,status="") }
        }
    }
    private val s get() = state.value
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val audio = Mutex()
    // Only accessed under audio. One native synthesizer per listening session.
    private var listeningEngine: VoiceEngine? = null
    private var readingEngine: VoiceEngine? = null
    private var readerExpiry: Job? = null
    private var preparing: Job? = null
    private var pendingLaunch: LaunchTarget? = null
    private var readerEnglish = false
    private var readerPhrase = ""
    private val samples = mutableListOf<FloatArray>()
    private var turn: Job? = null
    private var agent: AssistantAgent? = null
    private var approval: CompletableDeferred<Boolean>? = null
    @Volatile var visible = false
    private var inputJob: Job? = null
    private var foregroundOnly = true
    private var listeningJob: Job? = null
    private val service get() = Intent(this, WakeService::class.java)
    val locked get() = getSystemService(KeyguardManager::class.java)?.isKeyguardLocked != false
    fun problem(text: String) { state.update { it.copy(error=text) } }
    private fun status(text: String) { state.update { it.copy(status=text) } }
    private fun clearSamples() { samples.forEach { it.fill(0f) }; samples.clear() }
    private fun disposeAgent() {
        policies.resetSession()
        state.update { it.copy(grants=policies.snapshot()) }
        val old = agent ?: return
        agent = null
        scope.launch(Dispatchers.IO) { runCatching { old.close() } }
    }
    private fun reload(message: String) {
        disposeAgent()
        val fresh = initial()
        if (!fresh.setupComplete && s.listening) stopListening()
        state.value = fresh.copy(status=message,listening=s.listening,enrollment=s.enrollment,assistantDefault=s.assistantDefault)
        syncOrb()
    }
    fun act(event: String, payload: String) {
        try {
            if (!s.setupComplete && event in setOf("send","mic","listen","rememberLaunch","confirm")) return
            when (event) {
                "setupBack" -> if (s.recording) {
                    val recording = turn
                    val step = s.onboardingStep
                    scope.launch {
                        recording?.cancelAndJoin()
                        if (s.onboardingStep == step) setupAction(event)
                    }
                } else setupAction(event)
                "setupNext", "setupReview" -> setupAction(event)
                "wakeChoice" -> if (payload in s.wakeOptions && payload != s.wakeChoice && !s.busy && !s.recording && !s.awake) {
                    if (s.listening) stopListening()
                    clearSamples()
                    vault.wakeChoice(s.english,payload)
                    state.update { it.copy(wakeChoice=payload,enrollment=0,status="") }
                }
                "toggleMotion" -> { vault.motion(!s.motion); state.update { it.copy(motion=!it.motion) } }
                "toggleOrb", "disableOrb" -> {
                    val enable = event=="toggleOrb" && !s.orbEnabled && visible && Settings.canDrawOverlays(this)
                    vault.orb(enable)
                    state.update { it.copy(orbEnabled=enable) }
                    syncOrb()
                }
                "policy" -> if (!locked && visible && !s.busy) {
                    val op = Op.valueOf(payload.substringBefore(':'))
                    policies.choose(op,Grant.valueOf(payload.substringAfter(':')))
                    state.update { it.copy(grants=policies.snapshot()) }
                }
                "revokeLaunch" -> {
                    vault.revoke(payload)
                    state.update { it.copy(trustedApps=vault.trustedApps()) }
                }
                "rememberLaunch" -> {
                    val target = pendingLaunch ?: return
                    val reply = approval ?: return
                    if (!locked && visible && !reply.isCompleted) {
                        vault.remember(target)
                        state.update { it.copy(trustedApps=vault.trustedApps()) }
                        reply.complete(true)
                    }
                }
                "confirm", "deny" -> approval?.complete(event == "confirm" && !locked && visible)
                "dismissError" -> state.update { it.copy(error=null) }
                "toggleVoice" -> {
                    vault.voiceReplies(!s.voiceReplies)
                    state.update { it.copy(voiceReplies=!it.voiceReplies) }
                }
                "toggleSpeech" -> {
                    vault.speech(!s.voiceEnabled)
                    state.update { it.copy(voiceEnabled=!it.voiceEnabled) }
                }
                "toggleHaptics" -> {
                    vault.haptics(!s.haptics)
                    state.update { it.copy(haptics=!it.haptics) }
                    tick()
                }
                "toggleContinuous" -> {
                    vault.continuous(!s.continuous)
                    state.update { it.copy(continuous=!it.continuous) }
                    if (!s.continuous && s.followUp) cancelInput()
                }
                "cancel" -> { turn?.cancel(); cancelInput(); tick() }
                "listen" -> if (s.listening) stopListening() else if (s.enrolled && !s.recording) startForegroundService(service)
                else -> {
                    if (s.busy || s.recording || s.speaking || s.awake) return
                    when (event) {
                        "preview", "synthPreview" -> {
                            state.update { it.copy(busy=true) }
                            turn = scope.launch {
                                val line = label(if (event == "synthPreview") R.string.synth_sample else R.string.preview_line)
                                try { play(line, preview=true) }
                                finally { state.update { it.copy(busy=false,status="") } }
                            }
                        }
                        "mic" -> if (visible) beginInput(fromWake=false)
                        "record" -> if (!s.listening && !s.enrolled) register()
                        "deleteVoice" -> if (!s.listening) {
                            vault.voice(null); clearSamples()
                            reload(label(R.string.profile_deleted))
                        }
                        "clear" -> reload(label(R.string.cleared))
                        "select" -> { vault.select(payload); reload(label(R.string.switched)) }
                        "forgetKey" -> { vault.forget(s.provider); reload(label(R.string.forgot)) }
                        "save" -> {
                            val data = JSONObject(payload)
                            vault.save(s,data.getString("endpoint"),data.getString("model"),data.optString("key").trim())
                            reload(label(R.string.saved_config))
                        }
                        "test" -> send(label(R.string.test_request), test=true)
                        "send" -> send(payload)
                    }
                }
            }
        } catch (_: Exception) { problem(label(R.string.config_problem)) }
    }

    private fun register() {
        state.update { it.copy(recording=true,trainingOffset=-1,status=label(R.string.preparing_voice)) }
        turn = scope.launch {
            try {
                val sample = withContext(Dispatchers.IO) {
                    audio.withLock {
                        takeReader().record(::level, { offset ->
                            if (isActive) state.update { it.copy(trainingOffset=offset,status=label(R.string.say_phrase)) }
                        }) { isActive }
                    }
                }
                if (sample.size < 8000) { problem(label(R.string.too_quiet)); return@launch }
                samples.add(sample)
                tick()
                if (samples.size == 3) {
                    state.update { it.copy(processingVoice=true,level=0f,status=label(R.string.fox_thinking)) }
                    val vector = withContext(Dispatchers.IO) {
                        audio.withLock { VoiceEngine(this@Bluefox,s.english).use { it.enroll(samples) } }
                    }
                    vault.voice(vector); vector.fill(0f); clearSamples()
                    state.update { it.copy(enrolled=true) }
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { problem(label(R.string.voice_retry)) }
            finally {
                if (samples.size >= 3) clearSamples()
                state.update { it.copy(recording=false,processingVoice=false,trainingOffset=-1,level=0f,enrollment=samples.size,status=if (it.enrolled) label(R.string.profile_saved) else "") }
            }
        }
    }

    private suspend fun confirm(op: Op, prompt: String): Boolean {
        if (locked) return false
        return when (policies.read(op)) {
            Grant.DENY -> false
            Grant.ASK -> promptUser(prompt,null)
            Grant.SESSION, Grant.ALWAYS -> true
        }
    }
    private suspend fun promptUser(prompt: String, target: LaunchTarget?): Boolean {
        if (locked) return false
        val reply = CompletableDeferred<Boolean>()
        approval = reply
        pendingLaunch = target
        tick()
        state.update { it.copy(confirmation=prompt,launchPrompt=target?.pkg,status=label(R.string.approve_in_app)) }
        return try { withTimeoutOrNull(45_000) { reply.await() } == true && !locked }
        finally { approval=null; pendingLaunch=null; state.update { it.copy(confirmation=null,launchPrompt=null) } }
    }
    private suspend fun openLocal(target: LaunchTarget, follow: Boolean): String {
        if (locked) return label(R.string.agent_unlock)
        if (policies.read(Op.APP) == Grant.DENY) return label(R.string.agent_declined)
        if (follow || !vault.trusted(target)) {
            val prompt = localized.getString(R.string.launch_prompt,target.label,target.pkg)
            if (!promptUser(prompt,target)) return label(R.string.agent_declined)
        }
        val current = withContext(Dispatchers.IO) { runCatching { launchTarget(target.label) }.getOrNull() }
        if (current != target) return label(R.string.agent_no_match)
        currentCoroutineContext().ensureActive()
        if (locked) return label(R.string.agent_unlock)
        return try {
            startActivity(target.intent())
            localized.getString(R.string.launch_requested,target.label)
        } catch (_: SecurityException) { label(R.string.agent_permission) }
          catch (_: android.content.ActivityNotFoundException) { label(R.string.agent_no_handler) }
    }

    private fun send(text: String, test: Boolean = false, voice: Boolean = false, follow: Boolean = false) {
        if (text.isBlank() || s.busy || locked || (!s.setupComplete && !test)) return
        val cfg = s
        if (!cfg.hasKey && test) { problem(label(R.string.missing_key)); return }
        val intent = if (test) null else localIntent(text,cfg.english)
        val requested = if (test) null else launchLabel(text)
        val history = cfg.messages + (true to text)
        state.update { it.copy(busy=true,status=if (intent == null && requested == null && cfg.hasKey) label(R.string.connecting) else "",messages=if (test) cfg.messages else history) }
        val allowFollow = voice && s.continuous
        turn = scope.launch {
            var answered = false
            var outcome = ""
            var temporary: AssistantAgent? = null
            try {
                if (requested != null) {
                    val target = withContext(Dispatchers.IO) { runCatching { launchTarget(requested) }.getOrNull() }
                    if (target != null) {
                        val result = openLocal(target,follow)
                        state.update { it.copy(messages=history + (false to result)) }
                        return@launch
                    }
                    if (!cfg.hasKey) {
                        state.update { it.copy(messages=history + (false to label(R.string.agent_no_match))) }
                        return@launch
                    }
                }
                if (intent != null || !cfg.hasKey) {
                    val response = offline(intent)
                    state.update { it.copy(messages=history + (false to response.text)) }
                    play(response.text,voice,clips=response.clips)
                    answered = intent != null
                    return@launch
                }
                val instance = (if (test) null else agent) ?: withContext(Dispatchers.IO) {
                    AssistantAgent(localized,cfg.endpoint,cfg.model,vault.secret(cfg),::confirm,::status, test)
                }.also { if (test) temporary=it else agent=it }
                coroutineScope {
                    val speech = Channel<String>(Channel.CONFLATED)
                    val read = !test && (if (voice) cfg.voiceReplies else cfg.voiceEnabled)
                    val reader = launch {
                        if (read) play("",voice,snapshots=speech)
                    }
                    try {
                        val result = withTimeout(120_000) {
                            withContext(Dispatchers.IO) {
                                instance.ask(text) { partial ->
                                    if (!test) state.update { it.copy(messages=history + (false to partial)) }
                                    if (read) speech.trySend(partial)
                                }
                            }
                        }
                        if (test) outcome=label(R.string.connected) else {
                            state.update { it.copy(messages=history + (false to result)) }
                            if (read) speech.trySend(result)
                        }
                        speech.close()
                        reader.join()
                        answered = !test
                    } finally {
                        reader.cancel()
                        speech.cancel()
                    }
                }
            } catch (_: TimeoutCancellationException) {
                problem(label(R.string.request_timeout)); if (!test) disposeAgent()
                if (voice) play(label(R.string.request_timeout),true)
            }
            catch (e: CancellationException) { outcome=label(R.string.turn_stopped); if (!test) disposeAgent(); throw e }
            catch (_: Exception) {
                problem(label(R.string.model_error))
                if (voice) play(label(R.string.model_error),true)
                if (!test) disposeAgent()
            } finally {
                temporary?.let { scope.launch(Dispatchers.IO) { runCatching { it.close() } } }
                state.update { it.copy(busy=false,speaking=false,status=outcome,confirmation=null) }
                if (isActive && answered && allowFollow && s.continuous && s.error == null && !locked &&
                    (visible || (!foregroundOnly && s.listening && s.overlay))) {
                    beginInput(fromWake=!foregroundOnly,follow=true)
                }
            }
        }
    }

    private fun level(value: Float) { state.update { it.copy(level=value) } }
    private fun offline(intent: LocalIntent?): LocalReply = when (intent) {
        LocalIntent.TIME -> {
            val now=LocalTime.now()
            val time=if (s.english) spokenTime(now.hour,now.minute) else "${now.hour}点${now.minute}分"
            LocalReply(localized.getString(R.string.clock_reply,time),clockClips(now.hour,now.minute,s.english))
        }
        LocalIntent.BATTERY -> {
            val n=getSystemService(BatteryManager::class.java)?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1
            LocalReply(if (n in 0..100) localized.getString(R.string.charge_reply,n) else label(R.string.charge_unknown),batteryClips(n,s.english))
        }
        null -> LocalReply(label(R.string.missing_key))
    }
    // Retain the loaded model briefly, never the audio or reply text.
    // Load recognizer/VAD only. Never start AudioRecord from an Activity lifecycle callback.
    fun prepareInput() {
        if (!visible || locked || s.listening || s.awake || s.busy || preparing?.isActive == true) return
        readerExpiry?.cancel()
        preparing = scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    audio.withLock {
                        if (visible && !s.listening && !s.recording && !s.busy) takeReader().warmInput()
                    }
                }
            } catch (e: CancellationException) { throw e }
              catch (_: Exception) { /* Retry on explicit input, where errors are visible. */ }
            finally { if (!s.listening && !visible) expireReader() }
        }
    }
    private fun expireReader() {
        readerExpiry?.cancel()
        readerExpiry = scope.launch(Dispatchers.IO) {
            delay(60_000)
            audio.withLock { if (!visible) { readingEngine?.close(); readingEngine = null } }
        }
    }
    private fun takeReader(): VoiceEngine {
        if (readerEnglish != s.english || readerPhrase != s.wakeChoice) { readingEngine?.close(); readingEngine = null }
        readerEnglish = s.english
        readerPhrase = s.wakeChoice
        return readingEngine ?: playbackEngine().also { readingEngine = it }
    }
    private fun playbackEngine() = VoiceEngine(this, s.english, s.wakeChoice)
    private fun muted() = getSystemService(AudioManager::class.java)?.getStreamVolume(AudioManager.STREAM_MUSIC) == 0
    private suspend fun play(text: String, voice: Boolean=false, preview: Boolean=false, clips: List<String> = emptyList(), snapshots: Channel<String>? = null) {
        fun enabled() = preview || (if (voice) s.voiceReplies else s.voiceEnabled)
        if (!enabled() || locked) return
        if (muted()) { problem(label(R.string.muted_audio)); return }
        if (snapshots == null) state.update { it.copy(speaking=true,status=label(R.string.reading_reply)) }
        try {
            withContext(Dispatchers.IO) {
                audio.withLock {
                    val engine = listeningEngine ?: takeReader()
                    val active = { isActive && !locked && enabled() }
                    if (snapshots == null) engine.speak(text,clips,active)
                    else engine.stream(active) { emit ->
                        // Overlap FP32 initialization with the remote request.
                        if (active()) engine.warmSpeech()
                        val segments = SpeechSegments(s.english)
                        var last = ""
                        suspend fun enqueue(fragment: String) {
                            if (fragment.isBlank() || !active()) return
                            if (!s.speaking) state.update { it.copy(speaking=true,status=label(R.string.reading_reply)) }
                            emit(fragment)
                        }
                        for (snapshot in snapshots) {
                            if (!active()) break
                            last = snapshot
                            enqueue(segments.accept(snapshot))
                        }
                        enqueue(segments.accept(last,final=true))
                    }
                }
            }
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { problem(label(R.string.play_error)) }
        finally {
            if (!s.listening) expireReader()
            state.update { it.copy(speaking=false) }
        }
    }
    private fun tick() {
        if (!s.haptics || locked) return
        runCatching {
            if (Settings.System.getInt(contentResolver, Settings.System.HAPTIC_FEEDBACK_ENABLED, 1) == 0) return
            val vibrator = getSystemService(android.os.VibratorManager::class.java)?.defaultVibrator ?: return
            if (vibrator.hasVibrator()) vibrator.vibrate(android.os.VibrationEffect.createPredefined(android.os.VibrationEffect.EFFECT_TICK))
        }
    }

    fun leaveForeground() {
        if (!s.listening) expireReader()
        if (foregroundOnly || s.followUp && !s.overlay) cancelInput()
    }
    fun cancelInput() {
        inputJob?.cancel()
        if (s.awake) clearInput()
    }
    private fun clearInput() {
        state.update { it.copy(awake=false,paused=false,followUp=false,partial="",level=0f,status="") }
    }

    // All entries share one capture job. Mark awake before waiting for KWS to release audio.
    private fun beginInput(fromWake: Boolean, follow: Boolean = false) {
        if (!s.setupComplete || s.busy || s.recording || s.awake || locked || (fromWake && !s.listening)) return
        foregroundOnly = !fromWake
        state.update { it.copy(awake=true,partial="",paused=false,followUp=follow,level=0f,
            status=label(if (fromWake && !follow && s.voiceReplies && !muted()) R.string.ack else if (fromWake || follow) R.string.speak_now else R.string.preparing_voice),error=null) }
        val job = scope.launch(start=CoroutineStart.LAZY) {
            try {
                if (follow) delay(300)
                val text = withContext(Dispatchers.IO) {
                    audio.withLock {
                        val engine = listeningEngine ?: takeReader()
                        val active = { isActive && s.awake && !locked && (if (fromWake) s.listening else visible) }
                        if (!active()) return@withLock ""
                        if (fromWake && !follow && s.voiceReplies && !muted()) {
                            status(label(R.string.ack))
                            engine.speak(label(R.string.ack),active=active)
                        }
                        engine.capture(follow, onReady={
                            if (active()) {
                                status(label(if (follow) R.string.turn_ui_listening_again else R.string.speak_now))
                                tick()
                            }
                        }, onLevel={ if (active()) level(it) }, update={ partial, paused ->
                            if (active()) state.update { it.copy(partial=partial,paused=paused) }
                        }, active=active)
                    }
                }
                ensureActive()
                if (locked || !s.awake || (!fromWake && !visible)) return@launch
                clearInput()
                if (text.isNotBlank()) {
                    tick()
                    send(text,voice=true,follow=follow)
                } else if (!follow) {
                    val prompt=label(R.string.empty_audio)
                    status(prompt)
                    if (fromWake) {
                        state.update { it.copy(busy=true) }
                        turn=scope.launch {
                            try { play(prompt,true) } finally { state.update { it.copy(busy=false,status=prompt) } }
                        }
                    }
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { problem(label(R.string.voice_failed)) }
            finally {
                if (inputJob === coroutineContext.job) {
                    inputJob=null
                    if (s.awake) clearInput()
                    if (!s.listening) expireReader()
                }
            }
        }
        inputJob = job
        job.start()
    }

    fun startListening() {
        if (s.listening || !s.setupComplete) return
        state.update { it.copy(listening=true,status=label(R.string.preparing_voice)) }
        listeningJob = scope.launch {
            try {
                val profile = vault.profile()
                val engine = audio.withLock { takeReader().also { readingEngine = null } }
                var warmup: Job? = null
                try {
                    withContext(Dispatchers.IO) {
                        audio.withLock {
                            engine.warmInput()
                            if (s.voiceReplies) engine.prepareCue(label(R.string.ack))
                            ensureActive()
                            listeningEngine = engine
                        }
                    }
                    warmup = launch(Dispatchers.IO) {
                        if (s.voiceReplies) runCatching { engine.warmSpeech() }
                    }
                    if (!s.busy && !s.awake) status(label(R.string.waiting_wake))
                    while (isActive) {
                        if (s.busy || s.recording || s.awake) { delay(100); continue }
                        val verified = withContext(Dispatchers.IO) {
                            audio.withLock { engine.awaitWake(profile) { isActive && !s.busy && !s.awake } }
                        }
                        if (verified && !s.busy && !s.awake) {
                            if (!locked) beginInput(fromWake=true)
                            else if (s.voiceReplies && !muted()) withContext(Dispatchers.IO) {
                                audio.withLock { engine.speak(label(R.string.unlock_first)) { isActive && locked } }
                            }
                        }
                    }
                } finally {
                    profile.fill(0f)
                    withContext(NonCancellable + Dispatchers.IO) {
                        warmup?.cancelAndJoin()
                        audio.withLock {
                            if (listeningEngine === engine) listeningEngine = null
                            engine.close()
                        }
                    }
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { problem(label(R.string.voice_failed)); stopListening() }
        }
    }
    fun stopListening() {
        cancelInput()
        listeningJob?.cancel(); listeningJob=null
        state.update { it.copy(listening=false,awake=false,status=if (it.busy) it.status else "") }
        stopService(service)
    }
}
