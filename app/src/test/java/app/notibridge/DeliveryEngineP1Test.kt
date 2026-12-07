package app.notibridge

import androidx.test.core.app.ApplicationProvider
import app.notibridge.delivery.WebhookClient
import app.notibridge.storage.DeliveryEntity
import app.notibridge.storage.DestinationEntity
import app.notibridge.storage.EventEntity
import app.notibridge.storage.HeaderEntity
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = TestApp::class, sdk = [34])
class DeliveryEngineP1Test {
    private lateinit var server: MockWebServer
    private lateinit var httpClient: OkHttpClient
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
        server.start()
        httpClient = OkHttpClient.Builder()
            .sslSocketFactory(clientCerts.sslSocketFactory(), clientCerts.trustManager)
            .build()
        app = ApplicationProvider.getApplicationContext()
        app.container.http.set(httpClient)
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun redirectMarksDeadConfigWithLocationAndLargeBodyIsBounded() = runBlocking {
        // 1) Bounded response read on large payload.
        val large = "x".repeat(512 * 1024)
        server.enqueue(MockResponse().setResponseCode(200).setBody(large))
        val wireLarge = WebhookClient { httpClient }.sendSuspend(
            server.url("/big").toString(),
            "POST",
            "{}".toByteArray(),
            emptyMap(),
            5_000,
        )
        assertEquals(200, wireLarge.attempt.httpCode)
        assertTrue((wireLarge.snippet?.length ?: 0) <= 200)

        // 2) 302 redirect fails immediately as DEAD/config with Location snippet.
        server.enqueue(MockResponse().setResponseCode(302).addHeader("Location", "https://new.example.com/hook"))
        val dao = app.container.db.dao()
        val now = System.currentTimeMillis()
        dao.upsertDestination(dest("d-302", server.url("/old").toString(), hourlyCap = 60))
        dao.insertFresh(event("e-302", now), listOf(delivery("del-302", "e-302", "d-302", now)))

        app.container.deliverer.run()

        val row = dao.deliveriesFor("e-302").single()
        assertEquals("DEAD", row.status)
        assertEquals("config", row.lastErrorClass)
        assertEquals(302, row.lastHttpCode)
    }

    @Test
    fun hourlyCapIsNotDoubleCountedWithinSingleRun() = runBlocking {
        repeat(4) { server.enqueue(MockResponse().setResponseCode(200).setBody("{}")) }
        val dao = app.container.db.dao()
        val now = System.currentTimeMillis()
        dao.upsertDestination(dest("d-cap", server.url("/cap").toString(), hourlyCap = 3))
        for (i in 1..3) {
            dao.insertFresh(event("e-cap-$i", now + i), listOf(delivery("del-cap-$i", "e-cap-$i", "d-cap", now + i)))
        }

        app.container.deliverer.run()

        assertEquals(3, server.requestCount)
        for (i in 1..3) {
            assertEquals("SENT", dao.deliveriesFor("e-cap-$i").single().status)
        }
    }

    @Test
    fun keystoreDecryptionFailurePausesDestinationWithoutSendingUnauthenticatedRequest() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(401).setBody("unauthorized"))
        val dao = app.container.db.dao()
        val now = System.currentTimeMillis()
        dao.upsertDestination(dest("d-ks", server.url("/ks").toString(), hourlyCap = 60))
        // Corrupt ciphertext simulates invalidated Keystore key.
        dao.upsertHeader(HeaderEntity("h-corrupt", "d-ks", "Authorization", byteArrayOf(1, 2, 3), isSecret = true))
        dao.insertFresh(event("e-ks", now), listOf(delivery("del-ks", "e-ks", "d-ks", now)))

        app.container.deliverer.run()

        assertEquals(0, server.requestCount)
        val row = dao.deliveriesFor("e-ks").single()
        assertEquals("PAUSED", row.status)
        assertEquals("keystore", row.lastErrorClass)
        assertEquals("keystore", dao.destination("d-ks")!!.pausedReason)
    }

    private fun dest(id: String, url: String, hourlyCap: Int) = DestinationEntity(
        id = id,
        name = id,
        url = url,
        method = "POST",
        enabled = true,
        preset = "manual",
        timeoutMs = 5_000,
        hmacEnabled = false,
        hmacSecretCipher = null,
        pausedReason = null,
        cooldownSec = 0,
        hourlyCap = hourlyCap,
        template = null,
    )

    private fun event(id: String, now: Long) = EventEntity(
        id = id,
        kind = "app_notification",
        packageName = "com.example.app",
        appLabel = "App",
        sbnKey = "k-$id",
        conversationKey = "k-$id",
        category = "",
        channelId = "",
        sender = "Alice",
        title = "Alice",
        bodyCipher = app.container.secrets.encryptText("hello $id"),
        bodyLen = 10,
        postedAt = now,
        capturedAt = now,
        dedupeKey = "dedupe-$id",
        otpDetected = false,
        masked = false,
        hiddenByOs = false,
        truncated = false,
        filterReason = null,
    )

    private fun delivery(id: String, eventId: String, destId: String, now: Long) = DeliveryEntity(
        id = id,
        eventId = eventId,
        ruleId = "r1",
        destinationId = destId,
        status = "PENDING",
        attemptCount = 0,
        nextAttemptAt = now,
        lastHttpCode = null,
        lastErrorClass = null,
        createdAt = now,
        updatedAt = now,
        ignoreAge = false,
    )
}
