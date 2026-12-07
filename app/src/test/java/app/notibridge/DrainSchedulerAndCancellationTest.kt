package app.notibridge

import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import app.notibridge.core.CoreJson
import app.notibridge.core.MatchExpr
import app.notibridge.core.RawNotification
import app.notibridge.delivery.DrainScheduler
import app.notibridge.delivery.WebhookClient
import app.notibridge.storage.AppSelectionEntity
import app.notibridge.storage.DestinationEntity
import app.notibridge.storage.RuleEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(application = TestApp::class, sdk = [34])
class DrainSchedulerAndCancellationTest {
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
    fun enqueueDuringInFlightDeliveryDoesNotCancelOrDuplicate() = runBlocking {
        val firstReachedServer = CountDownLatch(1)
        val allowFirstToComplete = CountDownLatch(1)
        val receivedBodies = CopyOnWriteArrayList<String>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val body = request.body.readUtf8()
                receivedBodies.add(body)
                if (receivedBodies.size == 1) {
                    firstReachedServer.countDown()
                    allowFirstToComplete.await(5, TimeUnit.SECONDS)
                }
                return MockResponse().setResponseCode(200).setBody("{}")
            }
        }

        val dao = app.container.db.dao()
        dao.upsertDestination(
            DestinationEntity(
                id = "dest-1",
                name = "Hook",
                url = server.url("/hook").toString(),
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
                id = "rule-1",
                name = "All",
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
                destinationId = "dest-1",
                stopOnMatch = true,
            ),
        )
        app.container.settings.setCaptureEnabled(true)

        // Wire scheduler to launch deliverer asynchronously so we can enqueue a second notification mid-flight.
        var firstJob: kotlinx.coroutines.Job? = null
        app.container.scheduler.testRunner = {
            runBlocking { app.container.deliverer.run() }
        }
        val now = System.currentTimeMillis()
        // Post notification 1 on background thread so it blocks in HTTP while we post notification 2.
        firstJob = launch(Dispatchers.IO) {
            app.container.pipeline.onPosted(raw("k1", "first message", now))
        }
        assertTrue("First HTTP request should reach server", firstReachedServer.await(5, TimeUnit.SECONDS))

        // While request 1 is in-flight, post notification 2 which calls scheduler.enqueue(0).
        app.container.pipeline.onPosted(raw("k2", "second message", now + 100))

        // Let request 1 finish; the running drain must finish request 1 and then send request 2 once each.
        allowFirstToComplete.countDown()
        withTimeout(5_000) { firstJob.join() }

        assertEquals(2, server.requestCount)
        assertEquals(2, receivedBodies.size)
        assertTrue(receivedBodies.any { it.contains("first message") })
        assertTrue(receivedBodies.any { it.contains("second message") })

        // Verify neither delivery is stuck in SENDING and no duplicate attempts exist.
        assertEquals(0, dao.due(System.currentTimeMillis() + 60_000).size)
        val deliveries = dao.deliveriesFor(dao.event(extractEventId(receivedBodies[0]))!!.id) +
            dao.deliveriesFor(dao.event(extractEventId(receivedBodies[1]))!!.id)
        assertEquals(2, deliveries.size)
        assertTrue(deliveries.all { it.status == "SENT" && it.attemptCount == 1 })
    }

    @Test
    fun workManagerEnqueueDoesNotCancelExistingUniqueWork() {
        val config = Configuration.Builder()
            .setExecutor(SynchronousExecutor())
            .build()
        WorkManagerTestInitHelper.initializeTestWorkManager(app, config)
        val workManager = WorkManager.getInstance(app)
        val scheduler = DrainScheduler(app)

        scheduler.enqueue(0L)
        val firstInfos = workManager.getWorkInfosForUniqueWork(DrainScheduler.NAME).get()
        assertEquals(1, firstInfos.size)
        val firstId = firstInfos.single().id

        // Second enqueue must keep (never cancel/replace) the existing work request.
        scheduler.enqueue(0L)
        val afterInfos = workManager.getWorkInfosForUniqueWork(DrainScheduler.NAME).get()
        val firstAfter = afterInfos.first { it.id == firstId }
        assertNotEquals(WorkInfo.State.CANCELLED, firstAfter.state)
    }

    @Test
    fun sendSuspendCancelsUnderlyingHttpCallPromptly() = runBlocking {
        val reached = CountDownLatch(1)
        val release = CountDownLatch(1)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                reached.countDown()
                release.await(10, TimeUnit.SECONDS)
                return MockResponse().setResponseCode(200).setBody("{}")
            }
        }
        val sender = WebhookClient { httpClient }
        val started = System.nanoTime()
        val deferred = async(Dispatchers.IO) {
            sender.sendSuspend(
                url = server.url("/slow").toString(),
                method = "POST",
                body = "{}".toByteArray(),
                headers = emptyMap(),
                timeoutMs = 10_000,
            )
        }
        assertTrue(reached.await(5, TimeUnit.SECONDS))
        deferred.cancel()
        var cancelled = false
        try {
            deferred.await()
        } catch (_: CancellationException) {
            cancelled = true
        }
        val elapsedMs = (System.nanoTime() - started) / 1_000_000
        release.countDown()
        assertTrue("Expected CancellationException", cancelled)
        assertTrue("Expected prompt cancellation, took ${elapsedMs}ms", elapsedMs < 3_000)
    }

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

    private fun extractEventId(bodyJson: String): String {
        val match = Regex("\"event_id\":\"([^\"]+)\"").find(bodyJson)
        return match!!.groupValues[1]
    }
}
