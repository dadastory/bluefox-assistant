package ai.bluefox

import android.app.Activity
import android.app.KeyguardManager
import android.app.role.RoleManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.service.voice.VoiceInteractionService
import android.service.voice.VoiceInteractionSession
import android.service.voice.VoiceInteractionSessionService
import androidx.lifecycle.Lifecycle
import java.util.UUID

class BlueVoiceService : VoiceInteractionService() {
    override fun onReady() {
        super.onReady()
        setDisabledShowContext(VoiceInteractionSession.SHOW_WITH_ASSIST or
            VoiceInteractionSession.SHOW_WITH_SCREENSHOT)
    }

    override fun onShutdown() {
        SystemAssistant.clear()
        super.onShutdown()
    }
}

class BlueSessionService : VoiceInteractionSessionService() {
    override fun onNewSession(args: Bundle?): VoiceInteractionSession = BlueSession(this)
}

private class BlueSession(context: Context) : VoiceInteractionSession(context) {
    override fun onPrepareShow(args: Bundle?, showFlags: Int) {
        setUiEnabled(false) // MainActivity is the only voice UI.
    }

    override fun onShow(args: Bundle?, showFlags: Int) {
        // Never forward caller-supplied arguments. Reject local/app invocations even
        // when mixed with a system source. Ignore the requested context flags.
        val system = SHOW_SOURCE_ASSIST_GESTURE
        val other = SHOW_SOURCE_PUSH_TO_TALK or SHOW_SOURCE_ACTIVITY or SHOW_SOURCE_APPLICATION or
            SHOW_SOURCE_NOTIFICATION or SHOW_SOURCE_AUTOMOTIVE_SYSTEM_UI
        if (showFlags and system == 0 || showFlags and other != 0 || !SystemAssistant.canInvoke(context)) {
            hide()
            return
        }
        try {
            startAssistantActivity(SystemAssistant.issue(context))
        } catch (_: RuntimeException) {
            SystemAssistant.clear()
            hide()
        }
    }
}

internal object SystemAssistant {
    // Session and activity callbacks run on the same main thread. A launcher intent,
    // task restoration or process restart must never be sufficient to start the mic.
    private const val EXTRA_TOKEN = "ai.bluefox.assistant.TOKEN"
    private var token: String? = null
    private var expiresAt = 0L

    internal fun issue(context: Context): Intent {
        val nonce = UUID.randomUUID().toString()
        token = nonce
        expiresAt = SystemClock.elapsedRealtime() + 5_000
        return Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS)
            .putExtra(EXTRA_TOKEN, nonce)
    }

    internal fun clear() { token = null }

    fun consume(activity: MainActivity): Boolean {
        val expected = token ?: return false
        if (SystemClock.elapsedRealtime() >= expiresAt) {
            clear()
            return false
        }
        if (!activity.hasWindowFocus() || activity.lifecycle.currentState != Lifecycle.State.RESUMED) return false
        val intent = activity.intent ?: return false
        if (runCatching { intent.getStringExtra(EXTRA_TOKEN) }.getOrNull() != expected) return false
        clear()
        intent.removeExtra(EXTRA_TOKEN)
        return !activity.isFinishing && !activity.isDestroyed && canInvoke(activity)
    }

    fun isDefault(context: Context): Boolean = runCatching {
        val roles = context.getSystemService(RoleManager::class.java) ?: return false
        roles.isRoleAvailable(RoleManager.ROLE_ASSISTANT) && roles.isRoleHeld(RoleManager.ROLE_ASSISTANT) &&
            VoiceInteractionService.isActiveService(context, ComponentName(context, BlueVoiceService::class.java))
    }.getOrDefault(false)

    fun canInvoke(context: Context): Boolean {
        val guard = context.getSystemService(KeyguardManager::class.java) ?: return false
        return isDefault(context) && context.getSystemService(PowerManager::class.java)?.isInteractive == true &&
            !guard.isKeyguardLocked && !guard.isDeviceLocked
    }

    fun openAssistantSettings(activity: Activity): Boolean =
        runCatching {
            activity.startActivity(Intent(Settings.ACTION_VOICE_INPUT_SETTINGS).setPackage("com.android.settings"))
        }.isSuccess || openDefaultApps(activity)

    // NX1 handles the default-app list in PermissionController, not com.android.settings.
    fun openDefaultApps(activity: Activity): Boolean =
        listOf("com.google.android.permissioncontroller", "com.android.permissioncontroller", "com.android.settings").any { pkg ->
            runCatching { activity.startActivity(Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS).setPackage(pkg)) }.isSuccess
        }
}
