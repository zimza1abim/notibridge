package app.notibridge.capture

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import app.notibridge.NotiBridgeApp
import app.notibridge.core.RawMessage
import app.notibridge.core.RawNotification
import kotlinx.coroutines.runBlocking
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class NotifListener : NotificationListenerService() {
    private val executor = Executors.newSingleThreadExecutor()
    private val pending = AtomicInteger()

    override fun onListenerConnected() {
        bound.set(true)
        val app = application as? NotiBridgeApp ?: return
        val now = System.currentTimeMillis()
        runOffMain {
            app.container.settings.setListener(true, now)
        }
        val active = try {
            activeNotifications?.toList().orEmpty()
        } catch (_: Exception) {
            emptyList()
        }
        active.forEach { posted -> enqueue(posted) }
    }

    override fun onListenerDisconnected() {
        bound.set(false)
        val app = application as? NotiBridgeApp ?: return
        val now = System.currentTimeMillis()
        runOffMain {
            app.container.settings.setListener(false, now)
            if (app.container.settings.current().disconnectedSince == 0L) {
                app.container.settings.setDisconnectedSince(now)
            }
        }
        requestRebind(android.content.ComponentName(this, NotifListener::class.java))
    }

    override fun onDestroy() {
        super.onDestroy()
        executor.shutdown()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        enqueue(sbn)
    }

    private fun runOffMain(block: suspend () -> Unit) {
        pending.incrementAndGet()
        try {
            executor.execute {
                try {
                    runBlocking { block() }
                } catch (error: Exception) {
                    Log.w(TAG, "listener ${error.javaClass.simpleName}")
                } finally {
                    pending.decrementAndGet()
                }
            }
        } catch (_: Exception) {
            pending.decrementAndGet()
        }
    }

    private fun enqueue(sbn: StatusBarNotification) {
        pending.incrementAndGet()
        try {
            executor.execute {
                try {
                    val app = application as? NotiBridgeApp ?: return@execute
                    val raw = sbn.toRaw(packageManager)
                    runBlocking { app.container.pipeline.onPosted(raw) }
                } catch (error: Exception) {
                    Log.w(TAG, "capture ${error.javaClass.simpleName}")
                } finally {
                    pending.decrementAndGet()
                }
            }
        } catch (_: Exception) {
            pending.decrementAndGet()
        }
    }

    fun awaitIdle(timeoutMs: Long = 5_000) {
        val start = System.currentTimeMillis()
        while (pending.get() > 0 && System.currentTimeMillis() - start < timeoutMs) {
            Thread.sleep(10)
        }
    }

    companion object {
        private const val TAG = "NotiBridge"
        val bound = AtomicBoolean(false)
    }
}

internal fun StatusBarNotification.toRaw(packageManager: android.content.pm.PackageManager): RawNotification {
    val notification = this.notification
    val extras = notification.extras
    val bundles = extras.getParcelableArray(Notification.EXTRA_MESSAGES, android.os.Bundle::class.java)
    val messages = bundles?.map { bundle ->
        RawMessage(
            sender = bundle.getCharSequence("sender")?.toString().orEmpty(),
            text = bundle.getCharSequence("text")?.toString().orEmpty(),
            timeMs = bundle.getLong("time"),
        )
    }
    val template = extras.getString(Notification.EXTRA_TEMPLATE)
    val label = try {
        val info = packageManager.getApplicationInfo(packageName, 0)
        packageManager.getApplicationLabel(info).toString()
    } catch (_: Exception) {
        packageName
    }
    return RawNotification(
        packageName = packageName,
        appLabel = label,
        sbnKey = key,
        postTimeMs = postTime,
        isGroupSummary = (notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0,
        category = notification.category,
        channelId = notification.channelId,
        title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString(),
        text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString(),
        bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString(),
        textLines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)?.map { it.toString() },
        ticker = notification.tickerText?.toString(),
        messages = messages,
        messagingStyle = template == Notification.MessagingStyle::class.java.name || messages != null,
    )
}
