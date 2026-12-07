package app.notibridge

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.notibridge.storage.AppDb
import app.notibridge.ui.ImportFailureReason
import app.notibridge.ui.ImportOutcome
import app.notibridge.ui.formatImportOutcome
import app.notibridge.ui.importConfigJson
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ImportExportTest {
    private lateinit var db: AppDb
    private lateinit var context: android.content.Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AppDb::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun exportStringsWarnAboutPlaintextWebhookUrls() {
        val note = context.getString(R.string.settings_export_note)
        val done = context.getString(R.string.settings_export_done)
        assertTrue(note.contains("URL", ignoreCase = true))
        assertTrue(note.contains("plain text", ignoreCase = true))
        assertTrue(done.contains("URL", ignoreCase = true))
    }

    @Test
    fun invalidJsonReturnsStructuredFailureWithErrorFlag() = runBlocking {
        val emptyOutcome = importConfigJson("", db.dao())
        assertEquals(ImportOutcome.Failure(ImportFailureReason.INVALID_FORMAT), emptyOutcome)

        val brokenOutcome = importConfigJson("{not-valid-json", db.dao())
        assertEquals(ImportOutcome.Failure(ImportFailureReason.INVALID_FORMAT), brokenOutcome)

        val (message, isError) = formatImportOutcome(context, brokenOutcome)
        assertTrue(isError)
        assertTrue(message.isNotBlank())
    }

    @Test
    fun validImportReportsCredentialReentryAndMissingDestinationRules() = runBlocking {
        val backup = """
            {
              "version": 1,
              "destinations": [
                {
                  "id": "dest-1",
                  "name": "Primary",
                  "url": "https://example.test/hook",
                  "method": "POST",
                  "enabled": true,
                  "preset": "bearer",
                  "timeoutMs": 15000,
                  "cooldownSec": 0,
                  "hourlyCap": 60
                }
              ],
              "rules": [
                {
                  "id": "rule-ok",
                  "name": "Matched",
                  "destinationId": "dest-1"
                },
                {
                  "id": "rule-orphan",
                  "name": "Orphan",
                  "destinationId": "dest-deleted"
                }
              ],
              "apps": [
                {
                  "packageName": "com.example.chat",
                  "label": "Chat",
                  "enabled": true,
                  "role": "APP"
                }
              ]
            }
        """.trimIndent()

        val outcome = importConfigJson(backup, db.dao())
        assertTrue(outcome is ImportOutcome.Success)
        val success = outcome as ImportOutcome.Success
        assertEquals(1, success.destinations)
        assertEquals(2, success.rules)
        assertEquals(1, success.apps)
        assertTrue(success.needsCredentialReentry)
        assertEquals(1, success.missingDestinationRules)

        val (message, isWarning) = formatImportOutcome(context, success)
        assertTrue(isWarning)
        assertTrue(message.contains("Re-enter", ignoreCase = true))
        assertTrue(message.contains("missing webhook", ignoreCase = true))

        // Clean import with all destinations present sets warning flag false.
        val clean = ImportOutcome.Success(1, 1, 1, needsCredentialReentry = true, missingDestinationRules = 0)
        val (cleanMessage, cleanWarning) = formatImportOutcome(context, clean)
        assertFalse(cleanWarning)
        assertTrue(cleanMessage.contains("Re-enter", ignoreCase = true))
    }

    @Test
    fun importMergesSameUrlWebhookPreservingHeadersAndHmacAndRemapsDifferentUrl() = runBlocking {
        val dao = db.dao()
        val secrets = app.notibridge.storage.SoftwareSecretBox()
        val existingHmac = secrets.encryptText("hmac-secret-1")
        val existingAuth = secrets.encryptText("Bearer auth-secret-1")
        dao.saveDestinationAtomically(
            app.notibridge.storage.DestinationEntity(
                id = "dest-same",
                name = "Old Name",
                url = "https://example.test/same",
                method = "POST",
                enabled = true,
                preset = "bearer",
                timeoutMs = 15_000,
                hmacEnabled = true,
                hmacSecretCipher = existingHmac,
                pausedReason = null,
                cooldownSec = 0,
                hourlyCap = 60,
                template = null,
            ),
            listOf(app.notibridge.storage.HeaderEntity("h-1", "dest-same", "Authorization", existingAuth, true)),
        )
        dao.saveDestinationAtomically(
            app.notibridge.storage.DestinationEntity(
                id = "dest-collide",
                name = "Existing Collide",
                url = "https://example.test/existing",
                method = "POST",
                enabled = true,
                preset = "bearer",
                timeoutMs = 15_000,
                hmacEnabled = true,
                hmacSecretCipher = existingHmac,
                pausedReason = null,
                cooldownSec = 0,
                hourlyCap = 60,
                template = null,
            ),
            listOf(app.notibridge.storage.HeaderEntity("h-2", "dest-collide", "Authorization", existingAuth, true)),
        )

        val backup = """
            {
              "version": 1,
              "destinations": [
                {
                  "id": "dest-same",
                  "name": "Renamed Same",
                  "url": "https://example.test/same",
                  "method": "POST",
                  "enabled": true,
                  "preset": "bearer",
                  "timeoutMs": 10000,
                  "cooldownSec": 5,
                  "hourlyCap": 30
                },
                {
                  "id": "dest-collide",
                  "name": "Imported Other",
                  "url": "https://example.test/different",
                  "method": "POST",
                  "enabled": true,
                  "preset": "bearer",
                  "timeoutMs": 15000,
                  "cooldownSec": 0,
                  "hourlyCap": 60
                }
              ],
              "rules": [
                {
                  "id": "rule-remapped",
                  "name": "Remapped",
                  "destinationId": "dest-collide"
                }
              ],
              "apps": []
            }
        """.trimIndent()

        val outcome = importConfigJson(backup, dao)
        assertTrue(outcome is ImportOutcome.Success)
        val success = outcome as ImportOutcome.Success
        assertEquals(0, success.missingDestinationRules)
        assertTrue(success.needsCredentialReentry)

        // Same ID + same URL: metadata updated, headers + HMAC preserved!
        val merged = dao.destination("dest-same")!!
        assertEquals("Renamed Same", merged.name)
        assertTrue(merged.hmacEnabled)
        assertEquals("hmac-secret-1", secrets.decryptText(merged.hmacSecretCipher!!))
        assertEquals(1, dao.headers("dest-same").size)
        assertEquals("Bearer auth-secret-1", secrets.decryptText(dao.headers("dest-same").single().valueCipher))

        // Same ID + different URL: existing webhook untouched, imported webhook got fresh ID and rule remapped!
        val untouched = dao.destination("dest-collide")!!
        assertEquals("https://example.test/existing", untouched.url)
        assertEquals(1, dao.headers("dest-collide").size)
        assertTrue(untouched.hmacEnabled)

        val allDests = dao.destinations()
        assertEquals(3, allDests.size)
        val importedOther = allDests.single { it.url == "https://example.test/different" }
        assertEquals(importedOther.id, dao.rule("rule-remapped")!!.destinationId)
    }

    @Test
    fun importRejectsUnsafeOrUnsupportedRegexWithoutPartialWrite() = runBlocking {
        val dao = db.dao()
        val badRegexBackup = """
            {
              "version": 1,
              "destinations": [
                {
                  "id": "dest-atomic",
                  "name": "Should Not Persist",
                  "url": "https://example.test/atomic",
                  "method": "POST",
                  "enabled": true,
                  "preset": "bearer",
                  "timeoutMs": 15000,
                  "cooldownSec": 0,
                  "hourlyCap": 60
                }
              ],
              "rules": [
                {
                  "id": "rule-bad-mask",
                  "name": "Bad Mask",
                  "destinationId": "dest-atomic",
                  "masks": [{"regex": "(?=secret)\\w+", "replace": "[X]"}]
                }
              ],
              "apps": []
            }
        """.trimIndent()

        val outcome = importConfigJson(badRegexBackup, dao)
        assertEquals(ImportOutcome.Failure(ImportFailureReason.UNSUPPORTED_REGEX), outcome)
        // Zero partial writes to destinations or rules!
        assertTrue(dao.destinations().isEmpty())
        assertTrue(dao.rules().isEmpty())
    }

    @Test
    fun importRejectsNonHttpsOrInvalidWebhookUrlWithoutPartialWrite() = runBlocking {
        val dao = db.dao()
        val httpUrlBackup = """
            {
              "version": 1,
              "destinations": [
                {
                  "id": "dest-http",
                  "name": "Insecure",
                  "url": "http://example.test/hook",
                  "method": "POST",
                  "enabled": true,
                  "preset": "bearer",
                  "timeoutMs": 15000,
                  "cooldownSec": 0,
                  "hourlyCap": 60
                }
              ],
              "rules": [],
              "apps": []
            }
        """.trimIndent()
        val invalidHostBackup = """
            {
              "version": 1,
              "destinations": [
                {
                  "id": "dest-bad",
                  "name": "No Host",
                  "url": "https://",
                  "method": "POST",
                  "enabled": true,
                  "preset": "bearer",
                  "timeoutMs": 15000,
                  "cooldownSec": 0,
                  "hourlyCap": 60
                }
              ],
              "rules": [],
              "apps": []
            }
        """.trimIndent()

        assertEquals(ImportOutcome.Failure(ImportFailureReason.INVALID_URL), importConfigJson(httpUrlBackup, dao))
        assertEquals(ImportOutcome.Failure(ImportFailureReason.INVALID_URL), importConfigJson(invalidHostBackup, dao))
        assertTrue(dao.destinations().isEmpty())
        val (msg, isError) = formatImportOutcome(context, ImportOutcome.Failure(ImportFailureReason.INVALID_URL))
        assertTrue(isError)
        assertTrue(msg.contains("HTTPS", ignoreCase = true))
    }
}
