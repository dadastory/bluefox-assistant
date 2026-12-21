package ai.bluefox

import android.content.Intent
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.provider.AlarmClock
import android.provider.Settings
import com.google.adk.kt.tools.BaseTool
import com.google.adk.kt.types.Type
import java.time.DayOfWeek
import java.time.LocalTime
import java.time.format.TextStyle
import kotlin.math.roundToInt

internal fun DeviceTools.clockTools(): List<BaseTool> {
    fun fixed(id: String, op: Op, label: Int, prompt: Int, action: String) =
        tool(id, context.getString(label)) {
            permit(op, context.getString(prompt)) { launch(Intent(action)) }
        }

    return listOf(
        tool("set_alarm", context.getString(R.string.clock_alarm),
            "hour" to Type.INTEGER, "minute" to Type.INTEGER) { args ->
            requestAlarm(args)
        },
        tool("set_weekly_alarm", context.getString(R.string.clock_weekly),
            "hour" to Type.INTEGER, "minute" to Type.INTEGER, "weekday" to Type.INTEGER) { args ->
            requestAlarm(args, args.number("weekday", 1..7))
        },
        fixed("show_alarms", Op.ALARM_SHOW, R.string.clock_alarms, R.string.clock_alarms_confirm,
            AlarmClock.ACTION_SHOW_ALARMS),
        tool("dismiss_alarm", context.getString(R.string.clock_dismiss)) {
            permit(Op.ALARM_DISMISS, context.getString(R.string.clock_dismiss_confirm)) {
                launch(Intent(AlarmClock.ACTION_DISMISS_ALARM)
                    .putExtra(AlarmClock.EXTRA_ALARM_SEARCH_MODE, AlarmClock.ALARM_SEARCH_MODE_NEXT))
            }
        },
        tool("snooze_alarm", context.getString(R.string.clock_snooze), "minutes" to Type.INTEGER) { args ->
            val minutes = args.number("minutes", 1..60)
            permit(Op.ALARM_DISMISS, context.getString(R.string.clock_snooze_confirm, minutes)) {
                launch(Intent(AlarmClock.ACTION_SNOOZE_ALARM)
                    .putExtra(AlarmClock.EXTRA_ALARM_SNOOZE_DURATION, minutes))
            }
        },
        tool("set_timer", context.getString(R.string.clock_timer), "seconds" to Type.INTEGER) { args ->
            val seconds = args.number("seconds", 1..86400)
            permit(Op.TIMER_CREATE, context.getString(R.string.clock_timer_confirm, seconds)) {
                launch(Intent(AlarmClock.ACTION_SET_TIMER)
                    .putExtra(AlarmClock.EXTRA_LENGTH, seconds)
                    .putExtra(AlarmClock.EXTRA_SKIP_UI, false))
            }
        },
        fixed("show_timers", Op.TIMER_SHOW, R.string.clock_timers, R.string.clock_timers_confirm,
            AlarmClock.ACTION_SHOW_TIMERS),
        tool("set_volume", context.getString(R.string.clock_volume),
            "stream" to Type.STRING, "percent" to Type.INTEGER) { args ->
            val (stream, label) = when (args.string("stream", 12)) {
                "media" -> AudioManager.STREAM_MUSIC to R.string.clock_media
                "ring" -> AudioManager.STREAM_RING to R.string.clock_ring
                "alarm" -> AudioManager.STREAM_ALARM to R.string.clock_alarm_volume
                "notification" -> AudioManager.STREAM_NOTIFICATION to R.string.clock_notification
                "call" -> AudioManager.STREAM_VOICE_CALL to R.string.clock_call
                else -> throw IllegalArgumentException()
            }
            val percent = args.number("percent", 0..100)
            val prompt = context.getString(R.string.clock_volume_confirm, context.getString(label), percent)
            permit(Op.VOLUME, prompt) {
                val audio = checkNotNull(context.getSystemService(AudioManager::class.java))
                if (audio.isVolumeFixed) return@permit context.getString(R.string.clock_fixed)
                val min = audio.getStreamMinVolume(stream)
                val max = audio.getStreamMaxVolume(stream)
                val target = min + ((max - min) * percent / 100.0).roundToInt()
                audio.setStreamVolume(stream, target, AudioManager.FLAG_SHOW_UI)
                val actual = audio.getStreamVolume(stream)
                context.getString(if (actual == target) R.string.clock_level else R.string.clock_limited,
                    actual, max)
            }
        },
        tool("set_flashlight", context.getString(R.string.clock_torch), "enabled" to Type.BOOLEAN) { args ->
            val enabled = requireNotNull(args["enabled"] as? Boolean)
            val prompt = context.getString(if (enabled) R.string.clock_torch_on else R.string.clock_torch_off)
            permit(Op.TORCH, prompt) { setTorch(enabled) }
        },
        fixed("open_wifi_settings", Op.SETTINGS, R.string.clock_wifi, R.string.clock_wifi_confirm,
            Settings.ACTION_WIFI_SETTINGS),
        fixed("open_bluetooth_settings", Op.SETTINGS, R.string.clock_bluetooth, R.string.clock_bluetooth_confirm,
            Settings.ACTION_BLUETOOTH_SETTINGS),
        fixed("open_display_settings", Op.SETTINGS, R.string.clock_display, R.string.clock_display_confirm,
            Settings.ACTION_DISPLAY_SETTINGS),
        tool("create_keep_note", context.getString(R.string.clock_keep), "text" to Type.STRING) { args ->
            val text = args.string("text", 500)
            permit(Op.KEEP_CREATE, context.getString(R.string.clock_keep_confirm, text)) {
                launch(Intent("com.google.android.gms.actions.CREATE_NOTE")
                    .setPackage("com.google.android.keep")
                    .setType("text/plain")
                    .putExtra(Intent.EXTRA_TEXT, text))
            }
        },
    )
}

