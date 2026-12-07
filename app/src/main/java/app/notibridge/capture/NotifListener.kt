package app.notibridge.capture

import android.app.Notification
import android.app.Person
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import app.notibridge.NotiBridgeApp
import app.notibridge.core.RawMessage
import app.notibridge.core.RawNotification
import app.notibridge.core.SafeRegex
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
        internal const val MAX_RAW_CHARS = 4_100
        internal const val MAX_RAW_MESSAGES = 50
        internal const val MAX_RAW_TEXT_LINES = 32
        private const val MAX_LABEL_CACHE = 256
        val bound = AtomicBoolean(false)
        private val labelCache = ConcurrentHashMap<String, String>()

        internal fun resolveAppLabel(
            packageManager: android.content.pm.PackageManager,
            packageName: String,
        ): String {
            labelCache[packageName]?.let { return it }
            val label = try {
                val info = packageManager.getApplicationInfo(packageName, 0)
                packageManager.getApplicationLabel(info).toString()
            } catch (_: Exception) {
                packageName
            }
            if (labelCache.size >= MAX_LABEL_CACHE) {
                labelCache.clear()
            }
            labelCache[packageName] = label
            return label
        }
    }
}

private fun clipRaw(value: CharSequence?, maxChars: Int = NotifListener.MAX_RAW_CHARS): String? {
    if (value == null) return null
    val str = if (value.length > maxChars) value.subSequence(0, maxChars).toString() else value.toString()
    return SafeRegex.clipSafely(str, maxChars)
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
    val boundedBundles = bundles?.let { arr ->
        if (arr.size > NotifListener.MAX_RAW_MESSAGES) arr.copyOfRange(arr.size - NotifListener.MAX_RAW_MESSAGES, arr.size) else arr
    }
    val messages = boundedBundles?.map { bundle ->
        val senderPerson = bundle.getParcelable("sender_person", Person::class.java)
        val rawSenderText = clipRaw(bundle.getCharSequence("sender"), 256)
        val sender = clipRaw(senderPerson?.name, 256) ?: rawSenderText.orEmpty()
        RawMessage(
            sender = sender,
            text = clipRaw(bundle.getCharSequence("text")).orEmpty(),
            timeMs = bundle.getLong("time"),
            isFromSelf = isSelfSender(selfPerson, senderPerson, rawSenderText),
        )
    }
    val template = extras.getString(Notification.EXTRA_TEMPLATE)
    val label = NotifListener.resolveAppLabel(packageManager, packageName)
    val flags = notification.flags
    val hasProgress = extras.getInt(Notification.EXTRA_PROGRESS_MAX, 0) > 0 ||
        extras.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE, false)
    val text = clipRaw(extras.getCharSequence(Notification.EXTRA_TEXT))
    val bigText = clipRaw(extras.getCharSequence(Notification.EXTRA_BIG_TEXT))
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
        title = clipRaw(extras.getCharSequence(Notification.EXTRA_TITLE), 512),
        text = text,
        bigText = bigText,
        textLines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
            ?.take(NotifListener.MAX_RAW_TEXT_LINES)
            ?.mapNotNull { clipRaw(it, 512) },
        ticker = clipRaw(notification.tickerText, 512),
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
