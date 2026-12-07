package app.notibridge

import app.notibridge.delivery.WebhookClient
import app.notibridge.delivery.WebhookRequests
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
import org.junit.Test

class WebhookClientTest {
    private val server = MockWebServer()
    private val client: OkHttpClient

    init {
        val held = HeldCertificate.Builder()
            .commonName("localhost")
            .addSubjectAlternativeName("localhost")
            .build()
        val serverCerts = HandshakeCertificates.Builder().heldCertificate(held).build()
        val clientCerts = HandshakeCertificates.Builder().addTrustedCertificate(held.certificate).build()
        server.useHttps(serverCerts.sslSocketFactory(), false)
        server.start()
        client = OkHttpClient.Builder()
            .sslSocketFactory(clientCerts.sslSocketFactory(), clientCerts.trustManager)
            .build()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun sendsStoredHeadersAndJsonBodyWithoutRewritingThem() {
        server.enqueue(MockResponse().setResponseCode(200).setBody("{\"ok\":true}"))
        val url = "  ${server.url("/hook")} \n"
        val body = """{"schema":"notibridge/1","hello":"world"}""".toByteArray()
        val headers = WebhookRequests.jsonHeaders(
            key = null,
            stored = mapOf(
                "Authorization" to "Bearer secret",
                "X-Api-Key" to "plain-key",
                "X-Automation-Key" to "automation",
            ),
            eventId = "01HABC",
            timestampSec = 10L,
        )
        val wire = WebhookClient { client }.send(url, "POST", body, headers, 5_000)
        assertEquals(200, wire.attempt.httpCode)
        val recorded = server.takeRequest()
        assertEquals("Bearer secret", recorded.getHeader("Authorization"))
        assertEquals("plain-key", recorded.getHeader("X-Api-Key"))
        assertEquals("automation", recorded.getHeader("X-Automation-Key"))
        assertEquals("application/json", recorded.getHeader("Content-Type"))
        assertEquals("01HABC", recorded.getHeader("Idempotency-Key"))
        assertEquals(body.decodeToString(), recorded.body.readUtf8())
        assertTrue(recorded.requestUrl.toString().startsWith("https://"))
        assertTrue(recorded.path!!.startsWith("/hook"))
    }

    @Test
    fun bearerChoiceBuildsAuthorizationOnly() {
        val headers = WebhookRequests.jsonHeaders(
            key = " Bearer secret \n",
            stored = mapOf("X-Custom" to "keep"),
        )
        assertEquals("Bearer secret", headers["Authorization"])
        assertEquals("keep", headers["X-Custom"])
        assertEquals("application/json", headers["Content-Type"])
        assertFalse(headers.containsKey("X-Automation-Key"))
    }

    @Test
    fun normalizeStripsWhitespaceAndOptionalBearerPrefix() {
        assertEquals(
            "https://api2.cursor.sh/automations/webhook/abc",
            WebhookRequests.normalizeUrl("  https://api2.cursor.sh/automations/webhook/abc \n"),
        )
        assertEquals("secret", WebhookRequests.normalizeKey(" Bearer secret \r\n"))
        assertEquals("secret", WebhookRequests.normalizeKey("Authorization: Bearer secret"))
        assertNull(WebhookRequests.authorizationValue("  \n "))
        assertEquals("Bearer secret", WebhookRequests.authorizationValue("secret"))
    }

    @Test
    fun describeMapsStatusToPlainWords() {
        assertTrue(WebhookRequests.describe(200, null, "{\"ok\":true}").startsWith("Success"))
        assertTrue(WebhookRequests.describe(401, "http", "Invalid API key").startsWith("Key does not match"))
        assertTrue(WebhookRequests.describe(404, "http", "missing").startsWith("Address was not found"))
        assertEquals("Network is unavailable", WebhookRequests.describe(null, "network", null))
        assertTrue(WebhookRequests.describe(400, "config", null).startsWith("Address is invalid"))
    }

    @Test
    fun invalidUrlAndInvalidHeadersReturnConfigErrorWithoutThrowing() {
        val sender = WebhookClient { client }
        val body = """{"hello":"world"}""".toByteArray()

        val hostless = sender.send("https://", "POST", body, emptyMap(), 5_000)
        assertEquals(400, hostless.attempt.httpCode)
        assertEquals("config", hostless.errorClass)

        val badHeaderName = sender.send(
            server.url("/hook").toString(),
            "POST",
            body,
            mapOf("Bad Header:Name" to "value"),
            5_000,
        )
        assertEquals(400, badHeaderName.attempt.httpCode)
        assertEquals("config", badHeaderName.errorClass)

        val nonAsciiValue = sender.send(
            server.url("/hook").toString(),
            "POST",
            body,
            mapOf("X-Api-Key" to "한글키값"),
            5_000,
        )
        assertEquals(400, nonAsciiValue.attempt.httpCode)
        assertEquals("config", nonAsciiValue.errorClass)
    }

    @Test
    fun validationHelpersRejectMalformedUrlsAndHeaders() {
        assertNull(WebhookRequests.parseHttpsUrl("https://"))
        assertNull(WebhookRequests.parseHttpsUrl("http://example.com/hook"))
        assertFalse(WebhookRequests.isValidHeaderName("X Key"))
        assertFalse(WebhookRequests.isValidHeaderName("X:Key"))
        assertFalse(WebhookRequests.isValidHeader("X-Key", "한글"))
        assertTrue(WebhookRequests.isValidHeader("X-Key", "ascii-token_123"))
    }

    @Test
    fun testConnectionResultClassifiesWithoutEnglishPrefixMatching() {
        assertTrue(app.notibridge.ui.TestConnectionResult.fromResponse(200, null, "{}") is app.notibridge.ui.TestConnectionResult.Success)
        assertTrue(app.notibridge.ui.TestConnectionResult.fromResponse(204, null, null) is app.notibridge.ui.TestConnectionResult.Success)
        assertTrue(app.notibridge.ui.TestConnectionResult.fromResponse(401, "http", "denied") is app.notibridge.ui.TestConnectionResult.Failure)
        assertTrue(app.notibridge.ui.TestConnectionResult.fromResponse(400, "config", null) is app.notibridge.ui.TestConnectionResult.Failure)
        assertTrue(app.notibridge.ui.TestConnectionResult.fromResponse(null, "network", null) is app.notibridge.ui.TestConnectionResult.Failure)
    }
}
