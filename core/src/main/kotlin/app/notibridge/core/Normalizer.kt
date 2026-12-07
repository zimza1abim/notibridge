package app.notibridge.core

data class RawMessage(
    val sender: String,
    val text: String,
    val timeMs: Long,
    val isFromSelf: Boolean = false,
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
    val isOngoing: Boolean = false,
    val isForegroundService: Boolean = false,
    val hasProgress: Boolean = false,
    val onlyAlertOnce: Boolean = false,
    val isUpdate: Boolean = false,
    val contentHiddenByOs: Boolean = false,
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
    val lastContentHash: String = "",
)

object Normalizer {
    private val hiddenPhrases = listOf(
        "sensitive notification content hidden",
        "sensitive notification",
        "민감한 알림 콘텐츠 숨겨짐",
        "민감한 알림 내용 숨겨짐",
        "알림 내용 숨겨짐",
        "내용 숨겨짐",
        "내용 숨김",
    )

    fun isHidden(body: String): Boolean {
        val lower = body.lowercase()
        return hiddenPhrases.any { lower.contains(it) }
    }

    /**
     * Returns a non-null filter reason when this notification should be ignored before extraction
     * (group summary, ongoing/foreground service, progress updates, silent onlyAlertOnce updates).
     */
    fun skipReason(raw: RawNotification): String? = when {
        raw.isGroupSummary -> "group_summary"
        raw.isForegroundService -> "foreground_service"
        raw.isOngoing -> "ongoing"
        raw.hasProgress -> "progress"
        raw.onlyAlertOnce && raw.isUpdate -> "only_alert_once_update"
        else -> null
    }

    fun extract(
        raw: RawNotification,
        watermark: Watermark?,
        minObservedAtMs: Long = 0L,
    ): List<NormalizedMessage> {
        if (skipReason(raw) != null) return emptyList()
        val messages = raw.messages.orEmpty()
        val conversational = raw.messagingStyle || raw.category == "msg" || messages.size > 1
        if (conversational && messages.isNotEmpty()) {
            return newMessages(raw, messages, watermark, minObservedAtMs)
        }
        val rawBody = singleBody(raw)
        val hidden = raw.contentHiddenByOs || isHidden(rawBody)
        val body = if (hidden) "" else rawBody
        val title = raw.title.orEmpty()
        return listOf(
            NormalizedMessage(
                sender = title,
                title = title,
                body = body,
                postedAtMs = raw.postTimeMs,
                hiddenByOs = hidden,
                isConversation = false,
                category = raw.category.orEmpty(),
                channelId = raw.channelId.orEmpty(),
            ),
        )
    }

    private fun newMessages(
        raw: RawNotification,
        messages: List<RawMessage>,
        watermark: Watermark?,
        minObservedAtMs: Long,
    ): List<NormalizedMessage> {
        val title = raw.title.orEmpty()
        val timed = messages.any { it.timeMs > 0L }
        val fresh = if (timed) {
            val cutoff = when {
                watermark != null && watermark.lastMessageTimeMs > 0L -> watermark.lastMessageTimeMs
                minObservedAtMs > 0L -> minObservedAtMs
                else -> Long.MIN_VALUE
            }
            messages.filter { it.timeMs > cutoff }
        } else {
            extractUntimed(raw, messages, watermark)
        }
        return fresh
            .filter { !it.isFromSelf }
            .map { message ->
                val hidden = raw.contentHiddenByOs || isHidden(message.text)
                NormalizedMessage(
                    sender = message.sender.ifBlank { title },
                    title = title.ifBlank { message.sender },
                    body = if (hidden) "" else message.text,
                    postedAtMs = if (message.timeMs > 0L) message.timeMs else raw.postTimeMs,
                    hiddenByOs = hidden,
                    isConversation = true,
                    category = raw.category.orEmpty(),
                    channelId = raw.channelId.orEmpty(),
                )
            }
    }

    private fun extractUntimed(
        raw: RawNotification,
        messages: List<RawMessage>,
        watermark: Watermark?,
    ): List<RawMessage> {
        if (watermark == null) return messages
        val seen = watermark.messageCount
        if (seen in 1 until messages.size) {
            return messages.drop(seen)
        }
        val lastHash = watermark.lastContentHash
        if (lastHash.isNotEmpty()) {
            // Find the last message matching our previous tail hash (handles rolling fixed-size history).
            val matchIdx = messages.indexOfLast { msg -> untimedHash(raw, msg) == lastHash }
            if (matchIdx >= 0) {
                return if (matchIdx + 1 < messages.size) messages.subList(matchIdx + 1, messages.size) else emptyList()
            }
            // Notification history reset or shrunk (e.g. cleared & reposted): treat current messages as new.
            return messages
        }
        return if (seen > messages.size) messages else emptyList()
    }

    fun singleBody(raw: RawNotification): String {
        raw.bigText?.takeIf { it.isNotBlank() }?.let { return it }
        raw.text?.takeIf { it.isNotBlank() }?.let { return it }
        raw.textLines?.takeIf { it.isNotEmpty() }?.joinToString("\n")?.takeIf { it.isNotBlank() }?.let { return it }
        raw.messages?.lastOrNull()?.text?.takeIf { it.isNotBlank() }?.let { return it }
        return raw.ticker.orEmpty()
    }

    fun nextWatermark(
        previous: Watermark?,
        messages: List<RawMessage>,
        raw: RawNotification? = null,
    ): Watermark {
        val maxTime = messages.maxOfOrNull { it.timeMs } ?: 0L
        val prevTime = previous?.lastMessageTimeMs ?: 0L
        val tailHash = if (raw != null && messages.isNotEmpty()) {
            untimedHash(raw, messages.last())
        } else {
            previous?.lastContentHash.orEmpty()
        }
        return Watermark(
            lastMessageTimeMs = maxOf(prevTime, maxTime),
            messageCount = messages.size,
            lastContentHash = tailHash,
        )
    }

    private fun untimedHash(raw: RawNotification, message: RawMessage): String =
        Dedupe.contentHash(raw.packageName, raw.sbnKey, message.sender, raw.title.orEmpty(), message.text)
}
