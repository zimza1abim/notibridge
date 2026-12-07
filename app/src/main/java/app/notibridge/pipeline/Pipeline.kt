package app.notibridge.pipeline

import android.util.Log
import app.notibridge.core.Dedupe
import app.notibridge.core.EventKind
import app.notibridge.core.Evaluated
import app.notibridge.core.Incoming
import app.notibridge.core.Normalizer
import app.notibridge.core.RawNotification
import app.notibridge.core.Rule
import app.notibridge.core.RuleEngine
import app.notibridge.core.SafeRegex
import app.notibridge.core.Ulid
import app.notibridge.core.Watermark
import app.notibridge.delivery.DrainScheduler
import app.notibridge.storage.AppSelectionEntity
import app.notibridge.storage.BridgeDao
import app.notibridge.storage.CaptureEntry
import app.notibridge.storage.DeliveryEntity
import app.notibridge.storage.EventEntity
import app.notibridge.storage.FilteredLogEntity
import app.notibridge.storage.RuleEntity
import app.notibridge.storage.SecretBox
import app.notibridge.storage.SettingsStore
import app.notibridge.storage.WatermarkEntity
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import java.util.ArrayDeque

class RecentRing {
    data class Sample(
        val packageName: String,
        val title: String,
        val sender: String,
        val body: String,
        val category: String,
        val channelId: String,
        val isConversation: Boolean,
        val kind: EventKind,
    )

    private val items = ArrayDeque<Sample>()

    fun add(sample: Sample) {
        val bounded = sample.copy(
            title = SafeRegex.clipSafely(sample.title, MAX_META_CHARS),
            sender = SafeRegex.clipSafely(sample.sender, MAX_META_CHARS),
            body = SafeRegex.clipSafely(sample.body, MAX_BODY_CHARS),
        )
        synchronized(items) {
            items.addFirst(bounded)
            while (items.size > MAX_SAMPLES) items.removeLast()
        }
    }

    fun snapshot(): List<Sample> = synchronized(items) { items.toList() }

    companion object {
        internal const val MAX_SAMPLES = 200
        internal const val MAX_BODY_CHARS = 1_024
        internal const val MAX_META_CHARS = 256
    }
}

