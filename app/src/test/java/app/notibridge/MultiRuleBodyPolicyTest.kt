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
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = TestApp::class, sdk = [34])
class MultiRuleBodyPolicyTest {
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
    fun multipleMatchingRulesApplyIndependentOtpMaskingAndBodyExclusion() = runBlocking {
        val dao = app.container.db.dao()
        repeat(3) { server.enqueue(MockResponse().setResponseCode(200).setBody("{}")) }

        dao.upsertDestination(dest("dest-pass", server.url("/pass").toString()))
        dao.upsertDestination(dest("dest-mask", server.url("/mask").toString()))
        dao.upsertDestination(dest("dest-nobody", server.url("/nobody").toString()))
        dao.upsertApp(
            AppSelectionEntity(
                packageName = "com.example.bank",
                label = "Bank",
                enabled = true,
                role = "SMS",
                addedAt = 1L,
            ),
        )
        // Highest priority passes raw OTP, lower priorities mask OTP or exclude body.
        dao.upsertRule(rule("r-pass", priority = 30, otpPolicy = "pass", includeBody = true, destId = "dest-pass"))
        dao.upsertRule(rule("r-mask", priority = 20, otpPolicy = "mask", includeBody = true, destId = "dest-mask"))
        dao.upsertRule(rule("r-nobody", priority = 10, otpPolicy = "pass", includeBody = false, destId = "dest-nobody"))
        app.container.settings.setCaptureEnabled(true)

        val listener = Robolectric.buildService(NotifListener::class.java).create().get()
        val posted = System.currentTimeMillis()
        listener.onNotificationPosted(notification("com.example.bank", "k-otp-1", "Verification code 135790", posted))
        listener.awaitIdle()

        assertEquals(3, server.requestCount)
        val byPath = (0 until 3).associate {
            val req = server.takeRequest()
            val json = Json.parseToJsonElement(req.body.readUtf8()).jsonObject
            req.path!! to json
        }

        val passPayload = byPath["/pass"]!!
        assertEquals("Verification code 135790", passPayload["body"]!!.jsonPrimitive.content)
        assertFalse(passPayload["flags"]!!.jsonObject["masked"]!!.jsonPrimitive.boolean)

        val maskPayload = byPath["/mask"]!!
        assertEquals("Verification code [OTP]", maskPayload["body"]!!.jsonPrimitive.content)
        assertFalse(maskPayload["body"]!!.jsonPrimitive.content.contains("135790"))
        assertTrue(maskPayload["flags"]!!.jsonObject["masked"]!!.jsonPrimitive.boolean)

        val nobodyPayload = byPath["/nobody"]!!
        assertEquals("", nobodyPayload["body"]!!.jsonPrimitive.content)

        // Body retention cleanup must clear per-delivery encrypted bodies as well.
        val eventId = passPayload["event_id"]!!.jsonPrimitive.content
        dao.forgetBodies(posted + 1_000L)
        assertNull(dao.event(eventId)!!.bodyCipher)
        assertTrue(dao.deliveriesFor(eventId).all { it.bodyCipher == null })
    }

    @Test
    fun higherPriorityMaskRuleDoesNotEraseBodyForLowerPriorityPassRule() = runBlocking {
        val dao = app.container.db.dao()
        repeat(2) { server.enqueue(MockResponse().setResponseCode(200).setBody("{}")) }

        dao.upsertDestination(dest("dest-a", server.url("/a").toString()))
        dao.upsertDestination(dest("dest-b", server.url("/b").toString()))
        dao.upsertApp(
            AppSelectionEntity(
                packageName = "com.example.sms",
                label = "SMS",
                enabled = true,
                role = "SMS",
                addedAt = 1L,
            ),
        )
        dao.upsertRule(rule("r-a", priority = 20, otpPolicy = "mask", includeBody = true, destId = "dest-a"))
        dao.upsertRule(rule("r-b", priority = 10, otpPolicy = "pass", includeBody = true, destId = "dest-b"))
        app.container.settings.setCaptureEnabled(true)

        val listener = Robolectric.buildService(NotifListener::class.java).create().get()
        listener.onNotificationPosted(notification("com.example.sms", "k-otp-2", "OTP 987654", System.currentTimeMillis()))
        listener.awaitIdle()

        assertEquals(2, server.requestCount)
        val byPath = (0 until 2).associate {
            val req = server.takeRequest()
            req.path!! to Json.parseToJsonElement(req.body.readUtf8()).jsonObject
        }
        assertEquals("OTP [OTP]", byPath["/a"]!!["body"]!!.jsonPrimitive.content)
        assertEquals("OTP 987654", byPath["/b"]!!["body"]!!.jsonPrimitive.content)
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

    private fun rule(
        id: String,
        priority: Int,
        otpPolicy: String,
        includeBody: Boolean,
        destId: String,
    ) = RuleEntity(
        id = id,
        name = id,
        enabled = true,
        priority = priority,
        scopeKind = "app",
        scopePackages = """["com.example.bank","com.example.sms"]""",
        matchJson = CoreJson.encodeToString(MatchExpr.serializer(), MatchExpr()),
        otpPolicy = otpPolicy,
        maskJson = "[]",
        includeBody = includeBody,
        cooldownSec = 0,
        batchWindowSec = 0,
        destinationId = destId,
        stopOnMatch = false,
    )

    private fun notification(pkg: String, key: String, text: String, postedAt: Long): StatusBarNotification {
        val notification = Notification.Builder(app, "messages")
            .setSmallIcon(android.R.drawable.stat_notify_chat)
            .setContentTitle("Bank")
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
