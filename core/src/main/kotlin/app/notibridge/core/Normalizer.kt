package app.notibridge.core

data class RawMessage(
    val sender: String,
    val text: String,
    val timeMs: Long,
)

data class RawNotification(
    val packageName: String,
    val appLabel: String,
    val sbnKey: String,
    val postTimeMs: Long,
    val isGroupSummary: Boolean,
    val category: String?,
    val channelId: String?,
    val title: String?,
    val text: String?,
    val bigText: String?,
    val textLines: List<String>?,
    val ticker: String?,
    val messages: List<RawMessage>?,
    val messagingStyle: Boolean,
)

data class NormalizedMessage(
    val sender: String,
    val title: String,
    val body: String,
    val postedAtMs: Long,
    val hiddenByOs: Boolean,
    val isConversation: Boolean,
    val category: String,
    val channelId: String,
)

data class Watermark(
    val lastMessageTimeMs: Long,
    val messageCount: Int,
)

object Normalizer {
    private val hiddenPhrases = listOf(
        "sensitive notification content hidden",
        "sensitive notification",
    )

    fun isHidden(body: String): Boolean {
        val lower = body.lowercase()
        return hiddenPhrases.any { lower.contains(it) }
    }

    fun extract(raw: RawNotification, watermark: Watermark?): List<NormalizedMessage> {
        if (raw.isGroupSummary) return emptyList()
        val messages = raw.messages.orEmpty()
        val conversational = raw.messagingStyle || raw.category == "msg" || messages.size > 1
        if (conversational && messages.isNotEmpty()) {
            return newMessages(raw, messages, watermark)
        }
        val body = singleBody(raw)
        val title = raw.title.orEmpty()
        return listOf(
            NormalizedMessage(
                sender = title,
                title = title,
                body = body,
                postedAtMs = raw.postTimeMs,
                hiddenByOs = isHidden(body),
                isConversation = conversational && messages.isNotEmpty(),
                category = raw.category.orEmpty(),
                channelId = raw.channelId.orEmpty(),
            ),
        )
    }

    private fun newMessages(
        raw: RawNotification,
        messages: List<RawMessage>,
        watermark: Watermark?,
    ): List<NormalizedMessage> {
        val title = raw.title.orEmpty()
        val timed = messages.any { it.timeMs > 0L }
        val fresh = if (timed) {
            val cutoff = watermark?.lastMessageTimeMs ?: Long.MIN_VALUE
            messages.filter { it.timeMs > cutoff }
        } else {
            val seen = watermark?.messageCount ?: 0
            if (seen in 1 until messages.size) messages.drop(seen) else if (watermark == null) messages else emptyList()
        }
        return fresh.map { message ->
            NormalizedMessage(
                sender = message.sender.ifBlank { title },
                title = title.ifBlank { message.sender },
                body = message.text,
                postedAtMs = if (message.timeMs > 0L) message.timeMs else raw.postTimeMs,
                hiddenByOs = isHidden(message.text),
                isConversation = true,
                category = raw.category.orEmpty(),
                channelId = raw.channelId.orEmpty(),
            )
        }
    }

    fun singleBody(raw: RawNotification): String {
        raw.bigText?.takeIf { it.isNotBlank() }?.let { return it }
        raw.text?.takeIf { it.isNotBlank() }?.let { return it }
        raw.textLines?.takeIf { it.isNotEmpty() }?.joinToString("\n")?.takeIf { it.isNotBlank() }?.let { return it }
        raw.messages?.lastOrNull()?.text?.takeIf { it.isNotBlank() }?.let { return it }
        return raw.ticker.orEmpty()
    }

    fun nextWatermark(previous: Watermark?, messages: List<RawMessage>): Watermark {
        val maxTime = messages.maxOfOrNull { it.timeMs } ?: 0L
        val prevTime = previous?.lastMessageTimeMs ?: 0L
        return Watermark(
            lastMessageTimeMs = maxOf(prevTime, maxTime),
            messageCount = messages.size,
        )
    }
}
