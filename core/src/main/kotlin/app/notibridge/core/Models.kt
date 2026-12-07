package app.notibridge.core

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

val CoreJson: Json = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
    explicitNulls = false
}

@Serializable
enum class EventKind {
    @SerialName("sms") SMS,
    @SerialName("rcs") RCS,
    @SerialName("app_notification") APP,
}

@Serializable
enum class ScopeKind {
    @SerialName("messaging") MESSAGING,
    @SerialName("app") APP,
}

@Serializable
enum class Field {
    @SerialName("package") PACKAGE,
    @SerialName("title") TITLE,
    @SerialName("body") BODY,
    @SerialName("sender") SENDER,
    @SerialName("category") CATEGORY,
    @SerialName("channel_id") CHANNEL_ID,
    @SerialName("is_conversation") IS_CONVERSATION,
}

@Serializable
enum class Op {
    @SerialName("eq") EQ,
    @SerialName("neq") NEQ,
    @SerialName("contains") CONTAINS,
    @SerialName("not_contains") NOT_CONTAINS,
    @SerialName("starts") STARTS,
    @SerialName("ends") ENDS,
    @SerialName("regex") REGEX,
    @SerialName("not_regex") NOT_REGEX,
}

@Serializable
enum class OtpPolicy {
    @SerialName("pass") PASS,
    @SerialName("mask") MASK,
    @SerialName("drop") DROP,
}

@Serializable
data class Condition(
    val field: Field,
    val op: Op,
    val value: String,
    val caseSensitive: Boolean = false,
)

@Serializable
data class MatchGroup(
    val all: List<Condition> = emptyList(),
)

@Serializable
data class MatchExpr(
    val any: List<MatchGroup> = emptyList(),
)

@Serializable
data class MaskRule(
    val regex: String,
    val replace: String,
)

@Serializable
data class Rule(
    val id: String,
    val name: String,
    val enabled: Boolean = true,
    val priority: Int = 0,
    val scopeKind: ScopeKind = ScopeKind.APP,
    val scopePackages: List<String> = emptyList(),
    val match: MatchExpr = MatchExpr(),
    val otpPolicy: OtpPolicy = OtpPolicy.MASK,
    val masks: List<MaskRule> = emptyList(),
    val includeBody: Boolean = true,
    val cooldownSec: Int = 0,
    val batchWindowSec: Int = 0,
    val destinationId: String = "",
    val stopOnMatch: Boolean = false,
)

data class Incoming(
    val packageName: String,
    val title: String,
    val sender: String,
    val body: String,
    val category: String = "",
    val channelId: String = "",
    val isConversation: Boolean = false,
    val kind: EventKind = EventKind.APP,
)

data class Evaluated(
    val rule: Rule,
    val body: String,
    val otpDetected: Boolean,
    val masked: Boolean,
    val dropped: Boolean,
    val truncated: Boolean,
    val title: String = "",
    val sender: String = "",
)

enum class DeliveryStatus {
    PENDING,
    SENDING,
    SENT,
    RETRY_WAIT,
    DEAD,
    PAUSED,
}

enum class SendOutcome {
    SENT,
    RETRY,
    DEAD,
    AUTH_PAUSE,
}

data class AttemptResult(
    val httpCode: Int? = null,
    val networkError: Boolean = false,
    val timedOut: Boolean = false,
    val retryAfterMs: Long? = null,
)
