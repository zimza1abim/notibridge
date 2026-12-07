package app.notibridge

import android.app.Notification
import android.os.Bundle
import android.os.UserHandle
import android.service.notification.StatusBarNotification
import androidx.test.core.app.ApplicationProvider
import app.notibridge.capture.NotifListener
import app.notibridge.capture.toRaw
import app.notibridge.core.EventKind
import app.notibridge.pipeline.RecentRing
import app.notibridge.storage.SoftwareSecretBox
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ResourceOptimizationTest {
    @Test
    fun okHttpClientHasBoundedDispatcherAndNoAutoRetry() {
        val app = ApplicationProvider.getApplicationContext<NotiBridgeApp>()
        val container = NotiBridgeApp.createContainer(app, SoftwareSecretBox())
        try {
            val client = container.http.get()
            assertEquals(NotiBridgeApp.HTTP_MAX_REQUESTS, client.dispatcher.maxRequests)
            assertEquals(NotiBridgeApp.HTTP_MAX_REQUESTS_PER_HOST, client.dispatcher.maxRequestsPerHost)
            assertEquals(false, client.retryOnConnectionFailure)
            assertEquals(false, client.followRedirects)
            assertEquals(false, client.followSslRedirects)
        } finally {
            container.db.close()
        }
    }

    @Test
    fun recentRingBoundsMemoryPerSampleAndEntryCount() {
        val ring = RecentRing()
        val huge = "x".repeat(50_000)
        repeat(250) { i ->
            ring.add(
                RecentRing.Sample(
                    packageName = "com.example.chat",
                    title = "t".repeat(1_000),
                    sender = "s".repeat(1_000),
                    body = "$i-$huge",
                    category = "msg",
                    channelId = "c",
                    isConversation = true,
                    kind = EventKind.APP,
                ),
            )
        }
        val snap = ring.snapshot()
        assertEquals(RecentRing.MAX_SAMPLES, snap.size)
        assertTrue(snap.all { it.body.length <= RecentRing.MAX_BODY_CHARS })
        assertTrue(snap.all { it.title.length <= RecentRing.MAX_META_CHARS })
        assertTrue(snap.all { it.sender.length <= RecentRing.MAX_META_CHARS })
    }

    @Test
    @Suppress("DEPRECATION")
    fun toRawClipsOversizedNotificationTextAndCapsMessages() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val hugeText = "a".repeat(20_000)
        val messageBundles = Array(80) { i ->
            Bundle().apply {
                putCharSequence("sender", "Alice")
                putCharSequence("text", "msg-$i-" + "b".repeat(10_000))
                putLong("time", 1_000L + i)
            }
        }
        val notification = Notification.Builder(context, "ch")
            .setContentTitle("T".repeat(2_000))
            .setContentText("short")
            .build()
        notification.extras.putCharSequence(Notification.EXTRA_TEXT, hugeText)
        notification.extras.putCharSequence(Notification.EXTRA_BIG_TEXT, hugeText)
        notification.extras.putParcelableArray(Notification.EXTRA_MESSAGES, messageBundles)
        notification.extras.putCharSequenceArray(
            Notification.EXTRA_TEXT_LINES,
            Array(60) { i -> "line-$i-" + "c".repeat(2_000) },
        )

        val sbn = StatusBarNotification(
            "com.example.chat",
            "com.example.chat",
            1,
            null,
            0,
            0,
            0,
            notification,
            UserHandle.getUserHandleForUid(0),
            10_000L,
        )
        val raw = sbn.toRaw(context.packageManager)

        assertEquals(NotifListener.MAX_RAW_CHARS, raw.text?.length)
        assertEquals(NotifListener.MAX_RAW_CHARS, raw.bigText?.length)
        assertEquals(512, raw.title?.length)
        assertEquals(NotifListener.MAX_RAW_MESSAGES, raw.messages?.size)
        assertEquals(NotifListener.MAX_RAW_TEXT_LINES, raw.textLines?.size)
        assertTrue(raw.messages!!.all { it.text.length <= NotifListener.MAX_RAW_CHARS })
        // Keeps the most recent messages when capped.
        assertTrue(raw.messages!!.last().text.startsWith("msg-79-"))
    }
}
