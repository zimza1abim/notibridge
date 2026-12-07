package app.notibridge

import androidx.test.core.app.ApplicationProvider
import app.notibridge.storage.DeliveryEntity
import app.notibridge.storage.EventEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = TestApp::class, sdk = [34])
class ActivityQueryTest {
    private lateinit var app: TestApp

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
    }

    @Test
    fun observeEventsWithStatusResolvesAllDeliveryStatesInSingleJoin() = runBlocking {
        val dao = app.container.db.dao()
        dao.insertFresh(event("e-sent", 1_000L), listOf(delivery("d-sent", "e-sent", "SENT", null)))
        dao.insertFresh(event("e-dead", 2_000L), listOf(delivery("d-dead", "e-dead", "DEAD", "http")))
        dao.insertFresh(event("e-pend", 3_000L), listOf(delivery("d-pend", "e-pend", "RETRY_WAIT", "network")))
        dao.insertFresh(event("e-sum", 4_000L), listOf(delivery("d-sum", "e-sum", "SENT", "summary")))
        dao.insertFresh(event("e-filt", 5_000L, filterReason = "no_match"), emptyList())

        val rows = dao.observeEventsWithStatus().first().associateBy { it.event.id }
        assertEquals("sent", rows["e-sent"]!!.resolvedKind())
        assertEquals("failed", rows["e-dead"]!!.resolvedKind())
        assertEquals("pending", rows["e-pend"]!!.resolvedKind())
        assertEquals("summary", rows["e-sum"]!!.resolvedKind())
        assertEquals("no_match", rows["e-filt"]!!.resolvedKind())
    }

    @Test
    fun directEventLookupReadsOlderThanTwoHundredLimit() = runBlocking {
        val dao = app.container.db.dao()
        for (i in 0 until 205) {
            dao.insertFresh(event("ev-$i", 1_000L + i), emptyList())
        }
        val listed = dao.observeEventsWithStatus().first()
        assertEquals(200, listed.size)
        val oldest = dao.event("ev-0")
        assertNotNull(oldest)
        assertEquals("ev-0", oldest!!.id)
    }

    private fun event(id: String, postedAt: Long, filterReason: String? = null) = EventEntity(
        id = id,
        kind = "app_notification",
        packageName = "com.example.app",
        appLabel = "App",
        sbnKey = "k-$id",
        conversationKey = "k-$id",
        category = "",
        channelId = "",
        sender = "Sender",
        title = "Title",
        bodyCipher = null,
        bodyLen = 0,
        postedAt = postedAt,
        capturedAt = postedAt,
        dedupeKey = "dedupe-$id",
        otpDetected = false,
        masked = false,
        hiddenByOs = false,
        truncated = false,
        filterReason = filterReason,
    )

    private fun delivery(id: String, eventId: String, status: String, errorClass: String?) = DeliveryEntity(
        id = id,
        eventId = eventId,
        ruleId = "r1",
        destinationId = "dest1",
        status = status,
        attemptCount = 1,
        nextAttemptAt = 1_000L,
        lastHttpCode = if (status == "SENT") 200 else 500,
        lastErrorClass = errorClass,
        createdAt = 1_000L,
        updatedAt = 1_000L,
        ignoreAge = false,
    )
}
