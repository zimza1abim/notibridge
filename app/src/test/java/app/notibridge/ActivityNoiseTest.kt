package app.notibridge

import android.database.Cursor
import androidx.test.core.app.ApplicationProvider
import app.notibridge.core.RawNotification
import app.notibridge.storage.EventEntity
import app.notibridge.ui.latestRows
import app.notibridge.ui.shownText
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = TestApp::class, sdk = [34])
class ActivityNoiseTest {
    @Test
    fun listAppearsEvenWhenChangesArriveFasterThanItIsBuilt() = runBlocking {
        val noisy = flow {
            var i = 0
            while (true) {
                emit(i++)
                delay(5)
            }
        }
        val rows = withTimeout(5_000) {
            latestRows(flowOf("event"), noisy) { event, _ ->
                delay(100)
                listOf(event)
            }.first()
        }
        assertEquals(listOf("event"), rows)
    }

    @Test
    fun statusAndUnselectedAppNotificationsLeaveNoRows() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<TestApp>()
        app.container.settings.setCaptureEnabled(true)
        repeat(3) { app.container.pipeline.onPosted(raw("com.vpn", "vpn", foreground = true)) }
        app.container.pipeline.onPosted(raw("com.not.selected", "other", foreground = false))
        val count = app.container.db.query("SELECT COUNT(*) FROM filtered_log", null).use { c: Cursor ->
            c.moveToFirst()
            c.getInt(0)
        }
        assertEquals(0, count)
    }

    @Test
    fun titleIsShownTheWayItWasSent() {
        val event = EventEntity(
            id = "e", kind = "sms", packageName = "p", appLabel = "Bank", sbnKey = "k", conversationKey = "k",
            category = "", channelId = "", sender = "Bank", title = "인증번호 482913", bodyCipher = null, bodyLen = 0,
            postedAt = 1L, capturedAt = 1L, dedupeKey = "d", otpDetected = true, masked = true, hiddenByOs = false,
            truncated = false, filterReason = null,
        )
        assertFalse(shownText(event.title, event, "", hideCodes = true).contains("482913"))
        assertEquals(event.title, shownText(event.title, event, "", hideCodes = false))
    }

    private fun raw(pkg: String, key: String, foreground: Boolean) = RawNotification(
        packageName = pkg, appLabel = pkg, sbnKey = key, postTimeMs = System.currentTimeMillis(),
        isGroupSummary = false, category = null, channelId = "c", title = "t", text = "b", bigText = null,
        textLines = null, ticker = null, messages = null, messagingStyle = false, isOngoing = false,
        isForegroundService = foreground, hasProgress = false, onlyAlertOnce = false, isUpdate = false,
        contentHiddenByOs = false,
    )
}
