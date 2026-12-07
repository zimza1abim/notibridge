package app.notibridge

import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.ExistingWorkPolicy
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import app.notibridge.core.Condition
import app.notibridge.core.CoreJson
import app.notibridge.core.Field
import app.notibridge.core.MatchExpr
import app.notibridge.core.MatchGroup
import app.notibridge.core.Op
import app.notibridge.core.RawMessage
import app.notibridge.core.RawNotification
import app.notibridge.delivery.DrainScheduler
import app.notibridge.storage.AppSelectionEntity
import app.notibridge.storage.DeliveryEntity
import app.notibridge.storage.DestinationEntity
import app.notibridge.storage.EventEntity
import app.notibridge.storage.RuleEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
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
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(application = TestApp::class, sdk = [34])
class DeliveryQueueAndSchedulingTest {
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
            runBlocking { app.container.deliverer.run() }
        }
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun disabledWebhookBacklogOf30DoesNotStarveActiveWebhookAndDrainsWhenReenabled() = runBlocking {
        val dao = app.container.db.dao()
        val now = System.currentTimeMillis()
        dao.upsertDestination(dest("dest-disabled", server.url("/disabled").toString(), enabled = false))
        dao.upsertDestination(dest("dest-active", server.url("/active").toString(), enabled = true))

        // Fill 35 older pending deliveries for the disabled webhook (exceeds LIMIT 30).
        for (i in 0 until 35) {
            val ev = event("ev-dis-$i", now - 60_000L + i)
            val del = delivery("del-dis-$i", ev.id, "r-dis", "dest-disabled", now - 60_000L + i)
            dao.insertFresh(ev, listOf(del))
        }
        // Add 1 newer pending delivery for the active webhook.
        val activeEv = event("ev-act-1", now)
        val activeDel = delivery("del-act-1", activeEv.id, "r-act", "dest-active", now)
        dao.insertFresh(activeEv, listOf(activeDel))

        server.enqueue(MockResponse().setResponseCode(200).setBody("{}"))
        app.container.deliverer.run()

        // Active webhook must be delivered immediately despite 35 disabled-webhook rows ahead of it.
        assertEquals(1, server.requestCount)
        assertEquals("/active", server.takeRequest(1, TimeUnit.SECONDS)!!.path)
        assertEquals("SENT", dao.deliveriesFor("ev-act-1").single().status)

        // Disabled webhook backlog remains PENDING until re-enabled, then drains cleanly.
        assertEquals("PENDING", dao.deliveriesFor("ev-dis-0").single().status)
        dao.upsertDestination(dest("dest-disabled", server.url("/disabled").toString(), enabled = true))
        repeat(35) { server.enqueue(MockResponse().setResponseCode(200).setBody("{}")) }
        app.container.deliverer.run()

        assertEquals(36, server.requestCount)
        assertEquals("SENT", dao.deliveriesFor("ev-dis-0").single().status)
        assertEquals("SENT", dao.deliveriesFor("ev-dis-34").single().status)
    }

    @Test
    fun shorterRetryReplacesLongerPendingDelayWithoutBeingChainedBehindIt() = runBlocking {
        val config = Configuration.Builder()
            .setExecutor(SynchronousExecutor())
            .build()
        WorkManagerTestInitHelper.initializeTestWorkManager(app, config)
        val workManager = WorkManager.getInstance(app)
        val scheduler = DrainScheduler(app)

        // Schedule a long 6-hour delayed retry.
        val sixHoursMs = TimeUnit.HOURS.toMillis(6)
        scheduler.enqueueFollowUp(sixHoursMs)
        val longInfos = workManager.getWorkInfosForUniqueWork(DrainScheduler.DELAYED_NAME).get()
        val longWork = longInfos.single { it.state == WorkInfo.State.ENQUEUED }
        val longScheduleAt = longWork.nextScheduleTimeMillis

        // Now a 10-second retry is needed: must replace the 6-hour timer, NOT chain after it.
        val tenSecondsMs = TimeUnit.SECONDS.toMillis(10)
        scheduler.enqueueFollowUp(tenSecondsMs)
        val shortInfos = workManager.getWorkInfosForUniqueWork(DrainScheduler.DELAYED_NAME).get()
        val activeShort = shortInfos.filter { it.state == WorkInfo.State.ENQUEUED }
        assertEquals(1, activeShort.size)
        val shortWork = activeShort.single()
        assertNotEquals(longWork.id, shortWork.id)
        assertTrue(
            "Expected short retry (${shortWork.nextScheduleTimeMillis}) well before 6h retry ($longScheduleAt)",
            shortWork.nextScheduleTimeMillis + TimeUnit.HOURS.toMillis(5) < longScheduleAt,
        )

        // Scheduling another 6-hour retry while 10s is pending must KEEP the earlier 10s work.
        scheduler.enqueueFollowUp(sixHoursMs)
        val keptInfos = workManager.getWorkInfosForUniqueWork(DrainScheduler.DELAYED_NAME).get()
            .filter { it.state == WorkInfo.State.ENQUEUED }
        assertEquals(1, keptInfos.size)
        assertEquals(shortWork.id, keptInfos.single().id)
    }

    @Test
    fun delayedRetryLookupFailureUsesAppendOrReplaceAndDoesNotCancelExistingWork() = runBlocking {
        // Pure policy check: unknown lookup (null) must never REPLACE.
        assertEquals(
            ExistingWorkPolicy.APPEND_OR_REPLACE,
            DrainScheduler.chooseDelayedWorkPolicy(existing = null, targetAt = 10_000L, trackedScheduledAt = Long.MAX_VALUE),
        )
        assertEquals(
            ExistingWorkPolicy.REPLACE,
            DrainScheduler.chooseDelayedWorkPolicy(existing = emptyList(), targetAt = 10_000L, trackedScheduledAt = Long.MAX_VALUE),
        )

        val config = Configuration.Builder()
            .setExecutor(SynchronousExecutor())
            .build()
        WorkManagerTestInitHelper.initializeTestWorkManager(app, config)
        val workManager = WorkManager.getInstance(app)
        val scheduler = DrainScheduler(app)

        // Enqueue an initial delayed work item.
        scheduler.enqueueFollowUp(TimeUnit.HOURS.toMillis(1))
        val firstWork = workManager.getWorkInfosForUniqueWork(DrainScheduler.DELAYED_NAME).get()
            .single { it.state == WorkInfo.State.ENQUEUED }

        // Simulate lookup failure/timeout: must append safely instead of cancelling the existing work.
        scheduler.delayedWorkLookup = { null }
        scheduler.enqueueFollowUp(TimeUnit.SECONDS.toMillis(10))

        val afterInfos = workManager.getWorkInfosForUniqueWork(DrainScheduler.DELAYED_NAME).get()
        val firstAfter = afterInfos.first { it.id == firstWork.id }
        assertNotEquals(WorkInfo.State.CANCELLED, firstAfter.state)
        assertEquals(2, afterInfos.count { it.state == WorkInfo.State.ENQUEUED || it.state == WorkInfo.State.BLOCKED })
    }

    @Test
    fun twoRulesTargetingSameWebhookCollapseToSingleHighestPriorityDelivery() = runBlocking {
        val dao = app.container.db.dao()
        dao.upsertDestination(dest("dest-shared", server.url("/shared").toString(), enabled = true))
        dao.upsertApp(AppSelectionEntity("com.example.bank", "Bank", true, "APP", 1_000L))
        // Higher priority rule masks OTP; lower priority rule passes OTP — both target dest-shared.
        dao.upsertRule(rule("r-high", priority = 20, otpPolicy = "mask", destId = "dest-shared"))
        dao.upsertRule(rule("r-low", priority = 10, otpPolicy = "pass", destId = "dest-shared"))
        app.container.settings.setCaptureEnabled(true)

        server.enqueue(MockResponse().setResponseCode(200).setBody("{}"))
        val now = System.currentTimeMillis()
        app.container.pipeline.onPosted(
            RawNotification(
                packageName = "com.example.bank",
                appLabel = "Bank",
                sbnKey = "k-shared",
                postTimeMs = now,
                isGroupSummary = false,
                category = "msg",
                channelId = "ch",
                title = "Bank",
                text = "Verification code 445566",
                bigText = null,
                textLines = null,
                ticker = null,
                messages = null,
                messagingStyle = false,
            ),
        )

        // Must send exactly ONCE using the higher-priority rule (no duplicate Idempotency-Key send).
        assertEquals(1, server.requestCount)
        val req = server.takeRequest(1, TimeUnit.SECONDS)!!
        val payload = Json.parseToJsonElement(req.body.readUtf8()).jsonObject
        assertEquals("Verification code [OTP]", payload["body"]!!.jsonPrimitive.content)
        assertEquals("r-high", payload["rule"]!!.jsonObject["id"]!!.jsonPrimitive.content)
    }

    @Test
    fun disabledWebhookRuleAndFallbackDoNotEnqueuePendingAndLogDestinationDisabled() = runBlocking {
        val dao = app.container.db.dao()
        dao.upsertDestination(dest("dest-off", server.url("/off").toString(), enabled = false))
        dao.upsertApp(AppSelectionEntity("com.example.bank", "Bank", true, "APP", 1_000L))
        // Rule explicitly targeting disabled webhook + rule relying on default fallback.
        dao.upsertRule(rule("r-explicit-off", priority = 20, otpPolicy = "pass", destId = "dest-off"))
        dao.upsertRule(rule("r-fallback-off", priority = 10, otpPolicy = "pass", destId = ""))
        app.container.settings.setCaptureEnabled(true)

        val now = System.currentTimeMillis()
        app.container.pipeline.onPosted(
            RawNotification(
                packageName = "com.example.bank",
                appLabel = "Bank",
                sbnKey = "k-off-1",
                postTimeMs = now,
                isGroupSummary = false,
                category = "msg",
                channelId = "ch",
                title = "Bank",
                text = "While disabled",
                bigText = null,
                textLines = null,
                ticker = null,
                messages = null,
                messagingStyle = false,
            ),
        )

        // No delivery queued; recorded as destination_disabled.
        assertEquals(0, server.requestCount)
        assertEquals(0, dao.observePending().first())
        val events = dao.observeEvents().first()
        assertEquals(1, events.size)
        assertEquals("destination_disabled", events.single().filterReason)
        assertTrue(dao.deliveriesFor(events.single().id).isEmpty())
        val filteredLogs = dao.observeFiltered().first()
        assertTrue(filteredLogs.any { it.reason == "destination_disabled" })

        // Re-enabling webhook must NOT retroactively flood old notifications.
        dao.upsertDestination(dest("dest-off", server.url("/off").toString(), enabled = true))
        app.container.deliverer.run()
        assertEquals(0, server.requestCount)
    }

    @Test
    fun collapsedLowerPriorityRuleStillUpdatesCooldownWithinBatch() = runBlocking {
        val dao = app.container.db.dao()
        dao.upsertDestination(dest("dest-cd", server.url("/cd").toString(), enabled = true))
        dao.upsertApp(AppSelectionEntity("com.example.bank", "Bank", true, "APP", 1_000L))
        // High-priority rule matches only "URGENT"; low-priority rule matches all with 60s cooldown.
        val urgentMatch = CoreJson.encodeToString(
            MatchExpr.serializer(),
            MatchExpr(any = listOf(MatchGroup(listOf(Condition(Field.BODY, Op.CONTAINS, "URGENT"))))),
        )
        dao.upsertRule(
            rule("r-urgent", priority = 20, otpPolicy = "pass", destId = "dest-cd").copy(
                matchJson = urgentMatch,
            ),
        )
        dao.upsertRule(
            rule("r-low-cd", priority = 10, otpPolicy = "pass", destId = "dest-cd").copy(
                cooldownSec = 60,
            ),
        )
        app.container.settings.setCaptureEnabled(true)

        server.enqueue(MockResponse().setResponseCode(200).setBody("{}"))
        val now = System.currentTimeMillis()
        app.container.pipeline.onPosted(
            RawNotification(
                packageName = "com.example.bank",
                appLabel = "Bank",
                sbnKey = "k-cd",
                postTimeMs = now,
                isGroupSummary = false,
                category = "msg",
                channelId = "ch",
                title = "Bank",
                text = "URGENT alert",
                bigText = null,
                textLines = null,
                ticker = null,
                messages = listOf(
                    RawMessage(sender = "Bank", text = "URGENT alert", timeMs = now - 1_000L),
                    RawMessage(sender = "Bank", text = "Follow-up info", timeMs = now),
                ),
                messagingStyle = true,
            ),
        )

        // Message 1 matched both rules and collapsed to r-urgent, updating r-low-cd's lastMatch.
        // Message 2 does not match r-urgent and must be suppressed by r-low-cd's 60s cooldown!
        assertEquals(1, server.requestCount)
        val body = server.takeRequest(1, TimeUnit.SECONDS)!!.body.readUtf8()
        assertTrue(body.contains("URGENT alert"))
    }

    private fun dest(id: String, url: String, enabled: Boolean) = DestinationEntity(
        id = id,
        name = id,
        url = url,
        method = "POST",
        enabled = enabled,
        preset = "manual",
        timeoutMs = 5_000,
        hmacEnabled = false,
        hmacSecretCipher = null,
        pausedReason = null,
        cooldownSec = 0,
        hourlyCap = 60,
        template = null,
    )

    private fun rule(id: String, priority: Int, otpPolicy: String, destId: String) = RuleEntity(
        id = id,
        name = id,
        enabled = true,
        priority = priority,
        scopeKind = "app",
        scopePackages = """["com.example.bank"]""",
        matchJson = CoreJson.encodeToString(MatchExpr.serializer(), MatchExpr()),
        otpPolicy = otpPolicy,
        maskJson = "[]",
        includeBody = true,
        cooldownSec = 0,
        batchWindowSec = 0,
        destinationId = destId,
        stopOnMatch = false,
    )

    private fun event(id: String, postedAt: Long) = EventEntity(
        id = id,
        kind = "app_notification",
        packageName = "com.example.chat",
        appLabel = "Chat",
        sbnKey = "sbn-$id",
        conversationKey = "sbn-$id",
        category = "msg",
        channelId = "ch",
        sender = "Alice",
        title = "Alice",
        bodyCipher = app.container.secrets.encryptText("hello $id"),
        bodyLen = 10,
        postedAt = postedAt,
        capturedAt = postedAt,
        dedupeKey = "dk-$id",
        otpDetected = false,
        masked = false,
        hiddenByOs = false,
        truncated = false,
        filterReason = null,
    )

    private fun delivery(id: String, eventId: String, ruleId: String, destId: String, nextAttemptAt: Long) =
        DeliveryEntity(
            id = id,
            eventId = eventId,
            ruleId = ruleId,
            destinationId = destId,
            status = "PENDING",
            attemptCount = 0,
            nextAttemptAt = nextAttemptAt,
            lastHttpCode = null,
            lastErrorClass = null,
            createdAt = nextAttemptAt,
            updatedAt = nextAttemptAt,
            ignoreAge = false,
            bodyCipher = app.container.secrets.encryptText("hello $id"),
        )
}
