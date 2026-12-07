package app.notibridge

import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.TestListenableWorkerBuilder
import app.notibridge.core.CoreJson
import app.notibridge.core.MatchExpr
import app.notibridge.core.RawMessage
import app.notibridge.core.RawNotification
import app.notibridge.delivery.DeliveryWorker
import app.notibridge.storage.AppSelectionEntity
import app.notibridge.storage.DestinationEntity
import app.notibridge.storage.RuleEntity
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = TestApp::class, sdk = [34])
class CaptureStabilityTest {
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
        repeat(10) { server.enqueue(MockResponse().setResponseCode(200).setBody("{}")) }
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
        runBlocking {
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
            dao.upsertApp(AppSelectionEntity("com.example.chat", "Chat", true, "APP", 1L))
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
        }
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun dedupeDropsSameContentAfter30sButKeepsGenuineRepeatedUserMessages() = runBlocking {
        val pipeline = app.container.pipeline
        val base = System.currentTimeMillis() - 120_000L

        // General notification reposted 35s later with identical content -> must be dropped (only 1 POST).
        pipeline.onPosted(raw("k-gen", "Order ready", base))
        pipeline.onPosted(raw("k-gen", "Order ready", base + 35_000L))
        assertEquals(1, server.requestCount)

        // After notification removal, a genuinely new identical notification 2s later -> delivered!
        pipeline.onRemoved("com.example.chat", "k-gen")
        pipeline.onPosted(raw("k-gen", "Order ready", base + 37_000L))
        assertEquals(2, server.requestCount)

        // Conversation where user sends "ㅇㅇ" twice 2 seconds apart -> BOTH delivered (no 30s bucket collision).
        pipeline.onPosted(
            raw(
                key = "k-conv",
                text = null,
                postedAt = base + 40_000L,
                messaging = true,
                messages = listOf(RawMessage("Mom", "ㅇㅇ", base + 40_000L)),
            ),
        )
        pipeline.onPosted(
            raw(
                key = "k-conv",
                text = null,
                postedAt = base + 42_000L,
                messaging = true,
                messages = listOf(
                    RawMessage("Mom", "ㅇㅇ", base + 40_000L),
                    RawMessage("Mom", "ㅇㅇ", base + 42_000L),
                ),
            ),
        )
        assertEquals(4, server.requestCount)
    }

    @Test
    fun seedActivePreventsHistoricalNotificationFloodOnReconnect() = runBlocking {
        val pipeline = app.container.pipeline
        val now = System.currentTimeMillis()
        pipeline.observeFloorMs = now
        val oldConv = raw(
            key = "k-active",
            text = null,
            postedAt = now - 60_000L,
            messaging = true,
            messages = listOf(
                RawMessage("Mom", "old 1", now - 120_000L),
                RawMessage("Mom", "old 2", now - 60_000L),
            ),
        )
        pipeline.seedActive(oldConv)
        assertEquals(0, server.requestCount)

        // Next update brings 1 new message -> only the new message is forwarded.
        pipeline.onPosted(
            oldConv.copy(
                postTimeMs = now + 1_000L,
                messages = oldConv.messages!! + RawMessage("Mom", "fresh", now + 1_000L),
            ),
        )
        assertEquals(1, server.requestCount)
    }

    private fun raw(
        key: String,
        text: String?,
        postedAt: Long,
        messaging: Boolean = false,
        messages: List<RawMessage>? = null,
    ) = RawNotification(
        packageName = "com.example.chat",
        appLabel = "Chat",
        sbnKey = key,
        postTimeMs = postedAt,
        isGroupSummary = false,
        category = if (messaging) "msg" else null,
        channelId = "chat",
        title = "Mom",
        text = text,
        bigText = null,
        textLines = null,
        ticker = null,
        messages = messages,
        messagingStyle = messaging,
    )
}