class Pipeline(
    private val dao: BridgeDao,
    private val secrets: SecretBox,
    private val settings: SettingsStore,
    private val scheduler: DrainScheduler,
    private val selfPackage: String,
    private val recent: RecentRing,
    private val json: Json,
) {
    @Volatile
    var observeFloorMs: Long = 0L

    @Volatile
    var immediateDrain: (() -> Unit)? = null

    suspend fun seedActive(raw: RawNotification) {
        if (raw.packageName == selfPackage) return
        if (Normalizer.skipReason(raw) != null) return
        val now = System.currentTimeMillis()
        val stored = dao.watermark(raw.packageName, raw.sbnKey)
        val prev = stored?.let { Watermark(it.lastMessageTime, it.messageCount, it.lastContentHash) }
        val rawMessages = raw.messages
        val next = if (!rawMessages.isNullOrEmpty()) {
            val mark = Normalizer.nextWatermark(prev, rawMessages, raw)
            WatermarkEntity(raw.packageName, raw.sbnKey, maxOf(mark.lastMessageTimeMs, raw.postTimeMs), mark.messageCount, mark.lastContentHash, now)
        } else {
            val title = raw.title.orEmpty()
            val body = Normalizer.singleBody(raw)
            val hash = Dedupe.contentHash(raw.packageName, raw.sbnKey, title, title, body)
            WatermarkEntity(raw.packageName, raw.sbnKey, maxOf(prev?.lastMessageTimeMs ?: 0L, raw.postTimeMs), 1, hash, now)
        }
        dao.upsertWatermark(next)
    }

    suspend fun onRemoved(packageName: String, sbnKey: String) {
        dao.deleteWatermark(packageName, sbnKey)
    }

    suspend fun onPosted(raw: RawNotification) {
        if (!settings.current().captureEnabled) return
        if (raw.packageName == selfPackage) return
        val skip = Normalizer.skipReason(raw)
        if (skip != null) {
            filtered(raw.packageName, skip, 0)
            return
        }
        val allowed = dao.app(raw.packageName)
        if (allowed == null || !allowed.enabled) {
            filtered(raw.packageName, "not_allowed", Normalizer.singleBody(raw).length)
            return
        }
        val storedMark = dao.watermark(raw.packageName, raw.sbnKey)
        val mark = storedMark?.let { Watermark(it.lastMessageTime, it.messageCount, it.lastContentHash) }
        val floor = if (observeFloorMs > 0L) (observeFloorMs - 5_000L).coerceAtLeast(0L) else 0L
        val messages = Normalizer.extract(raw, mark, minObservedAtMs = floor)
        val rawMessages = raw.messages
        val now = System.currentTimeMillis()
        var nextWatermark: WatermarkEntity? = if (!rawMessages.isNullOrEmpty()) {
            val next = Normalizer.nextWatermark(mark, rawMessages, raw)
            WatermarkEntity(raw.packageName, raw.sbnKey, next.lastMessageTimeMs, next.messageCount, next.lastContentHash, now)
        } else {
            null
        }
        if (messages.isEmpty()) {
            if (nextWatermark != null) dao.upsertWatermark(nextWatermark)
            return
        }
        val rules = dao.rules().mapNotNull { it.toCoreOrNull(json) }
        val destinations = dao.destinations()
        val destById = destinations.associateBy { it.id }
        val defaultDestinationId = destinations.firstOrNull { it.enabled }?.id.orEmpty()
        val lastMatch = HashMap<String, Long?>()
        if (rules.any { it.cooldownSec > 0 }) {
            dao.lastRuleMatches().forEach { row -> lastMatch[row.ruleId] = row.lastPostedAt }
        }
        val entries = ArrayList<CaptureEntry>(messages.size)
        val entryBodyLens = HashMap<String, Int>(messages.size)
        val filteredReasons = HashMap<String, String>()
        for (message in messages) {
            if (!message.hiddenByOs && message.body.isBlank() && message.title.isBlank()) {
                filtered(raw.packageName, "empty", 0)
                continue
            }
            if (!message.isConversation) {
                val contentHash = Dedupe.contentHash(raw.packageName, raw.sbnKey, message.sender, message.title, message.body)
                if (storedMark != null && storedMark.lastContentHash == contentHash) {
                    filtered(raw.packageName, "duplicate", message.body.length)
                    continue
                }
                nextWatermark = WatermarkEntity(raw.packageName, raw.sbnKey, message.postedAtMs, 1, contentHash, now)
            }
            recent.add(
                RecentRing.Sample(
                    packageName = raw.packageName,
                    title = message.title,
                    sender = message.sender,
                    body = message.body,
                    category = message.category,
                    channelId = message.channelId,
                    isConversation = message.isConversation,
                    kind = roleKind(allowed.role),
                ),
            )
            val incoming = Incoming(
                packageName = raw.packageName,
                title = message.title,
                sender = message.sender,
                body = message.body,
                category = message.category,
                channelId = message.channelId,
                isConversation = message.isConversation,
                kind = roleKind(allowed.role),
            )
            val dedupeKey = Dedupe.exactKey(
                packageName = raw.packageName,
                conversationKey = raw.sbnKey,
                sender = message.sender,
                body = message.body,
                postedAtMs = message.postedAtMs,
            )
            val evaluated = RuleEngine.evaluate(
                rules = rules,
                incoming = incoming,
                nowMs = now,
                lastMatchAtMs = { ruleId -> lastMatch[ruleId] },
                forceExcludeBody = settings.current().excludeBody,
            )
            var disabledDestHit = false
            val matchedActionable = evaluated.mapNotNull { item ->
                if (item.dropped) return@mapNotNull null
                val destId = item.rule.destinationId.ifBlank { defaultDestinationId }
                if (destId.isBlank()) {
                    if (destinations.isNotEmpty() && destinations.none { it.enabled }) {
                        disabledDestHit = true
                    }
                    return@mapNotNull null
                }
                val dest = destById[destId]
                if (dest != null && !dest.enabled) {
                    disabledDestHit = true
                    return@mapNotNull null
                }
                item to destId
            }
            val actionable = matchedActionable.distinctBy { (_, destId) -> destId }
            if (actionable.isEmpty()) {
                val reason = when {
                    evaluated.any { it.dropped } -> "otp_drop"
                    evaluated.isEmpty() -> "no_match"
                    disabledDestHit -> "destination_disabled"
                    else -> "no_destination"
                }
                val filteredEvent = buildFilteredEvent(raw, allowed, message, incoming.kind, dedupeKey, reason, evaluated.firstOrNull(), now)
                entries.add(CaptureEntry(filteredEvent))
                entryBodyLens[filteredEvent.id] = message.body.length
                filteredReasons[filteredEvent.id] = reason
                continue
            }
            val primary = actionable.first().first
            val eventId = Ulid.generate(now)
            val cipher = if (primary.body.isEmpty()) null else secrets.encryptText(primary.body)
            val event = EventEntity(
                id = eventId,
                kind = when (incoming.kind) {
                    EventKind.SMS -> "sms"
                    EventKind.RCS -> "rcs"
                    EventKind.APP -> "app_notification"
                },
                packageName = raw.packageName,
                appLabel = allowed.label,
                sbnKey = raw.sbnKey,
                conversationKey = raw.sbnKey,
                category = message.category,
                channelId = message.channelId,
                sender = message.sender,
                title = message.title,
                bodyCipher = cipher,
                bodyLen = primary.body.length,
                postedAt = message.postedAtMs,
                capturedAt = now,
                dedupeKey = dedupeKey,
                otpDetected = primary.otpDetected,
                masked = primary.masked,
                hiddenByOs = message.hiddenByOs,
                truncated = primary.truncated,
                filterReason = null,
            )
            matchedActionable.forEach { (item, _) ->
                lastMatch[item.rule.id] = message.postedAtMs
            }
            val deliveries = actionable.map { (item, destId) ->
                val delay = item.rule.batchWindowSec.coerceAtLeast(0) * 1_000L
                val deliveryBodyCipher = if (item.body.isEmpty()) ByteArray(0) else secrets.encryptText(item.body)
                DeliveryEntity(
                    id = Ulid.generate(now),
                    eventId = eventId,
                    ruleId = item.rule.id,
                    destinationId = destId,
                    status = "PENDING",
                    attemptCount = 0,
                    nextAttemptAt = now + delay,
                    lastHttpCode = null,
                    lastErrorClass = null,
                    createdAt = now,
                    updatedAt = now,
                    ignoreAge = false,
                    bodyCipher = deliveryBodyCipher,
                    masked = item.masked,
                    truncated = item.truncated,
                )
            }
            entries.add(CaptureEntry(event, deliveries))
            entryBodyLens[eventId] = message.body.length
        }
        val commit = if (entries.isNotEmpty() || nextWatermark != null) {
            dao.commitCapture(entries, nextWatermark)
        } else {
            null
        }
        if (commit != null) {
            for (entry in entries) {
                val id = entry.event.id
                val bodyLen = entryBodyLens[id] ?: entry.event.bodyLen
                if (id !in commit.insertedEventIds) {
                    filtered(raw.packageName, "duplicate", bodyLen)
                } else {
                    val reason = filteredReasons[id]
                    if (reason != null) filtered(raw.packageName, reason, bodyLen)
                }
            }
            if (commit.queuedCount > 0) {
                val fast = immediateDrain
                if (fast != null && scheduler.testRunner == null) {
                    fast()
                } else {
                    scheduler.enqueue(0)
                }
            }
        }
    }

    private fun buildFilteredEvent(
        raw: RawNotification,
        allowed: AppSelectionEntity,
        message: app.notibridge.core.NormalizedMessage,
        kind: EventKind,
        dedupeKey: String,
        reason: String,
        evaluated: Evaluated?,
        now: Long,
    ): EventEntity = EventEntity(
        id = Ulid.generate(now),
        kind = when (kind) {
            EventKind.SMS -> "sms"
            EventKind.RCS -> "rcs"
            EventKind.APP -> "app_notification"
        },
        packageName = raw.packageName,
        appLabel = allowed.label,
        sbnKey = raw.sbnKey,
        conversationKey = raw.sbnKey,
        category = message.category,
        channelId = message.channelId,
        sender = message.sender,
        title = message.title,
        bodyCipher = null,
        bodyLen = message.body.length,
        postedAt = message.postedAtMs,
        capturedAt = now,
        dedupeKey = dedupeKey,
        otpDetected = evaluated?.otpDetected == true,
        masked = false,
        hiddenByOs = message.hiddenByOs,
        truncated = false,
        filterReason = reason,
    )

    private suspend fun filtered(packageName: String, reason: String, textLen: Int) {
        dao.insertFiltered(
            FilteredLogEntity(
                id = Ulid.generate(),
                at = System.currentTimeMillis(),
                packageName = packageName,
                reason = reason,
                textLen = textLen,
            ),
        )
        Log.i(TAG, "filtered reason=$reason pkg=$packageName len=$textLen")
    }

    companion object {
        private const val TAG = "NotiBridge"
    }
}

