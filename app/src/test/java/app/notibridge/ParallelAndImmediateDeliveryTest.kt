package app.notibridge

import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.WorkManager
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import app.notibridge.core.CoreJson
import app.notibridge.core.MatchExpr
import app.notibridge.core.RawNotification
import app.notibridge.delivery.DrainScheduler
import app.notibridge.storage.AppSelectionEntity
import app.notibridge.storage.DeliveryEntity
import app.notibridge.storage.DestinationEntity
import app.notibridge.storage.EventEntity
import app.notibridge.storage.RuleEntity
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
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
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

@RunWith(RobolectricTestRunner::class)
@Config(application = TestApp::class, sdk = [34])
class ParallelAndImmediateDeliveryTest {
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
        val config = Configuration.Builder().setExecutor(SynchronousExecutor()).build()
        WorkManagerTestInitHelper.initializeTestWorkManager(app, config)
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun slowWebhookDoesNotBlockFastWebhook() = runBlocking {
        val slowArrived = CountDownLatch(1)
        val fastDoneAt = AtomicLong(0L)
        val slowDoneAt = AtomicLong(0L)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.path == "/slow") {
                    slowArrived.countDown()
                    Thread.sleep(600)
                    slowDoneAt.set(System.nanoTime())
                    return MockResponse().setResponseCode(200).setBody("{}")
                }
                fastDoneAt.set(System.nanoTime())
                return MockResponse().setResponseCode(200).setBody("{}")
            }
        }
        val dao = app.container.db.dao()
        val now = System.currentTimeMillis()
        dao.upsertDestination(dest("d-slow", server.url("/slow").toString()))
        dao.upsertDestination(dest("d-fast", server.url("/fast").toString()))
        dao.insertFresh(event("e-slow", now), listOf(delivery("del-slow", "e-slow", "d-slow", now)))
        dao.insertFresh(event("e-fast", now + 1), listOf(delivery("del-fast", "e-fast", "d-fast", now + 1)))

        app.container.deliverer.run()

        assertEquals(2, server.requestCount)
        assertTrue("Fast webhook must finish before slow webhook", fastDoneAt.get() < slowDoneAt.get())
        assertEquals("SENT", dao.deliveriesFor("e-slow").single().status)
        assertEquals("SENT", dao.deliveriesFor("e-fast").single().status)
    }

    @Test
    fun runBudgetStopsBeforeClaimingMoreDeliveries() = runBlocking {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                Thread.sleep(120)
                return MockResponse().setResponseCode(200).setBody("{}")
            }
        }
        val dao = app.container.db.dao()
        val now = System.currentTimeMillis()
        dao.upsertDestination(dest("d-budget", server.url("/b").toString()))
        for (i in 1..4) {
            dao.insertFresh(event("e-b-$i", now + i), listOf(delivery("del-b-$i", "e-b-$i", "d-budget", now + i)))
        }

        // Budget of 50ms allows 1 delivery to run and stops before claiming the rest.
        app.container.deliverer.run(budgetMs = 50L)

        val statuses = (1..4).map { dao.deliveriesFor("e-b-$it").single().status }
        assertTrue("At least one delivery must stay PENDING when budget hits", statuses.contains("PENDING"))
        assertTrue("No delivery may be left stuck in SENDING", statuses.none { it == "SENDING" })
    }

    @Test
    fun immediateFirstAttemptSkipsWorkManagerOnSuccessAndUsesWorkManagerOnRetry() = runBlocking {
        val delivered = CountDownLatch(1)
        val failed = CountDownLatch(1)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                return if (request.path == "/ok") {
                    delivered.countDown()
                    MockResponse().setResponseCode(200).setBody("{}")
                } else {
                    failed.countDown()
                    MockResponse().setResponseCode(500).setBody("err")
                }
            }
        }
        val dao = app.container.db.dao()
        val wm = WorkManager.getInstance(app)
        dao.upsertDestination(dest("d-ok", server.url("/ok").toString()))
        dao.upsertApp(AppSelectionEntity("com.example.chat", "Chat", true, "APP", 1L))
        dao.upsertRule(
            RuleEntity(
                id = "r-ok",
                name = "OK",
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
                destinationId = "d-ok",
                stopOnMatch = true,
            ),
        )
        app.container.settings.setCaptureEnabled(true)
        app.container.scheduler.testRunner = null

        val now = System.currentTimeMillis()
        app.container.pipeline.onPosted(raw("k-ok", "instant", now))
        assertTrue("Immediate drain must deliver without WorkManager", delivered.await(5, TimeUnit.SECONDS))
        Thread.sleep(100)
        assertTrue(wm.getWorkInfosForUniqueWork(DrainScheduler.NAME).get().isEmpty())
        assertTrue(wm.getWorkInfosForUniqueWork(DrainScheduler.DELAYED_NAME).get().isEmpty())

        // Now point webhook to 500 -> immediate attempt fails and schedules WorkManager retry.
        dao.upsertDestination(dest("d-ok", server.url("/fail").toString()))
        app.container.pipeline.onPosted(raw("k-fail", "retry me", now + 10))
        assertTrue(failed.await(5, TimeUnit.SECONDS))
        Thread.sleep(200)
        val delayed = wm.getWorkInfosForUniqueWork(DrainScheduler.DELAYED_NAME).get()
        assertTrue("Failed immediate attempt must schedule delayed WorkManager retry", delayed.isNotEmpty())
    }

    private fun dest(id: String, url: String) = DestinationEntity(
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
        hourlyCap = 60,
        template = null,
    )

    private fun event(id: String, now: Long) = EventEntity(
        id = id,
        kind = "app_notification",
        packageName = "com.example.chat",
        appLabel = "Chat",
        sbnKey = "k-$id",
        conversationKey = "k-$id",
        category = "",
        channelId = "",
        sender = "Alice",
        title = "Alice",
        bodyCipher = app.container.secrets.encryptText("body $id"),
        bodyLen = 8,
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

    private fun raw(key: String, text: String, postedAt: Long) = RawNotification(
        packageName = "com.example.chat",
        appLabel = "Chat",
        sbnKey = key,
        postTimeMs = postedAt,
        isGroupSummary = false,
        category = "msg",
        channelId = "chat",
        title = "Alice",
        text = text,
        bigText = null,
        textLines = null,
        ticker = null,
        messages = null,
        messagingStyle = false,
    )
}
