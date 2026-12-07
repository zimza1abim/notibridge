package app.notibridge

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.notibridge.core.RawMessage
import app.notibridge.core.RawNotification
import app.notibridge.delivery.DrainScheduler
import app.notibridge.pipeline.Pipeline
import app.notibridge.pipeline.RecentRing
import app.notibridge.storage.AndroidKeystoreSecretBox
import app.notibridge.storage.AppDb
import app.notibridge.storage.AppSelectionEntity
import app.notibridge.storage.DeliveryEntity
import app.notibridge.storage.DestinationEntity
import app.notibridge.storage.EventEntity
import app.notibridge.storage.HeaderEntity
import app.notibridge.storage.RuleEntity
import app.notibridge.storage.SecretBox
import app.notibridge.storage.SettingsStore
import app.notibridge.storage.SoftwareSecretBox
import app.notibridge.storage.WatermarkEntity
import app.notibridge.ui.RetryBlockReason
import app.notibridge.ui.checkRetryEligibility
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.security.InvalidKeyException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import javax.crypto.AEADBadTagException
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class StorageStabilityTest {
    private lateinit var db: AppDb
    private lateinit var testScope: CoroutineScope
    private lateinit var settings: SettingsStore
    private lateinit var secrets: SecretBox
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDb::class.java)
            .allowMainThreadQueries()
            .build()
        testScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        settings = SettingsStore(context, testScope)
        secrets = SoftwareSecretBox()
    }

    @After
    fun tearDown() {
        testScope.cancel()
        db.close()
    }

    private fun sampleEvent(id: String, postedAt: Long, bodyCipher: ByteArray? = null, bodyLen: Int = 5) = EventEntity(
        id = id,
        kind = "app_notification",
        packageName = "com.example.chat",
        appLabel = "Chat",
        sbnKey = "0|com.example.chat|1|null|0",
        conversationKey = "0|com.example.chat|1|null|0",
        category = "msg",
        channelId = "default",
        sender = "Alice",
        title = "Alice",
        bodyCipher = bodyCipher,
        bodyLen = bodyLen,
        postedAt = postedAt,
        capturedAt = postedAt,
        dedupeKey = "dedupe-$id",
        otpDetected = false,
        masked = false,
        hiddenByOs = false,
        truncated = false,
        filterReason = null,
    )

    private fun sampleDelivery(
        id: String,
        eventId: String,
        ruleId: String = "r1",
        destId: String = "d1",
        status: String = "SENT",
        bodyCipher: ByteArray? = null,
    ) = DeliveryEntity(
        id = id,
        eventId = eventId,
        ruleId = ruleId,
        destinationId = destId,
        status = status,
        attemptCount = 1,
        nextAttemptAt = 0L,
        lastHttpCode = if (status == "SENT") 200 else 500,
        lastErrorClass = if (status == "SENT") null else "http",
        createdAt = 1_000L,
        updatedAt = 1_000L,
        ignoreAge = false,
        bodyCipher = bodyCipher,
    )

    private fun sampleDest(id: String = "d1", enabled: Boolean = true, pausedReason: String? = null) = DestinationEntity(
        id = id,
        name = "Hook $id",
        url = "https://example.test/$id",
        method = "POST",
        enabled = enabled,
        preset = "bearer",
        timeoutMs = 5_000,
        hmacEnabled = false,
        hmacSecretCipher = null,
        pausedReason = pausedReason,
        cooldownSec = 0,
        hourlyCap = 60,
        template = null,
    )

    @Test
    fun pruneOldEventsAndWatermarksDeletesExpiredButProtectsActiveDeliveries() = runBlocking {
        val dao = db.dao()
        val now = 100L * 86_400_000L
        val cutoff = now - 30L * 86_400_000L

        // Old sent event -> should be pruned (and cascade to delivery).
        dao.insertFresh(sampleEvent("e-old-sent", cutoff - 1_000L), listOf(sampleDelivery("del-1", "e-old-sent", status = "SENT")))
        // Old pending event -> must be preserved.
        dao.insertFresh(sampleEvent("e-old-pending", cutoff - 1_000L), listOf(sampleDelivery("del-2", "e-old-pending", status = "PENDING")))
        // Recent sent event -> must be preserved.
        dao.insertFresh(sampleEvent("e-recent", cutoff + 1_000L), listOf(sampleDelivery("del-3", "e-recent", status = "SENT")))

        // Watermarks: old updatedAt, old migrated (updatedAt=0), recent updatedAt.
        dao.upsertWatermark(WatermarkEntity("com.a", "k-old", cutoff - 10_000L, 1, "h1", cutoff - 5_000L))
        dao.upsertWatermark(WatermarkEntity("com.a", "k-legacy-old", cutoff - 10_000L, 1, "", 0L))
        dao.upsertWatermark(WatermarkEntity("com.a", "k-recent", cutoff + 10_000L, 1, "h2", cutoff + 10_000L))

        val prunedEvents = dao.pruneOldEvents(cutoff)
        val prunedMarks = dao.pruneOldWatermarks(cutoff)

        assertEquals(1, prunedEvents)
        assertNull(dao.event("e-old-sent"))
        assertTrue(dao.deliveriesFor("e-old-sent").isEmpty())
        assertNotNull(dao.event("e-old-pending"))
        assertNotNull(dao.event("e-recent"))

        assertEquals(2, prunedMarks)
        assertNull(dao.watermark("com.a", "k-old"))
        assertNull(dao.watermark("com.a", "k-legacy-old"))
        assertNotNull(dao.watermark("com.a", "k-recent"))
    }

    @Test
    fun lastRuleMatchesReturnsBulkMaxPostedAtExcludingDead() = runBlocking {
        val dao = db.dao()
        dao.insertFresh(sampleEvent("e1", 10_000L), listOf(sampleDelivery("del1", "e1", ruleId = "r1", status = "SENT")))
        dao.insertFresh(sampleEvent("e2", 20_000L), listOf(sampleDelivery("del2", "e2", ruleId = "r1", status = "DEAD")))
        dao.insertFresh(sampleEvent("e3", 30_000L), listOf(sampleDelivery("del3", "e3", ruleId = "r2", status = "PENDING")))

        assertEquals(10_000L, dao.lastRuleMatch("r1"))
        assertEquals(30_000L, dao.lastRuleMatch("r2"))
        assertNull(dao.lastRuleMatch("r-missing"))

        val bulk = dao.lastRuleMatches().associate { it.ruleId to it.lastPostedAt }
        assertEquals(10_000L, bulk["r1"])
        assertEquals(30_000L, bulk["r2"])
        assertEquals(2, bulk.size)
    }

    @Test
    fun failedCaptureDoesNotAdvanceWatermarkAndRetrySucceeds() = runBlocking {
        settings.setCaptureEnabled(true)
        val dao = db.dao()
        val failEncrypt = AtomicBoolean(true)
        val flakySecrets = object : SecretBox {
            override fun encrypt(plain: ByteArray): ByteArray {
                if (failEncrypt.get()) throw IllegalStateException("keystore unavailable")
                return secrets.encrypt(plain)
            }
            override fun decrypt(cipher: ByteArray): ByteArray = secrets.decrypt(cipher)
        }
        dao.upsertApp(AppSelectionEntity("com.example.chat", "Chat", true, "APP", 1_000L))
        dao.upsertDestination(sampleDest("d1"))
        dao.upsertRule(
            RuleEntity(
                id = "r1",
                name = "All",
                enabled = true,
                priority = 10,
                scopeKind = "app",
                scopePackages = """["com.example.chat"]""",
                matchJson = """{"any":[]}""",
                otpPolicy = "pass",
                maskJson = "[]",
                includeBody = true,
                cooldownSec = 0,
                batchWindowSec = 0,
                destinationId = "d1",
                stopOnMatch = false,
            ),
        )
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val scheduler = DrainScheduler(context).apply { testRunner = {} }
        val pipeline = Pipeline(dao, flakySecrets, settings, scheduler, context.packageName, RecentRing(), json)

        val raw = RawNotification(
            packageName = "com.example.chat",
            appLabel = "Chat",
            sbnKey = "0|com.example.chat|42|null|0",
            postTimeMs = 50_000L,
            isGroupSummary = false,
            category = "msg",
            channelId = "default",
            title = "Alice",
            text = "Hello!",
            bigText = null,
            textLines = emptyList(),
            ticker = null,
            messagingStyle = true,
            messages = listOf(RawMessage(sender = "Alice", text = "Hello!", timeMs = 50_000L)),
        )

        var threw = false
        try {
            pipeline.onPosted(raw)
        } catch (_: IllegalStateException) {
            threw = true
        }
        assertTrue(threw)
        // Watermark must NOT have been committed when capture failed.
        assertNull(dao.watermark("com.example.chat", raw.sbnKey))

        // Recover keystore and re-deliver same notification: must now capture cleanly.
        failEncrypt.set(false)
        pipeline.onPosted(raw)

        val mark = dao.watermark("com.example.chat", raw.sbnKey)
        assertNotNull(mark)
        assertEquals(50_000L, mark!!.lastMessageTime)
        assertEquals(1, dao.due(System.currentTimeMillis() + 1_000L).size)
    }

    @Test
    fun retryEligibilityBlocksExpiredBodyAndPausedOrMissingDestination() {
        val activeDest = sampleDest("d1", enabled = true, pausedReason = null)
        val pausedDest = sampleDest("d1", enabled = true, pausedReason = "auth")
        val disabledDest = sampleDest("d1", enabled = false, pausedReason = null)
        val cipher = secrets.encryptText("hello")

        val expiredEvent = sampleEvent("e1", 1_000L, bodyCipher = null, bodyLen = 10)
        val expiredDelivery = sampleDelivery("del1", "e1", status = "DEAD", bodyCipher = null)
        assertEquals(RetryBlockReason.BODY_EXPIRED, checkRetryEligibility(expiredDelivery, expiredEvent, activeDest))

        // Genuinely empty body (bodyLen == 0) is allowed to retry.
        val emptyBodyEvent = sampleEvent("e2", 1_000L, bodyCipher = null, bodyLen = 0)
        val emptyBodyDelivery = sampleDelivery("del2", "e2", status = "DEAD", bodyCipher = ByteArray(0))
        assertNull(checkRetryEligibility(emptyBodyDelivery, emptyBodyEvent, activeDest))

        // Intact body with active destination is allowed.
        val validEvent = sampleEvent("e3", 1_000L, bodyCipher = cipher, bodyLen = 5)
        val validDelivery = sampleDelivery("del3", "e3", status = "DEAD", bodyCipher = cipher)
        assertNull(checkRetryEligibility(validDelivery, validEvent, activeDest))
        assertEquals(RetryBlockReason.DESTINATION_PAUSED, checkRetryEligibility(validDelivery, validEvent, pausedDest))
        assertEquals(RetryBlockReason.DESTINATION_DISABLED, checkRetryEligibility(validDelivery, validEvent, disabledDest))
        assertEquals(RetryBlockReason.DESTINATION_MISSING, checkRetryEligibility(validDelivery, validEvent, null))
    }

    @Test
    fun saveDestinationAtomicallyReplacesHeadersInSingleTransaction() = runBlocking {
        val dao = db.dao()
        val dest = sampleDest("d1")
        dao.saveDestinationAtomically(
            dest,
            listOf(HeaderEntity("h1", "d1", "Authorization", secrets.encryptText("Bearer old"), true)),
        )
        assertEquals(1, dao.headers("d1").size)

        dao.saveDestinationAtomically(
            dest.copy(name = "Updated"),
            listOf(
                HeaderEntity("h2", "d1", "Authorization", secrets.encryptText("Bearer new"), true),
                HeaderEntity("h3", "d1", "X-Custom", secrets.encryptText("abc"), false),
            ),
        )
        assertEquals("Updated", dao.destination("d1")?.name)
        val headers = dao.headers("d1").associateBy { it.name }
        assertEquals(2, headers.size)
        assertEquals("Bearer new", secrets.decryptText(headers.getValue("Authorization").valueCipher))
        assertEquals("abc", secrets.decryptText(headers.getValue("X-Custom").valueCipher))
    }

    @Test
    fun androidKeystoreSecretBoxCachesKeyAndInvalidatesOnKeyError() {
        val loads = AtomicInteger(0)
        val validKey: SecretKey = SecretKeySpec(ByteArray(32) { (it + 1).toByte() }, "AES")
        val badKey: SecretKey = object : SecretKey {
            override fun getAlgorithm(): String = "AES"
            override fun getFormat(): String = "RAW"
            override fun getEncoded(): ByteArray = ByteArray(7) // invalid AES key length -> triggers InvalidKeyException
        }
        val returnBadOnce = AtomicBoolean(false)
        val box = AndroidKeystoreSecretBox("test.alias") {
            loads.incrementAndGet()
            if (returnBadOnce.getAndSet(false)) badKey else validKey
        }

        // Multiple encrypt/decrypt calls should invoke keyLoader only once.
        val c1 = box.encryptText("one")
        val c2 = box.encryptText("two")
        assertEquals("one", box.decryptText(c1))
        assertEquals("two", box.decryptText(c2))
        assertEquals(1, loads.get())

        // Corrupted ciphertext (AEADBadTagException) must NOT evict the valid cached key.
        val tampered = c1.copyOf().also { it[it.lastIndex] = (it[it.lastIndex].toInt() xor 0xFF).toByte() }
        var badTag = false
        try {
            box.decrypt(tampered)
        } catch (_: AEADBadTagException) {
            badTag = true
        }
        assertTrue(badTag)
        assertEquals("two", box.decryptText(c2))
        assertEquals(1, loads.get())

        // Key error must evict cached bad key so next operation reloads a fresh key.
        val failingLoads = AtomicInteger(0)
        val recoverFirstBad = AtomicBoolean(true)
        val recoveringBox = AndroidKeystoreSecretBox("test.recover") {
            failingLoads.incrementAndGet()
            if (recoverFirstBad.getAndSet(false)) badKey else validKey
        }
        var invalidKey = false
        try {
            recoveringBox.encryptText("trigger")
        } catch (_: InvalidKeyException) {
            invalidKey = true
        }
        assertTrue(invalidKey)
        assertEquals(1, failingLoads.get())

        val recovered = recoveringBox.encryptText("ok")
        assertEquals("ok", recoveringBox.decryptText(recovered))
        assertEquals(2, failingLoads.get())
    }
}
