package app.notibridge

import android.app.Notification
import android.service.notification.StatusBarNotification
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.TestListenableWorkerBuilder
import app.notibridge.capture.NotifListener
import app.notibridge.core.CoreJson
import app.notibridge.core.MatchExpr
import app.notibridge.delivery.DeliveryWorker
import app.notibridge.storage.AppSelectionEntity
import app.notibridge.storage.DestinationEntity
import app.notibridge.storage.RuleEntity
import app.notibridge.ui.InstalledApp
import app.notibridge.ui.findIncompatibleRegexRules
import app.notibridge.ui.hasMissingWebhook
import app.notibridge.ui.saveDestination
import app.notibridge.ui.toggleApp
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = TestApp::class, sdk = [34])
class OnboardingDeliveryTest {
    private lateinit var server: MockWebServer
    private lateinit var app: TestApp

    @Before
    fun setUp() {
        val held = HeldCertificate.Builder()
            .commonName("localhost")
            .addSubjectAlternativeName("localhost")
            .build()
        val serverCerts = HandshakeCertificates.Builder().heldCertificate(held).build()
        val clientCerts = HandshakeCertificates.Builder().addTrustedCertificate(held.certificate).build()
        server = MockWebServer()
        server.useHttps(serverCerts.sslSocketFactory(), false)
        server.enqueue(MockResponse().setResponseCode(200).setBody("{}"))
        server.start()
        app = ApplicationProvider.getApplicationContext()
        val client = OkHttpClient.Builder()
            .sslSocketFactory(clientCerts.sslSocketFactory(), clientCerts.trustManager)
            .build()
        app.container.http.set(client)
        app.container.scheduler.testRunner = {
            val worker = TestListenableWorkerBuilder<DeliveryWorker>(app).build()
            worker.startWork().get()
        }
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun onboardingAppBeforeWebhookDeliversNotifications() = runBlocking {
        val dao = app.container.db.dao()
        // Step 2: pick app while no webhook exists yet.
        toggleApp(app, InstalledApp("com.example.msg", "Messages"), enabled = true, role = "MESSAGING")
        val beforeRules = dao.rules()
        assertEquals(1, beforeRules.size)
        assertEquals("", beforeRules.single().destinationId)
        assertTrue(hasMissingWebhook(beforeRules, dao.destinations()))

        // Step 3: save webhook after picking app.
        val destId = saveDestination(
            app = app,
            id = null,
            name = "Primary",
            url = server.url("/onboard").toString(),
            method = "POST",
            enabled = true,
            mode = "manual",
            headerName = "X-Api-Key",
            grokKey = "",
            hmacOn = false,
            hmacSecret = "",
            hmacStored = false,
            cooldown = "0",
            cap = "60",
            timeout = "5000",
            template = "",
            headers = emptyList(),
            paused = null,
        )
        val afterRules = dao.rules()
        assertEquals(destId, afterRules.single().destinationId)
        assertFalse(hasMissingWebhook(afterRules, dao.destinations()))

        // Finish onboarding and receive notification.
        app.container.settings.setCaptureEnabled(true)
        val listener = Robolectric.buildService(NotifListener::class.java).create().get()
        listener.onNotificationPosted(notification("com.example.msg", "k-onboard", "Hello after onboarding", System.currentTimeMillis()))
        listener.awaitIdle()

        assertEquals(1, server.requestCount)
        val request = server.takeRequest()
        assertEquals("/onboard", request.path)
        assertTrue(request.body.readUtf8().contains("Hello after onboarding"))
    }

    @Test
    fun blankRuleDestinationFallsBackToDefaultDestinationInPipeline() = runBlocking {
        val dao = app.container.db.dao()
        dao.upsertDestination(
            DestinationEntity(
                id = "dest-default",
                name = "Default",
                url = server.url("/fallback").toString(),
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
        dao.upsertApp(
            AppSelectionEntity(
                packageName = "com.example.chat",
                label = "Chat",
                enabled = true,
                role = "APP",
                addedAt = 1L,
            ),
        )
        dao.upsertRule(
            RuleEntity(
                id = "rule-blank",
                name = "Blank destination",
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
                destinationId = "",
                stopOnMatch = true,
            ),
        )
        app.container.settings.setCaptureEnabled(true)

        val listener = Robolectric.buildService(NotifListener::class.java).create().get()
        listener.onNotificationPosted(notification("com.example.chat", "k-fallback", "Fallback works", System.currentTimeMillis()))
        listener.awaitIdle()

        assertEquals(1, server.requestCount)
        val request = server.takeRequest()
        assertEquals("/fallback", request.path)
        assertTrue(request.body.readUtf8().contains("Fallback works"))
    }

    @Test
    fun homeMissingWebhookFlagReflectsActiveRulesWithoutDestination() {
        val activeRule = RuleEntity(
            id = "r1",
            name = "All",
            enabled = true,
            priority = 0,
            scopeKind = "app",
            scopePackages = "[]",
            matchJson = """{"any":[]}""",
            otpPolicy = "mask",
            maskJson = "[]",
            includeBody = true,
            cooldownSec = 0,
            batchWindowSec = 0,
            destinationId = "",
            stopOnMatch = true,
        )
        val dest = DestinationEntity(
            id = "d1",
            name = "Hook",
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
        )
        assertFalse(hasMissingWebhook(emptyList(), emptyList()))
        assertFalse(hasMissingWebhook(listOf(activeRule.copy(enabled = false)), emptyList()))
        assertTrue(hasMissingWebhook(listOf(activeRule), emptyList()))
        assertFalse(hasMissingWebhook(listOf(activeRule), listOf(dest)))
        assertTrue(hasMissingWebhook(listOf(activeRule.copy(destinationId = "missing")), listOf(dest)))
    }

    @Test
    fun deletingWebhookAndReaddingResumesActualPostDelivery() = runBlocking {
        val dao = app.container.db.dao()
        toggleApp(app, InstalledApp("com.example.readd", "ReaddApp"), enabled = true, role = "APP")
        val firstDestId = saveDestination(
            app = app,
            id = null,
            name = "Old Hook",
            url = server.url("/old").toString(),
            method = "POST",
            enabled = true,
            mode = "manual",
            headerName = "X-Api-Key",
            grokKey = "",
            hmacOn = false,
            hmacSecret = "",
            hmacStored = false,
            cooldown = "0",
            cap = "60",
            timeout = "5000",
            template = "",
            headers = emptyList(),
            paused = null,
        )
        assertEquals(firstDestId, dao.rules().single().destinationId)

        // Delete the only webhook.
        val affected = dao.deleteDestinationAndDetachRules(firstDestId)
        assertEquals(1, affected)
        assertTrue(dao.rules().single().enabled)
        assertEquals("", dao.rules().single().destinationId)
        assertTrue(hasMissingWebhook(dao.rules(), dao.destinations()))

        // Re-add a new webhook.
        val newDestId = saveDestination(
            app = app,
            id = null,
            name = "New Hook",
            url = server.url("/resumed").toString(),
            method = "POST",
            enabled = true,
            mode = "manual",
            headerName = "X-Api-Key",
            grokKey = "",
            hmacOn = false,
            hmacSecret = "",
            hmacStored = false,
            cooldown = "0",
            cap = "60",
            timeout = "5000",
            template = "",
            headers = emptyList(),
            paused = null,
        )
        val reattached = dao.rules().single()
        assertTrue(reattached.enabled)
        assertEquals(newDestId, reattached.destinationId)
        assertFalse(hasMissingWebhook(dao.rules(), dao.destinations()))

        // Post a notification and confirm it is actually POSTed to the new webhook.
        app.container.settings.setCaptureEnabled(true)
        val listener = Robolectric.buildService(NotifListener::class.java).create().get()
        listener.onNotificationPosted(notification("com.example.readd", "k-resumed", "Resumed after re-add", System.currentTimeMillis()))
        listener.awaitIdle()

        assertEquals(1, server.requestCount)
        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/resumed", request.path)
        assertTrue(request.body.readUtf8().contains("Resumed after re-add"))
    }

    @Test
    fun legacyLookbehindMaskRuleInDbFailsClosedAndIsFlaggedAsIncompatible() = runBlocking {
        val dao = app.container.db.dao()
        dao.upsertApp(AppSelectionEntity("com.example.bank", "Bank", enabled = true, role = "APP", addedAt = 1_000L))
        dao.upsertDestination(
            DestinationEntity(
                id = "dest-bank",
                name = "Bank Hook",
                url = server.url("/bank").toString(),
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
        // Simulate a pre-upgrade rule already stored in Room DB with a lookbehind masking regex.
        dao.upsertRule(
            RuleEntity(
                id = "rule-legacy-lookbehind",
                name = "Legacy Mask",
                enabled = true,
                priority = 10,
                scopeKind = "app",
                scopePackages = """["com.example.bank"]""",
                matchJson = CoreJson.encodeToString(MatchExpr.serializer(), MatchExpr()),
                otpPolicy = "pass",
                maskJson = """[{"regex":"(?<=account:)\\d+","replace":"[MASKED]"}]""",
                includeBody = true,
                cooldownSec = 0,
                batchWindowSec = 0,
                destinationId = "dest-bank",
                stopOnMatch = true,
            ),
        )

        val incompatible = findIncompatibleRegexRules(dao.rules())
        assertEquals("unsupported_syntax", incompatible["rule-legacy-lookbehind"])

        app.container.settings.setCaptureEnabled(true)
        val listener = Robolectric.buildService(NotifListener::class.java).create().get()
        listener.onNotificationPosted(
            notification("com.example.bank", "k-bank", "Transfer account:1234567890 confirmed", System.currentTimeMillis()),
        )
        listener.awaitIdle()

        assertEquals(1, server.requestCount)
        val payload = server.takeRequest().body.readUtf8()
        assertFalse("Original plaintext must never be sent on RE2J mask compile failure", payload.contains("1234567890"))
        assertFalse("Original plaintext must never be sent on RE2J mask compile failure", payload.contains("Transfer account:"))
        assertTrue("Fail-closed mask marker must be sent", payload.contains("[MASKED]"))
    }

    private fun notification(pkg: String, key: String, text: String, postedAt: Long): StatusBarNotification {
        val notification = Notification.Builder(app, "messages")
            .setSmallIcon(android.R.drawable.stat_notify_chat)
            .setContentTitle("Sender")
            .setContentText(text)
            .build()
        return StatusBarNotification(
            pkg,
            pkg,
            7,
            key,
            0,
            0,
            0,
            notification,
            android.os.Process.myUserHandle(),
            postedAt,
        )
    }
}
