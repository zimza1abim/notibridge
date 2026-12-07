package app.notibridge

import androidx.test.core.app.ApplicationProvider
import app.notibridge.core.CoreJson
import app.notibridge.core.MatchExpr
import app.notibridge.storage.DeliveryEntity
import app.notibridge.storage.DestinationEntity
import app.notibridge.storage.EventEntity
import app.notibridge.storage.HeaderEntity
import app.notibridge.storage.RuleEntity
import app.notibridge.ui.DestinationValidationError
import app.notibridge.ui.HeaderDraft
import app.notibridge.ui.testDestination
import app.notibridge.ui.validateDestinationInput
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = TestApp::class, sdk = [34])
class InvalidWebhookConfigTest {
    private lateinit var app: TestApp

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
    }

    @Test
    fun validateDestinationInputRejectsBadUrlAndHeadersAtSaveTime() {
        assertEquals(
            DestinationValidationError.INVALID_URL,
            validateDestinationInput("https://", "bearer", "X-Api-Key", "abc", emptyList()),
        )
        assertEquals(
            DestinationValidationError.INVALID_HEADER,
            validateDestinationInput("https://example.com/hook", "bearer", "X-Api-Key", "한글키", emptyList()),
        )
        assertEquals(
            DestinationValidationError.INVALID_HEADER,
            validateDestinationInput("https://example.com/hook", "header", "Bad Name", "abc", emptyList()),
        )
        assertEquals(
            DestinationValidationError.INVALID_HEADER,
            validateDestinationInput(
                "https://example.com/hook",
                "manual",
                "X-Api-Key",
                "",
                listOf(HeaderDraft("h1", "X-Custom", "한글값", secret = true, keepCipher = null)),
            ),
        )
        assertNull(
            validateDestinationInput(
                "https://example.com/hook",
                "bearer",
                "X-Api-Key",
                "valid-token",
                listOf(HeaderDraft("h1", "X-Custom", "ascii", secret = false, keepCipher = null)),
            ),
        )
    }

    @Test
    fun delivererMarksInvalidHeaderAsDeadConfigAndTestDestinationDoesNotCrash() = runBlocking {
        val dao = app.container.db.dao()
        val now = System.currentTimeMillis()
        dao.upsertDestination(
            DestinationEntity(
                id = "dest-bad",
                name = "Bad Header Hook",
                url = "https://example.com/hook",
                method = "POST",
                enabled = true,
                preset = "manual",
                timeoutMs = 5_000,
                hmacEnabled = false,
                hmacSecretCipher = null,
                pausedReason = null,
                cooldownSec = 0,
                hourlyCap = 60,
                template = null,
            ),
        )
        dao.upsertHeader(
            HeaderEntity(
                id = "hdr-bad",
                destinationId = "dest-bad",
                name = "X-Korean",
                valueCipher = app.container.secrets.encryptText("한글값"),
                isSecret = true,
            ),
        )
        dao.upsertRule(
            RuleEntity(
                id = "rule-1",
                name = "Rule",
                enabled = true,
                priority = 0,
                scopeKind = "app",
                scopePackages = """["com.example.chat"]""",
                matchJson = CoreJson.encodeToString(MatchExpr.serializer(), MatchExpr()),
                otpPolicy = "mask",
                maskJson = "[]",
                includeBody = true,
                cooldownSec = 0,
                batchWindowSec = 0,
                destinationId = "dest-bad",
                stopOnMatch = true,
            ),
        )
        val event = EventEntity(
            id = "ev-bad-header",
            kind = "app_notification",
            packageName = "com.example.chat",
            appLabel = "Chat",
            sbnKey = "k1",
            conversationKey = "k1",
            category = "",
            channelId = "",
            sender = "Alice",
            title = "Alice",
            bodyCipher = app.container.secrets.encryptText("hello"),
            bodyLen = 5,
            postedAt = now,
            capturedAt = now,
            dedupeKey = "dedupe-bad-header",
            otpDetected = false,
            masked = false,
            hiddenByOs = false,
            truncated = false,
            filterReason = null,
        )
        val delivery = DeliveryEntity(
            id = "del-bad-header",
            eventId = event.id,
            ruleId = "rule-1",
            destinationId = "dest-bad",
            status = "PENDING",
            attemptCount = 0,
            nextAttemptAt = now,
            lastHttpCode = null,
            lastErrorClass = null,
            createdAt = now,
            updatedAt = now,
            ignoreAge = false,
        )
        assertTrue(dao.insertFresh(event, listOf(delivery)))

        app.container.deliverer.run()

        val updated = dao.deliveriesFor(event.id).single()
        assertEquals("DEAD", updated.status)
        assertEquals("config", updated.lastErrorClass)
        assertEquals(400, updated.lastHttpCode)

        val testResult = testDestination(app, "dest-bad", "Test", "Body")
        assertTrue("Expected config error description, got: $testResult", testResult.startsWith("Address is invalid"))
    }
}