private suspend fun DeviceTools.requestAlarm(args: Map<String, Any?>, weekday: Int? = null): String {
    val time = LocalTime.of(args.number("hour", 0..23), args.number("minute", 0..59))
    val prompt = if (weekday == null) {
        context.getString(R.string.clock_alarm_confirm, time)
    } else {
        val locale = context.resources.configuration.locales[0] ?: java.util.Locale.getDefault()
        val day = DayOfWeek.of(weekday).getDisplayName(TextStyle.FULL, locale)
        context.getString(R.string.clock_weekly_confirm, day, time)
    }
    return permit(Op.ALARM_CREATE, prompt) {
        val intent = Intent(AlarmClock.ACTION_SET_ALARM)
            .putExtra(AlarmClock.EXTRA_HOUR, time.hour)
            .putExtra(AlarmClock.EXTRA_MINUTES, time.minute)
            .putExtra(AlarmClock.EXTRA_SKIP_UI, false)
        if (weekday != null) {
            // AlarmClock uses Calendar numbering (Sunday = 1), not ISO (Monday = 1).
            intent.putIntegerArrayListExtra(AlarmClock.EXTRA_DAYS, arrayListOf(weekday % 7 + 1))
        }
        launch(intent)
    }
}

private fun DeviceTools.setTorch(enabled: Boolean): String {
    val cameras = context.getSystemService(CameraManager::class.java)
        ?: return context.getString(R.string.clock_no_torch)
    return try {
        val camera = cameras.cameraIdList.firstOrNull { id ->
            val info = cameras.getCameraCharacteristics(id)
            info[CameraCharacteristics.LENS_FACING] == CameraCharacteristics.LENS_FACING_BACK &&
                info[CameraCharacteristics.FLASH_INFO_AVAILABLE] == true
        } ?: return context.getString(R.string.clock_no_torch)
        cameras.setTorchMode(camera, enabled)
        context.getString(if (enabled) R.string.clock_torch_requested_on else R.string.clock_torch_requested_off)
    } catch (_: CameraAccessException) {
        context.getString(R.string.clock_torch_unavailable)
    } catch (_: IllegalArgumentException) {
        // Camera may have disconnected since enumeration.
        context.getString(R.string.clock_torch_unavailable)
    }
}
