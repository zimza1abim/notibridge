package app.notibridge

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.notibridge.core.Condition
import app.notibridge.core.CoreJson
import app.notibridge.core.Field
import app.notibridge.core.MaskRule
import app.notibridge.core.MatchExpr
import app.notibridge.core.Op
import app.notibridge.core.RawNotification
import app.notibridge.delivery.DrainScheduler
import app.notibridge.pipeline.Pipeline
import app.notibridge.pipeline.RecentRing
import app.notibridge.storage.AppDb
import app.notibridge.storage.AppSelectionEntity
import app.notibridge.storage.DeliveryEntity
import app.notibridge.storage.DestinationEntity
import app.notibridge.storage.EventEntity
import app.notibridge.storage.RuleEntity
import app.notibridge.storage.SettingsStore
import app.notibridge.storage.SoftwareSecretBox
import app.notibridge.ui.HeaderDraft
import app.notibridge.ui.decodeHeaderDrafts
import app.notibridge.ui.decodeRuleGroups
import app.notibridge.ui.decodeRuleMasks
import app.notibridge.ui.encodeHeaderDrafts
import app.notibridge.ui.encodeRuleGroups
import app.notibridge.ui.encodeRuleMasks
import app.notibridge.ui.hasEnabledAppsWithoutActiveRules
import app.notibridge.ui.hasMissingWebhook
import app.notibridge.ui.saveDestination
import app.notibridge.ui.sealedTextSaver
import androidx.compose.runtime.saveable.SaverScope
import app.notibridge.ui.validateRuleRegexes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = TestApp::class, sdk = [34])
class UiStateAndCleanupTest {
    private lateinit var app: TestApp
    private lateinit var db: AppDb
    private lateinit var testScope: CoroutineScope
    private lateinit var settings: SettingsStore
    private val secrets = SoftwareSecretBox()

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(app, AppDb::class.java)
            .allowMainThreadQueries()
            .build()
        testScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        settings = SettingsStore(app, testScope)
    }

    @After
    fun tearDown() {
        testScope.cancel()
        db.close()
    }

    @Test
    fun rotationStateSaversPreserveRuleConditionsMasksAndWebhookHeaders() = runBlocking {
        // 1. Rule conditions and masks survive save/restore (simulated configuration change).
        val originalGroups = listOf(
            listOf(
                Condition(Field.BODY, Op.REGEX, "order #\\d+"),
                Condition(Field.SENDER, Op.CONTAINS, "Shop"),
            ),
            listOf(
                Condition(Field.TITLE, Op.STARTS, "[VIP]"),
            ),
        )
        val originalMasks = listOf(
            MaskRule("\\d{4}-\\d{4}", "[CARD]"),
            MaskRule("secret-\\w+", "[MASKED]"),
        )
        val restoredGroups = decodeRuleGroups(encodeRuleGroups(originalGroups))
        val restoredMasks = decodeRuleMasks(encodeRuleMasks(originalMasks))
        assertEquals(originalGroups, restoredGroups)
        assertEquals(originalMasks, restoredMasks)

        // 2. Webhook secret header keepCipher + custom headers survive save/restore and persist intact.
        val authCipher = app.container.secrets.encryptText("Bearer keep-me-secret")
        val originalHeaders = listOf(
            HeaderDraft("h-auth", "Authorization", "", secret = true, keepCipher = authCipher),
            HeaderDraft("h-custom", "X-Team", "ops", secret = false, keepCipher = null),
        )
        val restoredHeaders = decodeHeaderDrafts(encodeHeaderDrafts(originalHeaders))
        assertEquals(2, restoredHeaders.size)
        assertEquals("Authorization", restoredHeaders[0].name)
        assertArrayEquals(authCipher, restoredHeaders[0].keepCipher)
        assertEquals("X-Team", restoredHeaders[1].name)
        assertEquals("ops", restoredHeaders[1].value)

        // Saving after simulated rotation must keep both Authorization ciphertext and custom header.
        val savedId = saveDestination(
            app = app,
            id = "dest-rot",
            name = "Prod Hook",
            url = "https://example.test/hook",
            method = "POST",
            enabled = true,
            mode = "bearer",
            headerName = "X-Api-Key",
            grokKey = "",
            hmacOn = false,
            hmacSecret = "",
            hmacStored = false,
            cooldown = "0",
            cap = "60",
            timeout = "15000",
            template = "",
            headers = restoredHeaders,
            paused = null,
        )
        val persisted = app.container.db.dao().headers(savedId).associateBy { it.name }
        assertEquals(2, persisted.size)
        assertEquals("Bearer keep-me-secret", app.container.secrets.decryptText(persisted.getValue("Authorization").valueCipher))
        assertEquals("ops", app.container.secrets.decryptText(persisted.getValue("X-Team").valueCipher))
    }

    @Test
    fun headerDraftsSaverNeverPersistsPlaintextSecretHeaderValue() {
        val authCipher = app.container.secrets.encryptText("stored-cipher-secret")
        val headers = listOf(
            HeaderDraft("h-sec-1", "X-Api-Key", "unsaved-plaintext-token", secret = true, keepCipher = null),
            HeaderDraft("h-sec-2", "Authorization", "typed-override-secret", secret = true, keepCipher = authCipher),
            HeaderDraft("h-pub", "X-Env", "prod", secret = false, keepCipher = null),
        )
        val encoded = encodeHeaderDrafts(headers)
        assertFalse("Secret header plaintext must not appear in saved state", encoded.contains("unsaved-plaintext-token"))
        assertFalse("Secret header plaintext must not appear in saved state", encoded.contains("typed-override-secret"))
        assertTrue(encoded.contains("prod"))

        val restored = decodeHeaderDrafts(encoded)
        assertEquals(3, restored.size)
        assertEquals("", restored[0].value)
        assertNull(restored[0].keepCipher)
        assertEquals("", restored[1].value)
        assertArrayEquals(authCipher, restored[1].keepCipher)
        assertEquals("prod", restored[2].value)
    }

    @Test
    fun typedSecretsSurviveRotationAsCipherAndSaveTheTypedValue() = runBlocking {
        val secrets = app.container.secrets
        val headers = listOf(
            HeaderDraft("h-typed", "X-Api-Key", "typed-before-rotation", secret = true, keepCipher = null),
        )
        val encoded = encodeHeaderDrafts(headers) { value -> secrets.encryptText(value) }
        assertFalse(encoded.contains("typed-before-rotation"))
        val restored = decodeHeaderDrafts(encoded)
        assertEquals("", restored[0].value)
        assertEquals("typed-before-rotation", secrets.decryptText(restored[0].keepCipher!!))

        val textSaver = sealedTextSaver(secrets)
        val savedKey = with(textSaver) { SaverScope { true }.save("hmac-typed-secret") }!!
        assertFalse(savedKey.contains("hmac-typed-secret"))
        assertEquals("hmac-typed-secret", textSaver.restore(savedKey))
        assertEquals("", with(textSaver) { SaverScope { true }.save("") })
    }

    @Test
    fun deletingWebhookDetachesRulesClearsQueueAndPreventsDeadDeliveries() = runBlocking {
        val dao = db.dao()
        settings.setCaptureEnabled(true)
        dao.upsertApp(AppSelectionEntity("com.example.chat", "Chat", true, "APP", 1_000L))
        dao.upsertDestination(dest("dest-del"))
        dao.upsertRule(rule("rule-del", destinationId = "dest-del", enabled = true))

        // Insert a pending delivery for the webhook about to be deleted.
        val ev = EventEntity(
            id = "ev-1",
            kind = "app_notification",
            packageName = "com.example.chat",
            appLabel = "Chat",
            sbnKey = "k-1",
            conversationKey = "k-1",
            category = "msg",
            channelId = "ch",
            sender = "Alice",
            title = "Alice",
            bodyCipher = secrets.encryptText("hi"),
            bodyLen = 2,
            postedAt = 1_000L,
            capturedAt = 1_000L,
            dedupeKey = "dk-1",
            otpDetected = false,
            masked = false,
            hiddenByOs = false,
            truncated = false,
            filterReason = null,
        )
        val del = DeliveryEntity(
            id = "del-1",
            eventId = "ev-1",
            ruleId = "rule-del",
            destinationId = "dest-del",
            status = "PENDING",
            attemptCount = 0,
            nextAttemptAt = 1_000L,
            lastHttpCode = null,
            lastErrorClass = null,
            createdAt = 1_000L,
            updatedAt = 1_000L,
            ignoreAge = false,
        )
        dao.insertFresh(ev, listOf(del))

        assertEquals(1, dao.countRulesForDestination("dest-del"))
        val affected = dao.deleteDestinationAndDetachRules("dest-del")
        assertEquals(1, affected)

        // Rule stays enabled with destinationId detached so re-adding a webhook resumes delivery; pending delivery cleared.
        val afterRule = dao.rule("rule-del")!!
        assertTrue(afterRule.enabled)
        assertEquals("", afterRule.destinationId)
        assertTrue(dao.deliveriesFor("ev-1").isEmpty())
        assertTrue(hasMissingWebhook(listOf(afterRule), dao.destinations()))

        // Subsequent notification while no webhook exists must NOT produce any delivery or DEAD row.
        val scheduler = DrainScheduler(app).apply { testRunner = {} }
        val pipeline = Pipeline(dao, secrets, settings, scheduler, app.packageName, RecentRing(), CoreJson)
        pipeline.onPosted(
            RawNotification(
                packageName = "com.example.chat",
                appLabel = "Chat",
                sbnKey = "k-2",
                postTimeMs = 2_000L,
                isGroupSummary = false,
                category = "msg",
                channelId = "ch",
                title = "Bob",
                text = "new message",
                bigText = null,
                textLines = null,
                ticker = null,
                messages = null,
                messagingStyle = false,
            ),
        )
        assertTrue(dao.due(10_000L).isEmpty())
    }

    @Test
    fun hasEnabledAppsWithoutActiveRulesWarnsOnlyWhenAppsEnabledAndZeroRulesActive() {
        val enabledApp = AppSelectionEntity("com.example.a", "A", enabled = true, role = "APP", addedAt = 1L)
        val disabledApp = AppSelectionEntity("com.example.b", "B", enabled = false, role = "APP", addedAt = 1L)
        val enabledRule = rule("r-on", destinationId = "d1", enabled = true)
        val disabledRule = rule("r-off", destinationId = "d1", enabled = false)

        assertTrue(hasEnabledAppsWithoutActiveRules(listOf(enabledApp), emptyList()))
        assertTrue(hasEnabledAppsWithoutActiveRules(listOf(enabledApp), listOf(disabledRule)))
        assertFalse(hasEnabledAppsWithoutActiveRules(listOf(disabledApp), listOf(disabledRule)))
        assertFalse(hasEnabledAppsWithoutActiveRules(listOf(enabledApp), listOf(enabledRule)))
    }

    @Test
    fun hasMissingWebhookDetectsPartialOrphanRule() {
        val destA = dest("dest-a")
        val okRule = rule("r-ok", destinationId = "dest-a", enabled = true)
        val orphanRule = rule("r-orphan", destinationId = "dest-deleted", enabled = true)
        val disabledOrphan = rule("r-disabled", destinationId = "dest-deleted", enabled = false)

        // 1 healthy + 1 orphan active rule -> must warn!
        assertTrue(hasMissingWebhook(listOf(okRule, orphanRule), listOf(destA)))
        // 1 healthy + 1 disabled orphan -> no warning.
        assertFalse(hasMissingWebhook(listOf(okRule, disabledOrphan), listOf(destA)))
    }

    @Test
    fun validateRuleRegexesChecksBothConditionsAndMasks() {
        val validGroups = listOf(listOf(Condition(Field.BODY, Op.REGEX, "delivery|parcel")))
        val validMasks = listOf(MaskRule("\\d{4}", "[MASK]"))
        assertNull(validateRuleRegexes(validGroups, validMasks))

        // Invalid / unsafe masking regexes must be rejected.
        assertEquals("nested_quantifier", validateRuleRegexes(validGroups, listOf(MaskRule("(a+)+$", "X"))))
        assertEquals("unsupported_syntax", validateRuleRegexes(validGroups, listOf(MaskRule("(?=secret)\\w+", "X"))))
        assertEquals("syntax", validateRuleRegexes(validGroups, listOf(MaskRule("(", "X"))))

        // Unsupported lookaround in condition regex must also be rejected with explicit code.
        val lookaroundGroups = listOf(listOf(Condition(Field.BODY, Op.REGEX, "(?!ad).*")))
        assertEquals("unsupported_syntax", validateRuleRegexes(lookaroundGroups, emptyList()))
    }

    private fun dest(id: String) = DestinationEntity(
        id = id,
        name = "Hook $id",
        url = "https://example.test/$id",
        method = "POST",
        enabled = true,
        preset = "bearer",
        timeoutMs = 5_000,
        hmacEnabled = false,
        hmacSecretCipher = null,
        pausedReason = null,
        cooldownSec = 0,
        hourlyCap = 60,
        template = null,
    )

    private fun rule(id: String, destinationId: String, enabled: Boolean) = RuleEntity(
        id = id,
        name = "Rule $id",
        enabled = enabled,
        priority = 10,
        scopeKind = "app",
        scopePackages = """["com.example.chat"]""",
        matchJson = CoreJson.encodeToString(MatchExpr.serializer(), MatchExpr()),
        otpPolicy = "mask",
        maskJson = "[]",
        includeBody = true,
        cooldownSec = 0,
        batchWindowSec = 0,
        destinationId = destinationId,
        stopOnMatch = false,
    )
}
