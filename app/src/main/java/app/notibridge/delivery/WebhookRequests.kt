package app.notibridge.delivery

/**
 * The JSON POST a Grok Bot routine webhook accepts:
 * Content-Type application/json, Authorization Bearer only.
 */
object WebhookRequests {
    const val CONTENT_TYPE = "application/json"

    fun normalizeUrl(raw: String): String = raw.replace(Regex("\\s+"), "")

    fun normalizeKey(raw: String): String {
        var text = raw.replace('\r', ' ').replace('\n', ' ').trim()
        val header = "authorization:"
        if (text.length >= header.length && text.regionMatches(0, header, 0, header.length, ignoreCase = true)) {
            text = text.substring(header.length).trim()
        }
        val prefix = "bearer "
        if (text.length >= prefix.length && text.regionMatches(0, prefix, 0, prefix.length, ignoreCase = true)) {
            text = text.substring(prefix.length).trim()
        }
        return text.replace(Regex("\\s+"), "")
    }

    fun authorizationValue(rawKey: String): String? {
        val key = normalizeKey(rawKey)
        if (key.isEmpty()) return null
        return "Bearer $key"
    }

    fun jsonHeaders(
        key: String?,
        stored: Map<String, String> = emptyMap(),
        eventId: String? = null,
        timestampSec: Long? = null,
        signature: String? = null,
        userAgent: String = WebhookClient.USER_AGENT,
    ): LinkedHashMap<String, String> {
        val headers = LinkedHashMap<String, String>()
        stored.forEach { (name, value) ->
            val trimmed = value.trim()
            if (name.isNotBlank() && trimmed.isNotBlank() && !name.equals("Content-Type", ignoreCase = true)) {
                headers[name] = trimmed
            }
        }
        val auth = key?.let { authorizationValue(it) }
        if (auth != null) headers["Authorization"] = auth
        if (headers.keys.none { it.equals("Content-Type", ignoreCase = true) }) {
            headers["Content-Type"] = CONTENT_TYPE
        }
        headers["User-Agent"] = userAgent
        if (!eventId.isNullOrBlank()) {
            headers["Idempotency-Key"] = eventId
            headers["X-NB-Event-Id"] = eventId
        }
        if (timestampSec != null) headers["X-NB-Timestamp"] = timestampSec.toString()
        if (!signature.isNullOrBlank()) headers["X-NB-Signature"] = signature
        return headers
    }

    fun reason(code: Int?, errorClass: String?): String = when {
        code == 401 || code == 403 || errorClass == "auth" -> "Key does not match"
        code == 404 -> "Address was not found"
        errorClass == "network" || errorClass == "timeout" || errorClass == "tls" -> "Network is unavailable"
        code == 400 || errorClass == "config" -> "Address is invalid"
        errorClass == "aged" -> "It is too old"
        else -> "Delivery failed"
    }

    fun describe(code: Int?, errorClass: String?, snippet: String?): String {
        val words = reason(code, errorClass)
        if (errorClass == "network" || errorClass == "timeout" || errorClass == "tls") return words
        val bit = snippet?.replace('\n', ' ')?.trim()?.take(80).orEmpty()
        val codePart = if (code != null) " $code." else ""
        val tail = if (bit.isEmpty()) "" else " $bit"
        return if (code != null && code in 200..299) {
            "Success.$codePart$tail"
        } else {
            "$words.$codePart$tail".replace("..", ".")
        }
    }
}
