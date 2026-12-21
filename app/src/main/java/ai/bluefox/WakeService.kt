package ai.bluefox

import android.app.*
import android.content.*
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.provider.Settings
import android.view.Gravity
import android.view.WindowManager
import kotlinx.coroutines.*

class WakeService : Service() {
    private val app get() = application as Bluefox
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val wm by lazy { getSystemService(WindowManager::class.java)!! }
    private var panel: VoicePanel? = null
    private var previousReply: Pair<Boolean, String>? = null
    private var dismiss: Job? = null
    private val screenOff = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) { hide(); app.cancelInput() }
    }
    override fun onBind(intent: Intent?) = null
    override fun onCreate() {
        super.onCreate()
        registerReceiver(screenOff, IntentFilter(Intent.ACTION_SCREEN_OFF))
        scope.launch {
            app.state.collect { state ->
                if (!state.listening || app.visible || !Settings.canDrawOverlays(this@WakeService) || app.locked) {
                    hide(); return@collect
                }
                if (!state.awake && panel == null) return@collect
                if (state.awake) previousReply = state.messages.lastOrNull()
                val title = when {
                    state.paused -> app.label(R.string.turn_ui_pause)
                    state.awake -> state.status.ifBlank { app.label(R.string.orb_listening) }
                    state.speaking -> app.label(R.string.orb_speaking)
                    state.busy -> app.label(R.string.orb_processing)
                    else -> app.label(R.string.ui_name)
                }
                val line = when {
                    state.awake -> state.partial.takeLast(160).ifBlank { app.label(R.string.turn_ui_hint) }
                    state.confirmation != null -> app.label(R.string.approve_in_app)
                    state.error != null -> app.label(R.string.notice_error)
                    else -> state.messages.lastOrNull()?.takeIf { !it.first && it !== previousReply }
                        ?.second?.takeLast(160) ?: state.status
                }
                val view = panel ?: show() ?: return@collect
                view.render(state, title, line, if (state.awake) app.label(R.string.turn_hold_cancel) else "")
                dismiss?.cancel()
                if (!state.busy && !state.awake) dismiss = launch { delay(6000); hide() }
            }
        }
    }
    private fun show(): VoicePanel? {
        val dp = resources.displayMetrics.density
        val view = VoicePanel(this).apply {
            setOnClickListener {
                hide()
                startActivity(Intent(this@WakeService, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            setOnLongClickListener { if (app.state.value.awake) app.cancelInput(); hide(); true }
        }
        val params = WindowManager.LayoutParams(
            minOf((360*dp).toInt(), wm.currentWindowMetrics.bounds.width() - (32*dp).toInt()),
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_SECURE,
            PixelFormat.TRANSLUCENT
        ).apply { gravity=Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL; y=(48*dp).toInt() }
        if (runCatching { wm.addView(view,params) }.isFailure) return null
        view.alpha=0f; view.translationY=12*dp
        view.animate().alpha(1f).translationY(0f).setDuration(180).start()
        FoxOrbService.setCaptionVisible(true)
        panel=view
        return view
    }
    private fun hide() {
        previousReply = null
        panel?.let { it.animate().cancel(); runCatching { wm.removeView(it) } }; panel=null
        FoxOrbService.setCaptionVisible(false)
    }
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!app.state.value.setupComplete) { stopSelf(); return START_NOT_STICKY }
        if (intent?.action == "STOP") { app.act("cancel", ""); stopSelf(); return START_NOT_STICKY }
        val manager = getSystemService(NotificationManager::class.java)!!
        manager.createNotificationChannel(NotificationChannel("wake", app.label(R.string.channel_voice), NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this,0,Intent(this,MainActivity::class.java),PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this,1,Intent(this,WakeService::class.java).setAction("STOP"),PendingIntent.FLAG_IMMUTABLE)
        val note = Notification.Builder(this,"wake").setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle(app.label(R.string.notification_title)).setContentText(app.label(R.string.notification_detail))
            .setOngoing(true).setContentIntent(open).addAction(Notification.Action.Builder(null,app.label(R.string.notification_stop),stop).build()).build()
        try {
            startForeground(31,note, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
            app.startListening()
        } catch (_: SecurityException) { app.problem(app.label(R.string.service_failed)); stopSelf() }
        return START_NOT_STICKY
    }
    override fun onDestroy() {
        scope.cancel(); hide(); unregisterReceiver(screenOff)
        if (app.state.value.listening) app.stopListening()
        super.onDestroy()
    }
}
