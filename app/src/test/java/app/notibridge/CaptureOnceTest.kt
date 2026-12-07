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
import app.notibridge.storage.SoftwareSecretBox
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.nio.charset.StandardCharsets

class TestApp : NotiBridgeApp() {
    override val scheduleWorkers: Boolean = false

    override fun buildContainer(): AppContainer = createContainer(this, SoftwareSecretBox())
}

@RunWith(RobolectricTestRunner::class)
@Config(application = TestApp::class, sdk = [34])
class CaptureOnceTest {
    private lateinit var server: MockWebServer
    private lateinit var app: TestApp

    @Before
    fun setUp() {
        val held = HeldCertificate.Builder()
            .commonName("localhost")
            .addSubjectAlternativeName("localhost")
            .build()
        val serverCerts = HandshakeCertificates.Builder()
            .heldCertificate(held)
            .build()
        val clientCerts = HandshakeCertificates.Builder()
            .addTrustedCertificate(held.certificate)
            .build()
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
    fun oneAllowedNotificationBecomesOnePost() = runBlocking {
        val dao = app.container.db.dao()
        val destinationId = "dest-1"
        dao.upsertDestination(
            DestinationEntity(
                id = destinationId,
                name = "hook",
                url = server.url("/hook").toString(),
                method = "POST",
                enabled = true,
                preset = "none",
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
                label = "Messages",
                enabled = true,
                role = "APP",
                addedAt = 1L,
            ),
        )
        dao.upsertRule(
            RuleEntity(
                id = "rule-1",
                name = "All messages",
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
                destinationId = destinationId,
                stopOnMatch = true,
            ),
        )
        app.container.settings.setCaptureEnabled(true)

        val listener = Robolectric.buildService(NotifListener::class.java).create().get()
        val posted = System.currentTimeMillis()
        listener.onNotificationPosted(notification("com.example.chat", "key-1", "What should we eat tonight", posted))
        listener.awaitIdle()

        assertEquals(1, server.requestCount)
        val request = server.takeRequest()
        assertEquals("/hook", request.path)
        val idempotency = request.getHeader("Idempotency-Key")
        assertNotNull(idempotency)
        assertTrue(idempotency!!.isNotBlank())
        val raw = request.body.readUtf8()
        assertTrue(raw.contains("What should we eat tonight"))
        assertEquals(idempotency, request.getHeader("X-NB-Event-Id"))

        listener.onNotificationPosted(notification("com.example.chat", "key-1", "What should we eat tonight", posted))
        listener.onNotificationPosted(notification("com.example.other", "key-2", "other app", posted))
        listener.awaitIdle()
        assertEquals(1, server.requestCount)

        val stored = dao.event(idempotency)
        assertNotNull(stored)
        val cipher = stored!!.bodyCipher
        assertNotNull(cipher)
        val asText = String(cipher!!, StandardCharsets.ISO_8859_1)
        assertFalse(asText.contains("What should we eat tonight"))
        assertEquals("What should we eat tonight", app.container.secrets.decryptText(cipher))
    }

    private fun notification(pkg: String, key: String, text: String, postedAt: Long): StatusBarNotification {
        val notification = Notification.Builder(app, "messages")
            .setSmallIcon(android.R.drawable.stat_notify_chat)
            .setContentTitle("Mom")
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
