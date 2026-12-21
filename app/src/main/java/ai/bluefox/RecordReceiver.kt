package ai.bluefox

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import java.util.concurrent.Executors

private const val CHANNEL = "record_reminders"
private const val FIRE = "ai.bluefox.RECORD_DUE"

internal class RecordAlarms(private val context: Context) {
    private val alarms = checkNotNull(context.getSystemService(AlarmManager::class.java))
    private val notifications = checkNotNull(context.getSystemService(NotificationManager::class.java))

    fun enabled(): Boolean {
        notifications.createNotificationChannel(NotificationChannel(
            CHANNEL, context.getString(R.string.record_reminders), NotificationManager.IMPORTANCE_HIGH,
        ).apply { lockscreenVisibility = Notification.VISIBILITY_SECRET })
        val channel = notifications.getNotificationChannel(CHANNEL) ?: return false
        return notifications.areNotificationsEnabled() && channel.importance != NotificationManager.IMPORTANCE_NONE
    }

    private fun pending(id: Int): PendingIntent = PendingIntent.getBroadcast(
        context, id, Intent(context, RecordReceiver::class.java).setAction(FIRE).putExtra("id", id),
        PendingIntent.FLAG_IMMUTABLE,
    )

    fun schedule(id: Int, due: Long) {
        alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, due, pending(id))
    }

    fun clear(id: Int) {
        alarms.cancel(pending(id))
        notifications.cancel(CHANNEL, id)
    }

    fun post(record: Record): Boolean {
        if (!enabled()) return false
        if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED) return false
        val notification = Notification.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_popup_reminder)
            .setContentTitle(context.getString(R.string.record_reminder))
            .setContentText(record.text)
            .setStyle(Notification.BigTextStyle().bigText(record.text))
            .setVisibility(Notification.VISIBILITY_SECRET)
            .setCategory(Notification.CATEGORY_REMINDER)
            .build()
        notifications.notify(CHANNEL, record.id, notification)
        return true
    }
}

class RecordReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext
        val result = goAsync()
        worker.execute {
            try {
                val alarms = RecordAlarms(app)
                app.withRecords(RecordKind.REMINDER) {
                    when (intent.action) {
                        Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED -> restore(alarms::schedule)
                        FIRE -> {
                            val record = active(intent.getIntExtra("id", -1)) ?: return@withRecords
                            val now = System.currentTimeMillis()
                            // Ignore an already queued broadcast for an edited or advanced alarm.
                            if (record.due > now) return@withRecords
                            val next = checkNotNull(record.schedule).nextAfter(now)
                            if (next != null) alarms.schedule(record.id, next)
                            val posted = try { alarms.post(record) } catch (_: SecurityException) { false }
                            val state = if (next != null) "active" else if (posted) "posted" else "missed"
                            setState(record.id, state, next)
                            Unit
                        }
                        else -> Unit
                    }
                }
            } catch (_: Exception) {
                Log.w("RecordReceiver", "Could not process reminder broadcast")
            } finally {
                result.finish()
            }
        }
    }

    private companion object {
        val worker = Executors.newSingleThreadExecutor()
    }
}
