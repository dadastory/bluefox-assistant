package ai.bluefox

import android.app.*
import android.content.*
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.view.*
import android.view.WindowManager.LayoutParams
import androidx.lifecycle.Lifecycle
import kotlinx.coroutines.*
import kotlin.math.roundToInt

/** Owns only the shortcut window. Voice and private prompts stay in the existing UI flow. */
class FoxOrbService : Service() {
    companion object {
        private const val CHANNEL = "fox_orb"
        private const val STOP = "ai.bluefox.orb.STOP"
        private const val TOKEN = "ai.bluefox.orb.TOKEN"
        private val ticket = OrbTicket()
        private var running: FoxOrbService? = null
        private var captionVisible = false

        // Main-thread entry points. Refresh never starts a service from the background.
        fun sync(context: Context) {
            if (context.applicationContext is Bluefox) running?.refresh()
        }

        fun setCaptionVisible(visible: Boolean) {
            if (captionVisible == visible) return
            captionVisible = visible
            running?.refresh()
        }

        fun consume(activity: MainActivity): String? {
            if (!activity.hasWindowFocus() || activity.lifecycle.currentState != Lifecycle.State.RESUMED) return null
            val intent = activity.intent ?: return null
            val nonce = runCatching { intent.getStringExtra(TOKEN) }.getOrNull() ?: return null
            intent.removeExtra(TOKEN)
            val request = ticket.consume(nonce, SystemClock.elapsedRealtime()) ?: return null
            val service = running ?: return null
            if (activity.isDestroyed || activity.isFinishing || !service.app.visible ||
                !service.enabled() || !service.unlocked()) return null
            return if (request == "mic" && service.idle()) "mic" else "chat"
        }
    }

    private val app get() = application as Bluefox
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val windowContext by lazy {
        val display = getSystemService(DisplayManager::class.java)!!.getDisplay(Display.DEFAULT_DISPLAY)
        createDisplayContext(requireNotNull(display)).createWindowContext(LayoutParams.TYPE_APPLICATION_OVERLAY, null)
    }
    private val wm by lazy { windowContext.getSystemService(WindowManager::class.java)!! }
    private val position by lazy { getSharedPreferences("fox_orb_position", MODE_PRIVATE) }
    private var orb: FoxOrbView? = null
    private var noteLanguage: Boolean? = null
    private val permissionChange = AppOpsManager.OnOpChangedListener { _, _ ->
        scope.launch { refresh() }
    }
    private val screen = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_SCREEN_OFF) {
                ticket.clear()
                hide()
            } else refresh()
        }
    }

    override fun onBind(intent: Intent?) = null

    override fun onCreate() {
        super.onCreate()
        registerReceiver(screen, IntentFilter(Intent.ACTION_SCREEN_OFF).apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        })
        getSystemService(AppOpsManager::class.java)?.startWatchingMode(
            AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW, packageName, permissionChange)
        scope.launch { app.state.collect { refresh() } }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP) {
            shutdown()
            app.act("disableOrb", "")
        } else {
            running = this
            refresh()
        }
        return START_NOT_STICKY
    }

    private fun promote() {
        val manager = getSystemService(NotificationManager::class.java)!!
        manager.createNotificationChannel(NotificationChannel(CHANNEL, app.label(R.string.orb_channel), NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 32, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 33, Intent(this, FoxOrbService::class.java).setAction(STOP), PendingIntent.FLAG_IMMUTABLE)
        val note = Notification.Builder(this, CHANNEL).setSmallIcon(R.drawable.bluefox)
            .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentTitle(app.label(R.string.orb_channel)).setContentText(app.label(R.string.orb_hint))
            .setOngoing(true).setOnlyAlertOnce(true).setContentIntent(open)
            .addAction(Notification.Action.Builder(null, app.label(R.string.orb_stop), stop).build()).build()
        if (Build.VERSION.SDK_INT >= 34) startForeground(32, note, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(32, note)
        noteLanguage = app.state.value.english
    }

    private fun enabled() = app.state.value.run { setupComplete && orbEnabled } && Settings.canDrawOverlays(this)
    private fun unlocked() = !app.locked && getSystemService(KeyguardManager::class.java)?.isDeviceLocked == false &&
        getSystemService(PowerManager::class.java)?.isInteractive == true
    private fun idle() = app.state.value.run { !awake && !recording && !busy && !speaking && confirmation == null }

    private fun refresh() {
        if (running !== this) return
        try {
            if (!enabled()) return shutdown()
            val state = app.state.value
            if (noteLanguage != state.english) promote()
            if (!unlocked()) {
                ticket.clear()
                return hide()
            }
            if (app.visible || captionVisible) return hide()
            (orb ?: show()).render(state, app)
        } catch (_: RuntimeException) {
            shutdown()
            app.problem(app.label(R.string.service_failed))
        }
    }

    private fun open(chat: Boolean) {
        if (orb == null || app.visible || !enabled() || !unlocked()) return
        val nonce = ticket.issue(if (chat || !idle()) "chat" else "mic", SystemClock.elapsedRealtime()) ?: return
        try {
            startActivity(Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(TOKEN, nonce))
        } catch (_: RuntimeException) {
            ticket.clear()
        }
    }

    private fun show(): FoxOrbView {
        val density = windowContext.resources.displayMetrics.density
        val size = (60 * density).roundToInt()
        val metrics = wm.currentWindowMetrics
        val fit = WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()
        val insets = metrics.windowInsets.getInsetsIgnoringVisibility(fit)
        val bounds = OrbBounds(metrics.bounds.width() - insets.left - insets.right,
            metrics.bounds.height() - insets.top - insets.bottom, size, (8 * density).roundToInt())
        val params = LayoutParams(size, size, LayoutParams.TYPE_APPLICATION_OVERLAY,
            LayoutParams.FLAG_NOT_FOCUSABLE or LayoutParams.FLAG_SECURE, PixelFormat.TRANSLUCENT).apply {
            gravity = Gravity.TOP or Gravity.LEFT
            setFitInsetsTypes(fit)
            setFitInsetsIgnoringVisibility(true)
            x = bounds.edge(position.getBoolean("right", true))
            y = bounds.restore(position.getFloat("height", .55f))
        }
        val view = FoxOrbView(windowContext, params, bounds) { snap ->
            val current = orb ?: return@FoxOrbView
            if (snap) {
                val right = bounds.nearerRight(params.x)
                params.x = bounds.edge(right)
                position.edit().putBoolean("right", right).putFloat("height", bounds.fraction(params.y)).apply()
            }
            try { wm.updateViewLayout(current, params) } catch (_: RuntimeException) { shutdown() }
        }
        view.setOnClickListener { open(false) }
        view.setOnLongClickListener { open(true); true }
        wm.addView(view, params)
        orb = view
        return view
    }

    private fun hide() {
        val view = orb ?: return
        orb = null
        view.release()
        runCatching { wm.removeViewImmediate(view) }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        hide()
        refresh()
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        ticket.clear()
        refresh()
    }

    private fun shutdown() {
        release()
        stopSelf()
    }

    private fun release() {
        if (running === this) {
            running = null
            ticket.clear()
        }
        hide()
        noteLanguage = null
        stopForeground(STOP_FOREGROUND_REMOVE)
    }

    override fun onDestroy() {
        scope.cancel()
        unregisterReceiver(screen)
        getSystemService(AppOpsManager::class.java)?.stopWatchingMode(permissionChange)
        release()
        super.onDestroy()
    }
}
