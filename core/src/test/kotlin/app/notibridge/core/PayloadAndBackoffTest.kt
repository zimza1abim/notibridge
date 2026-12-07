package app.notibridge.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneOffset

class PayloadAndBackoffTest {
    private val input = PayloadInput(
        eventId = "01JH8Y2K6Q5V3R7M0N4XB9T1ZC",
        kind = EventKind.SMS,
        packageName = "configured.messaging",
        appLabel = "Messages",
        category = "msg",
        conversationKey = "0|configured.messaging|1|null|10",
        sender = "Mom",
        title = "Mom",
        body = "See you at 7 today",
        bodyTruncated = false,
        postedAtMs = 1_796_637_731_000,
        capturedAtMs = 1_796_637_731_180,
        sentAtMs = 1_796_637_731_420,
        attempt = 1,
        otpDetected = false,
        masked = false,
        contentHiddenByOs = false,
        ruleId = "r_01",
        ruleName = "All messages",
        deviceName = "S24U",
        appVersion = "0.1.0",
        androidSdk = 36,
        zone = ZoneOffset.ofHours(9),
    )

    @Test
    fun payloadCarriesStableFieldsAndIdempotencyId() {
        val bytes = PayloadBuilder.build(input)
        val json = Json.parseToJsonElement(bytes.toString(Charsets.UTF_8)).jsonObject
        assertEquals("notibridge/1", json["schema"]!!.jsonPrimitive.content)
        assertEquals(input.eventId, json["event_id"]!!.jsonPrimitive.content)
        assertEquals("sms", json["kind"]!!.jsonPrimitive.content)
        assertEquals("See you at 7 today", json["body"]!!.jsonPrimitive.content)
        assertEquals(false, json["body_truncated"]!!.jsonPrimitive.boolean)
        assertTrue(json["posted_at"]!!.jsonPrimitive.content.endsWith("+09:00"))
        assertEquals(input.postedAtMs, json["posted_at_ms"]!!.jsonPrimitive.long)
        assertEquals(false, json["flags"]!!.jsonObject["delayed"]!!.jsonPrimitive.boolean)
        assertEquals("r_01", json["rule"]!!.jsonObject["id"]!!.jsonPrimitive.content)
        assertEquals("S24U", json["device"]!!.jsonObject["name"]!!.jsonPrimitive.content)
    }

    @Test
    fun delayedFlagWhenSendIsOverAMinuteLate() {
        val late = PayloadBuilder.build(input.copy(sentAtMs = input.postedAtMs + 61_000))
        val json = Json.parseToJsonElement(late.toString(Charsets.UTF_8)).jsonObject
        assertEquals(true, json["flags"]!!.jsonObject["delayed"]!!.jsonPrimitive.boolean)
    }

    @Test
    fun hmacMatchesOpensslAndCoversTheBodyBytes() {
        val body = PayloadBuilder.build(input)
        val secret = "test-secret"
        val timestamp = 1_796_637_731L
        val signed = Signer.sign(secret, timestamp, body)
        val openssl = opensslHmac(secret, timestamp, body)
        assertEquals(openssl, signed)
        assertTrue(signed.startsWith("v1="))
        val flipped = body.copyOf()
        flipped[0] = (flipped[0].toInt() xor 0x01).toByte()
        assertNotEquals(signed, Signer.sign(secret, timestamp, flipped))
    }

    @Test
    fun templateEscapesQuotesNewlinesEmojiAndControls() {
        val raw = "quote\"line\nbreak\ttab\u0001and 😊"
        val rendered = TemplateRenderer.render(
            template = """{"body":"{{event.body}}","name":"{{ rule.name }}"}""",
            values = mapOf("event.body" to raw, "rule.name" to "message"),
            jsonEscape = true,
        )
        assertTrue(TemplateRenderer.jsonWellFormed(rendered))
        val json = Json.parseToJsonElement(rendered).jsonObject
        assertEquals(raw, json["body"]!!.jsonPrimitive.content)
        assertEquals("message", json["name"]!!.jsonPrimitive.content)
    }

    @Test
    fun backoffScheduleMatchesTheTable() {
        val expected = listOf(10L, 30L, 120L, 600L, 1_800L, 3_600L, 10_800L, 21_600L)
        expected.forEachIndexed { index, seconds ->
            val delay = Backoff.delayAfterFailure(failedAttempt = index + 1, retryAfterMs = null, jitterUnit = 0.5)
            assertEquals(seconds * 1_000L, delay)
        }
        assertEquals(null, Backoff.delayAfterFailure(9, null, 0.5))
    }

