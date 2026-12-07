package app.notibridge.capture

import android.app.Notification
import android.app.Person
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import app.notibridge.NotiBridgeApp
import app.notibridge.core.RawMessage
import app.notibridge.core.RawNotification
import kotlinx.coroutines.runBlocking
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class NotifListener : NotificationListenerService() {
    private val executor = Executors.newSingleThreadExecutor()
    private val pending = AtomicInteger()
    private val activeKeys = ConcurrentHashMap.newKeySet<String>()

    override fun onListenerConnected() {
        bound.set(true)
        val app = application as? NotiBridgeApp ?: return
        val now = System.currentTimeMillis()
        app.container.pipeline.observeFloorMs = now
        val active = try {
            activeNotifications?.toList().orEmpty()
        } catch (_: Exception) {
            emptyList()
        }
        runOffMain {
            app.container.settings.setListener(true, now)
            for (posted in active) {
                activeKeys.add(posted.key)
                val raw = posted.toRaw(packageManager, isUpdate = false)
                app.container.pipeline.seedActive(raw)
            }
        }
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
        val isUpdate = !activeKeys.add(sbn.key)
        enqueue(sbn, isUpdate)
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        activeKeys.remove(sbn.key)
        val app = application as? NotiBridgeApp ?: return
        runOffMain {
            app.container.pipeline.onRemoved(sbn.packageName, sbn.key)
        }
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

    private fun enqueue(sbn: StatusBarNotification, isUpdate: Boolean) {
        pending.incrementAndGet()
        try {
            executor.execute {
                try {
                    val app = application as? NotiBridgeApp ?: return@execute
                    val raw = sbn.toRaw(packageManager, isUpdate = isUpdate)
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

internal fun isSelfSender(self: Person?, sender: Person?, senderText: String?): Boolean {
    if (sender == null && senderText.isNullOrBlank()) return true
    if (self == null || sender == null) return false
    val selfKey = self.key
    val senderKey = sender.key
    if (!selfKey.isNullOrBlank() && selfKey == senderKey) return true
    val selfUri = self.uri
    val senderUri = sender.uri
    if (!selfUri.isNullOrBlank() && selfUri == senderUri) return true
    val selfName = self.name?.toString()?.trim()
    val senderName = sender.name?.toString()?.trim()
    return !selfName.isNullOrBlank() && selfName == senderName
}

internal fun StatusBarNotification.toRaw(
    packageManager: android.content.pm.PackageManager,
    isUpdate: Boolean = false,
): RawNotification {
    val notification = this.notification
    val extras = notification.extras
    val selfPerson = extras.getParcelable(Notification.EXTRA_MESSAGING_PERSON, Person::class.java)
    val bundles = extras.getParcelableArray(Notification.EXTRA_MESSAGES, android.os.Bundle::class.java)
    val messages = bundles?.map { bundle ->
        val senderPerson = bundle.getParcelable("sender_person", Person::class.java)
        val rawSenderText = bundle.getCharSequence("sender")?.toString()
        val sender = senderPerson?.name?.toString() ?: rawSenderText.orEmpty()
        RawMessage(
            sender = sender,
            text = bundle.getCharSequence("text")?.toString().orEmpty(),
            timeMs = bundle.getLong("time"),
            isFromSelf = isSelfSender(selfPerson, senderPerson, rawSenderText),
        )
    }
    val template = extras.getString(Notification.EXTRA_TEMPLATE)
    val label = try {
        val info = packageManager.getApplicationInfo(packageName, 0)
        packageManager.getApplicationLabel(info).toString()
    } catch (_: Exception) {
        packageName
    }
    val flags = notification.flags
    val hasProgress = extras.getInt(Notification.EXTRA_PROGRESS_MAX, 0) > 0 ||
        extras.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE, false)
    val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()
    val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()
    val hiddenFlag = extras.getBoolean("android.isSensitiveContent", false) ||
        (notification.visibility == Notification.VISIBILITY_SECRET && text.isNullOrBlank() && bigText.isNullOrBlank())
    return RawNotification(
        packageName = packageName,
        appLabel = label,
        sbnKey = key,
        postTimeMs = postTime,
        isGroupSummary = (flags and Notification.FLAG_GROUP_SUMMARY) != 0,
        category = notification.category,
        channelId = notification.channelId,
        title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString(),
        text = text,
        bigText = bigText,
        textLines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)?.map { it.toString() },
        ticker = notification.tickerText?.toString(),
        messages = messages,
        messagingStyle = template == Notification.MessagingStyle::class.java.name || messages != null,
        isOngoing = (flags and Notification.FLAG_ONGOING_EVENT) != 0,
        isForegroundService = (flags and Notification.FLAG_FOREGROUND_SERVICE) != 0,
        hasProgress = hasProgress,
        onlyAlertOnce = (flags and Notification.FLAG_ONLY_ALERT_ONCE) != 0,
        isUpdate = isUpdate,
        contentHiddenByOs = hiddenFlag,
    )
}