fun roleKind(role: String): EventKind = when (role) {
    "RCS" -> EventKind.RCS
    "MESSAGING" -> EventKind.SMS
    else -> EventKind.APP
}

fun RuleEntity.toCoreOrNull(json: Json): Rule? = try {
    Rule(
        id = id,
        name = name,
        enabled = enabled,
        priority = priority,
        scopeKind = if (scopeKind == "messaging") app.notibridge.core.ScopeKind.MESSAGING else app.notibridge.core.ScopeKind.APP,
        scopePackages = json.decodeFromString(ListSerializer(String.serializer()), scopePackages),
        match = json.decodeFromString(app.notibridge.core.MatchExpr.serializer(), matchJson.ifBlank { """{"any":[]}""" }),
        otpPolicy = when (otpPolicy) {
            "pass" -> app.notibridge.core.OtpPolicy.PASS
            "drop" -> app.notibridge.core.OtpPolicy.DROP
            else -> app.notibridge.core.OtpPolicy.MASK
        },
        masks = json.decodeFromString(ListSerializer(app.notibridge.core.MaskRule.serializer()), maskJson.ifBlank { "[]" }),
        includeBody = includeBody,
        cooldownSec = cooldownSec,
        batchWindowSec = batchWindowSec,
        destinationId = destinationId,
        stopOnMatch = stopOnMatch,
    )
} catch (error: Exception) {
    Log.w("NotiBridge", "rule skipped id=$id ${error.javaClass.simpleName}")
    null
}
