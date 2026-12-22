package app.notibridge.delivery

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import app.notibridge.BuildConfig
import app.notibridge.NotiBridgeApp
import app.notibridge.R
import app.notibridge.core.Backoff
import app.notibridge.core.DestinationLimits
import app.notibridge.core.EventKind
import app.notibridge.core.OtpMasker
import app.notibridge.core.PayloadBuilder
import app.notibridge.core.PayloadInput
import app.notibridge.core.SendOutcome
import app.notibridge.core.Signer
import app.notibridge.core.SummaryPlanner
import app.notibridge.core.TemplateRenderer
import app.notibridge.core.Ulid
import app.notibridge.health.Alerts
import app.notibridge.storage.AttemptEntity
import app.notibridge.storage.BridgeDao
import app.notibridge.storage.DeliveryEntity
import app.notibridge.storage.DestinationEntity
import app.notibridge.storage.EventEntity
import app.notibridge.storage.RuleEntity
import app.notibridge.storage.SecretBox
import app.notibridge.storage.SettingsStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class Deliverer(
    private val context: Context,
    private val dao: BridgeDao,
    private val secrets: SecretBox,
    private val settings: SettingsStore,
    private val client: WebhookClient,
    private val scheduler: DrainScheduler,
    private val alerts: Alerts,
) {
    private val runMutex = Mutex()

    suspend fun run(budgetMs: Long = DEFAULT_RUN_BUDGET_MS) {
        runMutex.withLock {
            scheduler.onDrainStart()
            val deadlineMs = System.currentTimeMillis() + budgetMs.coerceAtLeast(1L)
            try {
                var lastProcessed: Int
                var budgetHit = false
                do {
                    val result = runPass(deadlineMs)
                    lastProcessed = result.processed
                    budgetHit = result.budgetHit
                    if (budgetHit) break
                    val moreImmediate = lastProcessed > 0 && (dao.soonest()?.let { it <= System.currentTimeMillis() } == true)
                } while (scheduler.consumePendingImmediate() || moreImmediate)
                val soonest = dao.soonest()
                if (soonest != null) {
                    val delay = (soonest - System.currentTimeMillis()).coerceAtLeast(0L)
                    if (budgetHit || delay > 0L || lastProcessed > 0) {
                        scheduler.enqueueFollowUp(delay)
                    }
                }
            } finally {
                scheduler.onDrainEnd()
            }
        }
    }

    private data class PassResult(
        val processed: Int,
        val budgetHit: Boolean,
    )

    private suspend fun runPass(deadlineMs: Long): PassResult {
        val now = System.currentTimeMillis()
        dao.recoverStuck(now - 120_000, now)
        val due = dao.due(now).sortedBy { delivery ->
            delivery.nextAttemptAt
        }
        val events = LinkedHashMap<String, EventEntity?>()
        val destinations = LinkedHashMap<String, DestinationEntity?>()
        val ordered = ArrayList<Triple<DeliveryEntity, EventEntity, DestinationEntity>>()
        val processed = AtomicInteger(0)
        val dead = AtomicInteger(0)
        for (delivery in due) {
            val event = if (events.containsKey(delivery.eventId)) {
                events[delivery.eventId]
            } else {
                dao.event(delivery.eventId).also { events[delivery.eventId] = it }
            } ?: continue
            val destination = destinations.getOrPut(delivery.destinationId) {
                dao.destination(delivery.destinationId)
            }
            if (destination == null) {
                mark(delivery, "DEAD", delivery.attemptCount, now, null, "config", now)
                processed.incrementAndGet()
                dead.incrementAndGet()
                continue
            }
            if (!destination.enabled || destination.pausedReason != null) continue
            ordered.add(Triple(delivery, event, destination))
        }
        val byDestination = ordered
            .sortedBy { it.second.postedAt }
            .groupBy { it.third.id }

        val budgetHit = AtomicBoolean(false)
        val concurrency = Semaphore(MAX_CONCURRENT_DESTINATIONS)
        coroutineScope {
            for ((destinationId, items) in byDestination) {
                launch(Dispatchers.IO) {
                    concurrency.withPermit {
                        val held = ArrayList<Triple<DeliveryEntity, EventEntity, DestinationEntity>>()
                        for ((delivery, event, destination) in items) {
                            if (System.currentTimeMillis() >= deadlineMs) {
                                budgetHit.set(true)
                                break
                            }
                            val checkNow = System.currentTimeMillis()
                            val decision = hold(checkNow, destination)
                            if (!decision.send) {
                                if (decision.becauseCap) {
                                    held.add(Triple(delivery, event, destination))
                                } else {
                                    val retryAt = decision.retryAtMs
                                    if (retryAt != null) {
                                        postpone(delivery, retryAt, checkNow)
                                        processed.incrementAndGet()
                                    }
                                }
                                continue
                            }
                            val outcome = sendOne(delivery, event, destination, summary = false)
                            processed.incrementAndGet()
                            if (outcome == SendOutcome.DEAD) dead.incrementAndGet()
                            if (outcome == SendOutcome.AUTH_PAUSE) break
                        }
                        if (held.isNotEmpty()) {
                            val dest = held.first().third
                            val heldNow = System.currentTimeMillis()
                            val hourStart = heldNow - 3_600_000L
                            val already = dao.sentRuleSince(destinationId, SUMMARY_RULE, hourStart) > 0
                            if (SummaryPlanner.shouldEmit(held.size, already) && sendSummary(dest, held.size, heldNow)) {
                                held.forEach { (delivery, _, _) ->
                                    dao.updateDelivery(
                                        id = delivery.id,
                                        status = "SENT",
                                        attemptCount = delivery.attemptCount,
                                        nextAttemptAt = heldNow,
                                        httpCode = null,
                                        errorClass = "summary",
                                        now = heldNow,
                                        ignoreAge = delivery.ignoreAge,
                                    )
                                }
                            } else {
                                val retryAt = heldNow + 60_000L
                                held.forEach { (delivery, _, _) -> postpone(delivery, retryAt, heldNow) }
                            }
                            processed.addAndGet(held.size)
                        }
                    }
                }
            }
        }
        val deadCount = dead.get()
        if (deadCount > 0) alerts.dead(deadCount)
        return PassResult(processed.get(), budgetHit.get())
    }

    private suspend fun hold(
        now: Long,
        destination: DestinationEntity,
    ) = DestinationLimits.decide(
        nowMs = now,
        recentSentAt = dao.successTimes(destination.id, now - 3_600_000L),
        cooldownSec = destination.cooldownSec,
        lastSentAtMs = dao.lastSuccess(destination.id),
        hourlyCap = destination.hourlyCap,
    )

    private suspend fun postpone(delivery: DeliveryEntity, at: Long, now: Long) {
        dao.updateDelivery(
            id = delivery.id,
            status = "RETRY_WAIT",
            attemptCount = delivery.attemptCount,
            nextAttemptAt = at,
            httpCode = delivery.lastHttpCode,
            errorClass = delivery.lastErrorClass,
            now = now,
            ignoreAge = delivery.ignoreAge,
        )
    }

    private suspend fun sendOne(
        delivery: DeliveryEntity,
        event: EventEntity,
        destination: DestinationEntity,
        summary: Boolean,
    ): SendOutcome {
        val now = System.currentTimeMillis()
        val prefs = settings.current()
        if (!delivery.ignoreAge && !summary && Backoff.agedOut(event.postedAt, now)) {
            mark(delivery, "DEAD", delivery.attemptCount, now, null, "aged", now)
            return SendOutcome.DEAD
        }
        if (prefs.quietEnabled && !summary) {
            val resume = quietResumeAt(now, prefs.quietStartMinute, prefs.quietEndMinute, ZoneId.systemDefault())
            if (resume != null) {
                postpone(delivery, resume, now)
                return SendOutcome.RETRY
            }
        }
        if (dao.claim(delivery.id, now) == 0 && !summary) return SendOutcome.RETRY
        val body = try {
            buildBody(event, delivery, destination, now, prefs.deviceName, prefs.excludeBody)
        } catch (error: Exception) {
            Log.w(TAG, "payload ${error.javaClass.simpleName}")
            mark(delivery, "DEAD", delivery.attemptCount, now, null, "config", now)
            return SendOutcome.DEAD
        }
        val timestamp = now / 1_000L
        val stored = linkedMapOf<String, String>()
        for (header in dao.headers(destination.id)) {
            val value = try {
                secrets.decryptText(header.valueCipher)
            } catch (error: Exception) {
                Log.w(TAG, "header decrypt failed ${error.javaClass.simpleName}")
                mark(delivery, "PAUSED", delivery.attemptCount, now, null, "keystore", now)
                dao.setPaused(destination.id, "keystore")
                dao.pauseQueue(destination.id, now)
                alerts.auth()
                return SendOutcome.AUTH_PAUSE
            }
            if (header.name.isNotBlank() && value.isNotBlank()) stored[header.name] = value
        }
        val signature = if (destination.hmacEnabled) {
            val secretCipher = destination.hmacSecretCipher
            val secret = if (secretCipher == null) {
                ""
            } else {
                try {
                    secrets.decryptText(secretCipher)
                } catch (error: Exception) {
                    Log.w(TAG, "hmac decrypt failed ${error.javaClass.simpleName}")
                    mark(delivery, "PAUSED", delivery.attemptCount, now, null, "keystore", now)
                    dao.setPaused(destination.id, "keystore")
                    dao.pauseQueue(destination.id, now)
                    alerts.auth()
                    return SendOutcome.AUTH_PAUSE
                }
            }
            if (secret.isBlank()) {
                mark(delivery, "DEAD", delivery.attemptCount, now, null, "config", now)
                return SendOutcome.DEAD
            }
            Signer.sign(secret, timestamp, body)
        } else {
            null
        }
        val headers = WebhookRequests.jsonHeaders(
            key = null,
            stored = stored,
            eventId = event.id,
            timestampSec = timestamp,
            signature = signature,
        )
        val wire = client.sendSuspend(destination.url, destination.method, body, headers, destination.timeoutMs)
        return withContext(NonCancellable) {
            dao.insertAttempt(
                AttemptEntity(
                    id = Ulid.generate(now),
                    deliveryId = delivery.id,
                    at = now,
                    httpCode = wire.attempt.httpCode,
                    durationMs = wire.durationMs,
                    errorClass = wire.errorClass,
                    respSnippet = wire.snippet?.take(200),
                ),
            )
            val outcome = Backoff.classify(wire.attempt)
            val attempts = delivery.attemptCount + 1
            val max = prefs.maxAttempts.coerceIn(1, Backoff.MAX_ATTEMPTS)
            when (outcome) {
                SendOutcome.SENT -> mark(delivery, "SENT", attempts, now, wire.attempt.httpCode, null, now)
                SendOutcome.AUTH_PAUSE -> {
                    mark(delivery, "PAUSED", attempts, now, wire.attempt.httpCode, "auth", now)
                    dao.setPaused(destination.id, "auth")
                    dao.pauseQueue(destination.id, now)
                    alerts.auth()
                }
                SendOutcome.DEAD -> mark(delivery, "DEAD", attempts, now, wire.attempt.httpCode, wire.errorClass, now)
                SendOutcome.RETRY -> {
                    if (attempts >= max) {
                        mark(delivery, "DEAD", attempts, now, wire.attempt.httpCode, wire.errorClass, now)
                        return@withContext SendOutcome.DEAD
                    }
                    val delay = Backoff.delayAfterFailure(attempts, wire.attempt.retryAfterMs, Math.random())
                    if (delay == null || (!delivery.ignoreAge && Backoff.delayExceedsBudget(event.postedAt, now, delay))) {
                        mark(delivery, "DEAD", attempts, now, wire.attempt.httpCode, "aged", now)
                        return@withContext SendOutcome.DEAD
                    }
                    mark(delivery, "RETRY_WAIT", attempts, now + delay, wire.attempt.httpCode, wire.errorClass, now)
                }
            }
            if (outcome == SendOutcome.RETRY && attempts >= max) SendOutcome.DEAD else outcome
        }
    }

    private suspend fun sendSummary(destination: DestinationEntity, count: Int, now: Long): Boolean {
        val eventId = Ulid.generate(now)
        val bodyText = context.getString(R.string.summary_body, count)
        val event = EventEntity(
            id = eventId,
            kind = "app_notification",
            packageName = context.packageName,
            appLabel = context.getString(R.string.app_name),
            sbnKey = "summary",
            conversationKey = "summary",
            category = "",
            channelId = "",
            sender = context.getString(R.string.summary_title),
            title = context.getString(R.string.summary_title),
            bodyCipher = secrets.encryptText(bodyText),
            bodyLen = bodyText.length,
            postedAt = now,
            capturedAt = now,
            dedupeKey = "summary-$eventId",
            otpDetected = false,
            masked = false,
            hiddenByOs = false,
            truncated = false,
            filterReason = null,
        )
        val delivery = DeliveryEntity(
            id = Ulid.generate(now),
            eventId = eventId,
            ruleId = SUMMARY_RULE,
            destinationId = destination.id,
            status = "PENDING",
            attemptCount = 0,
            nextAttemptAt = now,
            lastHttpCode = null,
            lastErrorClass = null,
            createdAt = now,
            updatedAt = now,
            ignoreAge = true,
        )
        if (!dao.insertFresh(event, listOf(delivery))) return false
        return sendOne(delivery, event, destination, summary = true) == SendOutcome.SENT
    }

    private suspend fun buildBody(
        event: EventEntity,
        delivery: DeliveryEntity,
        destination: DestinationEntity,
        now: Long,
        deviceName: String,
        excludeBody: Boolean,
    ): ByteArray {
        val hasDeliveryBody = delivery.bodyCipher != null
        val stored = when {
            excludeBody -> ""
            hasDeliveryBody -> {
                val bytes = delivery.bodyCipher!!
                if (bytes.isEmpty()) "" else try {
                    secrets.decryptText(bytes)
                } catch (_: Exception) {
                    ""
                }
            }
            event.bodyCipher == null -> ""
            else -> try {
                secrets.decryptText(event.bodyCipher)
            } catch (_: Exception) {
                ""
            }
        }
        val maskedFlag = if (hasDeliveryBody) delivery.masked else event.masked
        val truncatedFlag = if (hasDeliveryBody) delivery.truncated else event.truncated
        val ruleRow = dao.rule(delivery.ruleId)
        val maskMeta = hidesCodes(ruleRow, maskedFlag)
        val otpContext = "${event.title}\n${event.sender}\n$stored"
        val effectiveTitle = if (maskMeta) OtpMasker.mask(event.title, otpContext) else event.title
        val effectiveSender = if (maskMeta) OtpMasker.mask(event.sender, otpContext) else event.sender
        val kind = when (event.kind) {
            "sms" -> EventKind.SMS
            "rcs" -> EventKind.RCS
            else -> EventKind.APP
        }
        val input = PayloadInput(
            eventId = event.id,
            kind = kind,
            packageName = event.packageName,
            appLabel = event.appLabel,
            category = event.category,
            conversationKey = event.conversationKey,
            sender = effectiveSender,
            title = effectiveTitle,
            body = stored,
            bodyTruncated = truncatedFlag,
            postedAtMs = event.postedAt,
            capturedAtMs = event.capturedAt,
            sentAtMs = now,
            attempt = delivery.attemptCount + 1,
            otpDetected = event.otpDetected,
            masked = maskedFlag,
            contentHiddenByOs = event.hiddenByOs,
            ruleId = delivery.ruleId,
            ruleName = ruleRow?.name ?: delivery.ruleId,
            deviceName = deviceName.ifBlank { android.os.Build.MODEL ?: "android" },
            appVersion = BuildConfig.VERSION_NAME,
            androidSdk = android.os.Build.VERSION.SDK_INT,
        )
        val canonical = PayloadBuilder.build(input)
        val template = destination.template
        if (template.isNullOrBlank()) return canonical
        val rendered = TemplateRenderer.render(
            template,
            mapOf(
                "event.id" to event.id,
                "event.kind" to event.kind,
                "event.sender" to effectiveSender,
                "event.title" to effectiveTitle,
                "event.body" to stored,
                "event.posted_at" to Instant.ofEpochMilli(event.postedAt).toString(),
                "event.posted_at_ms" to event.postedAt.toString(),
                "app.package" to event.packageName,
                "app.label" to event.appLabel,
                "flags.otp_detected" to event.otpDetected.toString(),
                "flags.masked" to maskedFlag.toString(),
                "rule.name" to input.ruleName,
                "device.name" to input.deviceName,
            ),
            jsonEscape = TemplateRenderer.looksLikeJson(template),
        )
        return rendered.toByteArray(Charsets.UTF_8)
    }

    private suspend fun mark(
        delivery: DeliveryEntity,
        status: String,
        attempts: Int,
        nextAt: Long,
        http: Int?,
        errorClass: String?,
        now: Long,
    ) {
        dao.updateDelivery(
            id = delivery.id,
            status = status,
            attemptCount = attempts,
            nextAttemptAt = nextAt,
            httpCode = http,
            errorClass = errorClass,
            now = now,
            ignoreAge = delivery.ignoreAge,
        )
    }

    companion object {
        const val SUMMARY_RULE = "__summary__"
        const val MAX_CONCURRENT_DESTINATIONS = 4
        const val DEFAULT_RUN_BUDGET_MS = 8 * 60_000L
        const val IMMEDIATE_RUN_BUDGET_MS = 15_000L
        private const val TAG = "NotiBridge"
    }
}

fun quietResumeAt(nowMs: Long, startMinute: Int, endMinute: Int, zone: ZoneId): Long? {
    if (startMinute == endMinute) return null
    val now = Instant.ofEpochMilli(nowMs).atZone(zone)
    val minute = now.hour * 60 + now.minute
    val inside = if (startMinute < endMinute) {
        minute in startMinute until endMinute
    } else {
        minute >= startMinute || minute < endMinute
    }
    if (!inside) return null
    var end = now.toLocalDate().atStartOfDay(zone).plusMinutes(endMinute.toLong())
    if (!end.toInstant().isAfter(Instant.ofEpochMilli(nowMs))) end = end.plusDays(1)
    return end.toInstant().toEpochMilli()
}

class DeliveryWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as? NotiBridgeApp ?: return Result.failure()
        return try {
            app.container.deliverer.run()
            Result.success()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Log.w("NotiBridge", "drain ${error.javaClass.simpleName}")
            Result.retry()
        }
    }
}

/** Whether codes in the title and sender are hidden when sending. The activity screen uses it to show the same text. */
internal fun hidesCodes(rule: RuleEntity?, masked: Boolean): Boolean =
    rule?.otpPolicy == "mask" || (rule == null && masked)
