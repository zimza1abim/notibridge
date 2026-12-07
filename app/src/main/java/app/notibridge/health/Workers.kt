package app.notibridge.health

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.util.Log
import androidx.core.app.NotificationManagerCompat
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import app.notibridge.MainActivity
import app.notibridge.NotiBridgeApp
import app.notibridge.R
import app.notibridge.capture.NotifListener

class Alerts(private val context: Context) {
    fun ensureChannel() {
        val manager = context.getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(CHANNEL, context.getString(R.string.notify_channel), NotificationManager.IMPORTANCE_DEFAULT)
        manager.createNotificationChannel(channel)
    }

    fun auth() = show(1, context.getString(R.string.notify_auth_title), context.getString(R.string.notify_auth_body))

    fun dead(count: Int) = show(2, context.getString(R.string.notify_dead_title), context.getString(R.string.notify_dead_body, count))

    fun listener() = show(3, context.getString(R.string.notify_listener_title), context.getString(R.string.notify_listener_body))

    private fun show(id: Int, title: String, text: String) {
        if (androidx.core.content.ContextCompat.checkSelfPermission(
                context,
                android.Manifest.permission.POST_NOTIFICATIONS,
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        val intent = PendingIntent.getActivity(
            context,
            id,
            Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(intent)
            .setAutoCancel(true)
            .build()
        NotificationManagerCompat.from(context).notify(id, notification)
    }

    companion object {
        const val CHANNEL = "status"
    }
}

class WatchdogWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as? NotiBridgeApp ?: return Result.success()
        val now = System.currentTimeMillis()
        val settings = app.container.settings
        if (NotifListener.bound.get()) {
            settings.setListener(true, now)
            return Result.success()
        }
        val since = settings.current().disconnectedSince
        if (since == 0L) settings.setDisconnectedSince(now)
        val component = ComponentName(app, NotifListener::class.java)
        try {
            app.packageManager.setComponentEnabledSetting(
                component,
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                PackageManager.DONT_KILL_APP,
            )
            app.packageManager.setComponentEnabledSetting(
                component,
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                PackageManager.DONT_KILL_APP,
            )
            android.service.notification.NotificationListenerService.requestRebind(component)
        } catch (error: Exception) {
            Log.w("NotiBridge", "rebind ${error.javaClass.simpleName}")
        }
        val started = settings.current().disconnectedSince
        if (started > 0 && now - started > 10 * 60 * 1_000L) app.container.alerts.listener()
        return Result.success()
    }
}

class MaintenanceWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as? NotiBridgeApp ?: return Result.success()
        val settings = app.container.settings.current()
        val now = System.currentTimeMillis()
        val day = 24L * 60L * 60L * 1_000L
        app.container.db.dao().forgetBodies(now - settings.bodyRetentionDays * day)
        app.container.db.dao().forgetAttempts(now - settings.attemptRetentionDays * day)
        app.container.db.dao().forgetFiltered(now - settings.filteredRetentionDays * day)
        return Result.success()
    }
}
