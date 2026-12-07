package app.notibridge.core

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

@Serializable
data class WebhookPayload(
    val schema: String = "notibridge/1",
    @SerialName("event_id") val eventId: String,
    val kind: String,
    val source: PayloadSource,
    val sender: String,
    val title: String,
    val body: String,
    @SerialName("body_truncated") val bodyTruncated: Boolean,
    @SerialName("posted_at") val postedAt: String,
    @SerialName("posted_at_ms") val postedAtMs: Long,
    @SerialName("captured_at_ms") val capturedAtMs: Long,
    @SerialName("sent_at_ms") val sentAtMs: Long,
    val attempt: Int,
    val flags: PayloadFlags,
    val rule: PayloadRule,
    val device: PayloadDevice,
)

@Serializable
data class PayloadSource(
    @SerialName("package") val packageName: String,
    @SerialName("app_label") val appLabel: String,
    val category: String,
    @SerialName("conversation_key") val conversationKey: String,
)

@Serializable
data class PayloadFlags(
    @SerialName("otp_detected") val otpDetected: Boolean,
    val masked: Boolean,
    @SerialName("content_hidden_by_os") val contentHiddenByOs: Boolean,
    val delayed: Boolean,
)

@Serializable
data class PayloadRule(
    val id: String,
    val name: String,
)

@Serializable
data class PayloadDevice(
    val name: String,
    @SerialName("app_version") val appVersion: String,
    @SerialName("android_sdk") val androidSdk: Int,
)

data class PayloadInput(
    val eventId: String,
    val kind: EventKind,
    val packageName: String,
    val appLabel: String,
    val category: String,
    val conversationKey: String,
    val sender: String,
    val title: String,
    val body: String,
    val bodyTruncated: Boolean,
    val postedAtMs: Long,
    val capturedAtMs: Long,
    val sentAtMs: Long,
    val attempt: Int,
    val otpDetected: Boolean,
    val masked: Boolean,
    val contentHiddenByOs: Boolean,
    val ruleId: String,
    val ruleName: String,
    val deviceName: String,
    val appVersion: String,
    val androidSdk: Int,
    val zone: ZoneId = ZoneId.systemDefault(),
)

object PayloadBuilder {
    private val iso: DateTimeFormatter = DateTimeFormatter.ISO_OFFSET_DATE_TIME

    fun build(input: PayloadInput): ByteArray {
        val delayed = input.sentAtMs - input.postedAtMs > 60_000L
        val payload = WebhookPayload(
            eventId = input.eventId,
            kind = when (input.kind) {
                EventKind.SMS -> "sms"
                EventKind.RCS -> "rcs"
                EventKind.APP -> "app_notification"
            },
            source = PayloadSource(
                packageName = input.packageName,
                appLabel = input.appLabel,
                category = input.category,
                conversationKey = input.conversationKey,
            ),
            sender = input.sender,
            title = input.title,
            body = input.body,
            bodyTruncated = input.bodyTruncated,
            postedAt = Instant.ofEpochMilli(input.postedAtMs).atZone(input.zone).format(iso),
            postedAtMs = input.postedAtMs,
            capturedAtMs = input.capturedAtMs,
            sentAtMs = input.sentAtMs,
            attempt = input.attempt,
            flags = PayloadFlags(
                otpDetected = input.otpDetected,
                masked = input.masked,
                contentHiddenByOs = input.contentHiddenByOs,
                delayed = delayed,
            ),
            rule = PayloadRule(input.ruleId, input.ruleName),
            device = PayloadDevice(input.deviceName, input.appVersion, input.androidSdk),
        )
        return CoreJson.encodeToString(WebhookPayload.serializer(), payload).toByteArray(Charsets.UTF_8)
    }
}

object Signer {
    fun sign(secret: String, timestampSec: Long, rawBody: ByteArray): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(secret.toByteArray(Charsets.UTF_8), "HmacSHA256"))
        val prefix = "$timestampSec.".toByteArray(Charsets.UTF_8)
        mac.update(prefix)
        val hex = mac.doFinal(rawBody).joinToString("") { "%02x".format(it) }
        return "v1=$hex"
    }
}

object TemplateRenderer {
    private val token = Regex("\\{\\{\\s*([a-zA-Z0-9_.]+)\\s*}}")

    fun render(template: String, values: Map<String, String>, jsonEscape: Boolean): String {
        return token.replace(template) { match ->
            val raw = values[match.groupValues[1]].orEmpty()
            if (jsonEscape) jsonEscape(raw) else raw
        }
    }

    fun jsonEscape(value: String): String {
        val out = StringBuilder(value.length + 8)
        for (ch in value) {
            when (ch) {
                '\\' -> out.append("\\\\")
                '"' -> out.append("\\\"")
                '\n' -> out.append("\\n")
                '\r' -> out.append("\\r")
                '\t' -> out.append("\\t")
                else -> if (ch < ' ') out.append("\\u%04x".format(ch.code)) else out.append(ch)
            }
        }
        return out.toString()
    }

    fun looksLikeJson(text: String): Boolean {
        val trimmed = text.trim()
        return trimmed.startsWith("{") || trimmed.startsWith("[")
    }

    fun jsonWellFormed(text: String): Boolean = try {
        CoreJson.parseToJsonElement(text)
        true
    } catch (_: Throwable) {
        false
    }
}
