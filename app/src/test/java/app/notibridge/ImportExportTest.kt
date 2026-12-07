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
}