    @Test
    fun jitterStaysInsideTwentyPercent() {
        val base = 10_000L
        assertEquals(8_000L, Backoff.jitter(base, 0.0))
        assertEquals(12_000L, Backoff.jitter(base, 1.0))
        assertEquals(10_000L, Backoff.jitter(base, 0.5))
    }

    @Test
    fun retryAfterUsesTheLargerWait() {
        val delay = Backoff.delayAfterFailure(failedAttempt = 1, retryAfterMs = 25_000, jitterUnit = 0.5)
        assertEquals(25_000L, delay)
        val tableWins = Backoff.delayAfterFailure(failedAttempt = 3, retryAfterMs = 1_000, jitterUnit = 0.5)
        assertEquals(120_000L, tableWins)
    }

    @Test
    fun httpClassifiesRetryDeadAndPause() {
        assertEquals(SendOutcome.SENT, Backoff.classify(AttemptResult(httpCode = 200)))
        assertEquals(SendOutcome.SENT, Backoff.classify(AttemptResult(httpCode = 204)))
        assertEquals(SendOutcome.RETRY, Backoff.classify(AttemptResult(httpCode = 500)))
        assertEquals(SendOutcome.RETRY, Backoff.classify(AttemptResult(httpCode = 408)))
        assertEquals(SendOutcome.RETRY, Backoff.classify(AttemptResult(httpCode = 429)))
        assertEquals(SendOutcome.RETRY, Backoff.classify(AttemptResult(networkError = true)))
        assertEquals(SendOutcome.DEAD, Backoff.classify(AttemptResult(httpCode = 400)))
        assertEquals(SendOutcome.DEAD, Backoff.classify(AttemptResult(httpCode = 404)))
        assertEquals(SendOutcome.DEAD, Backoff.classify(AttemptResult(httpCode = 410)))
        assertEquals(SendOutcome.AUTH_PAUSE, Backoff.classify(AttemptResult(httpCode = 401)))
        assertEquals(SendOutcome.AUTH_PAUSE, Backoff.classify(AttemptResult(httpCode = 403)))
    }

    @Test
    fun twentyFourHourBudgetKillsAgedDeliveries() {
        val posted = 0L
        assertFalse(Backoff.agedOut(posted, Backoff.MAX_AGE_MS - 1))
        assertTrue(Backoff.agedOut(posted, Backoff.MAX_AGE_MS))
        val almost = Backoff.MAX_AGE_MS - 5_000
        assertTrue(Backoff.delayExceedsBudget(posted, almost, delayMs = 10_000))
    }

    @Test
    fun hourlyCapAndCooldownHoldTheNextSend() {
        val now = 10_000_000L
        val cooling = DestinationLimits.decide(
            nowMs = now,
            recentSentAt = listOf(now - 1_000),
            cooldownSec = 30,
            lastSentAtMs = now - 1_000,
            hourlyCap = 60,
        )
        assertFalse(cooling.send)
        assertEquals(now - 1_000 + 30_000, cooling.retryAtMs)

        val sent = (0 until 60).map { now - 1_000 }
        val capped = DestinationLimits.decide(now, sent, cooldownSec = 0, lastSentAtMs = null, hourlyCap = 60)
        assertFalse(capped.send)
        assertTrue(SummaryPlanner.shouldEmit(overCapCount = 3, summaryAlreadySent = false))
        assertFalse(SummaryPlanner.shouldEmit(overCapCount = 3, summaryAlreadySent = true))
    }

    private fun opensslHmac(secret: String, timestampSec: Long, body: ByteArray): String {
        val process = ProcessBuilder("openssl", "dgst", "-sha256", "-hmac", secret)
            .redirectErrorStream(true)
            .start()
        process.outputStream.use { stream ->
            stream.write("$timestampSec.".toByteArray(Charsets.UTF_8))
            stream.write(body)
        }
        val output = process.inputStream.readBytes().toString(Charsets.UTF_8).trim()
        val code = process.waitFor()
        assertEquals(output, 0, code)
        val hex = output.substringAfter("=").trim().lowercase()
        assertTrue("openssl output: $output", hex.matches(Regex("[0-9a-f]{64}")))
        return "v1=$hex"
    }
}
