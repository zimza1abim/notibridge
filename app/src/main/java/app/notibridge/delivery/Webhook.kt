package app.notibridge.delivery

import app.notibridge.core.AttemptResult
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import javax.net.ssl.SSLException
import kotlin.coroutines.resume

data class WireResult(
    val attempt: AttemptResult,
    val snippet: String?,
    val errorClass: String?,
    val durationMs: Long,
)

class WebhookClient(
    private val clients: () -> OkHttpClient,
) {
    private data class PreparedCall(
        val call: Call? = null,
        val error: WireResult? = null,
    )

    fun send(
        url: String,
        method: String,
        body: ByteArray,
        headers: Map<String, String>,
        timeoutMs: Int,
    ): WireResult {
        val started = System.nanoTime()
        val prepared = prepareCall(url, method, body, headers, timeoutMs, started)
        val call = prepared.call ?: return prepared.error!!
        return try {
            call.execute().use { response -> parseResponse(response, started) }
        } catch (error: Exception) {
            mapFailure(error, started)
        }
    }

    suspend fun sendSuspend(
        url: String,
        method: String,
        body: ByteArray,
        headers: Map<String, String>,
        timeoutMs: Int,
    ): WireResult {
        val started = System.nanoTime()
        val prepared = prepareCall(url, method, body, headers, timeoutMs, started)
        val call = prepared.call ?: return prepared.error!!
        return suspendCancellableCoroutine { cont ->
            cont.invokeOnCancellation {
                call.cancel()
            }
            call.enqueue(
                object : Callback {
                    override fun onFailure(call: Call, e: IOException) {
                        if (!cont.isActive) return
                        cont.resume(mapFailure(e, started))
                    }

                    override fun onResponse(call: Call, response: Response) {
                        val wire = try {
                            response.use { parseResponse(it, started) }
                        } catch (error: Exception) {
                            mapFailure(error, started)
                        }
                        if (cont.isActive) cont.resume(wire)
                    }
                },
            )
        }
    }

    private fun prepareCall(
        url: String,
        method: String,
        body: ByteArray,
        headers: Map<String, String>,
        timeoutMs: Int,
        started: Long,
    ): PreparedCall {
        val parsedUrl = WebhookRequests.parseHttpsUrl(url) ?: return PreparedCall(
            error = WireResult(
                attempt = AttemptResult(httpCode = 400),
                snippet = null,
                errorClass = "config",
                durationMs = 0,
            ),
        )
        val request = try {
            val requestBody = body.toRequestBody(JSON)
            val builder = Request.Builder().url(parsedUrl)
            var hasType = false
            headers.forEach { (name, value) ->
                if (name.isBlank() || value.isBlank()) return@forEach
                val cleanName = name.trim()
                val cleanValue = value.trim()
                require(!cleanName.contains(':')) { "Invalid header name" }
                if (cleanName.equals("Content-Type", ignoreCase = true)) hasType = true
                builder.header(cleanName, cleanValue)
            }
            if (!hasType) builder.header("Content-Type", WebhookRequests.CONTENT_TYPE)
            val verb = method.uppercase()
            when (verb) {
                "GET" -> builder.get()
                "PUT" -> builder.put(requestBody)
                "PATCH" -> builder.patch(requestBody)
                else -> builder.post(requestBody)
            }
            builder.build()
        } catch (error: Exception) {
            return PreparedCall(
                error = WireResult(
                    attempt = AttemptResult(httpCode = 400),
                    snippet = error.message?.take(200),
                    errorClass = "config",
                    durationMs = elapsed(started),
                ),
            )
        }
        val client = try {
            clients().newBuilder()
                .callTimeout(timeoutMs.toLong(), TimeUnit.MILLISECONDS)
                .connectTimeout(timeoutMs.toLong(), TimeUnit.MILLISECONDS)
                .readTimeout(timeoutMs.toLong(), TimeUnit.MILLISECONDS)
                .followRedirects(false)
                .followSslRedirects(false)
                .retryOnConnectionFailure(false)
                .build()
        } catch (error: Exception) {
            return PreparedCall(
                error = WireResult(
                    attempt = AttemptResult(httpCode = 400),
                    snippet = error.message?.take(200),
                    errorClass = "config",
                    durationMs = elapsed(started),
                ),
            )
        }
        return PreparedCall(call = client.newCall(request))
    }

    private fun parseResponse(response: Response, started: Long): WireResult {
        val rawSnippet = runCatching {
            response.peekBody(MAX_SNIPPET_BYTES).string().take(200)
        }.getOrNull()
        val retryAfter = parseRetryAfter(response.header("Retry-After"))
        val isRedirect = response.code in 300..399
        val location = if (isRedirect) response.header("Location") else null
        val snippet = when {
            isRedirect && !location.isNullOrBlank() -> "Moved to $location".take(200)
            else -> rawSnippet
        }
        val errorClass = when {
            response.isSuccessful -> null
            isRedirect -> "config"
            else -> "http"
        }
        return WireResult(
            attempt = AttemptResult(
                httpCode = response.code,
                retryAfterMs = retryAfter,
            ),
            snippet = snippet,
            errorClass = errorClass,
            durationMs = elapsed(started),
        )
    }

    private fun mapFailure(error: Exception, started: Long): WireResult = when (error) {
        is SocketTimeoutException -> WireResult(AttemptResult(timedOut = true), null, "timeout", elapsed(started))
        is InterruptedIOException -> WireResult(AttemptResult(timedOut = true), null, "timeout", elapsed(started))
        is SSLException -> WireResult(AttemptResult(networkError = true), null, "tls", elapsed(started))
        else -> WireResult(AttemptResult(networkError = true), null, "network", elapsed(started))
    }

    private fun elapsed(started: Long): Long = (System.nanoTime() - started) / 1_000_000

    private fun parseRetryAfter(header: String?): Long? {
        if (header.isNullOrBlank()) return null
        header.toLongOrNull()?.let { return it.coerceAtLeast(0) * 1_000L }
        return try {
            val whenMs = ZonedDateTime.parse(header, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli()
            (whenMs - System.currentTimeMillis()).coerceAtLeast(0)
        } catch (_: Exception) {
            null
        }
    }

    companion object {
        private val JSON = WebhookRequests.CONTENT_TYPE.toMediaType()
        private const val MAX_SNIPPET_BYTES = 1024L
        const val USER_AGENT = "NotiBridge/0.1.0"
    }
}

class DrainScheduler(
    private val context: android.content.Context,
) {
    @Volatile
    var testRunner: (() -> Unit)? = null

    @Volatile
    internal var delayedWorkLookup: (suspend (androidx.work.WorkManager) -> List<androidx.work.WorkInfo>?)? = null

    private val inlineRunning = AtomicBoolean(false)
    private val activeDrains = AtomicInteger(0)
    private val pendingImmediate = AtomicBoolean(false)
    private val scheduledDelayedAtMs = AtomicLong(Long.MAX_VALUE)

    internal fun isDrainActive(): Boolean = activeDrains.get() > 0

    internal fun onDrainStart() {
        activeDrains.incrementAndGet()
    }

    internal fun consumePendingImmediate(): Boolean = pendingImmediate.getAndSet(false)

    internal fun onDrainEnd() {
        val remaining = activeDrains.decrementAndGet()
        if (remaining == 0 && testRunner == null && pendingImmediate.getAndSet(false)) {
            enqueueWork(0L, append = true)
        }
    }

    internal suspend fun enqueueFollowUp(delayMs: Long) {
        val clamped = delayMs.coerceAtLeast(0L)
        if (testRunner != null) {
            if (clamped == 0L) pendingImmediate.set(true)
            return
        }
        if (clamped > 0L) {
            val constraints = androidx.work.Constraints.Builder()
                .setRequiredNetworkType(androidx.work.NetworkType.CONNECTED)
                .build()
            val work = androidx.work.WorkManager.getInstance(context)
            enqueueDelayedWorkSuspend(work, constraints, clamped)
            return
        }
        enqueueWork(0L, append = true)
    }

    fun enqueue(delayMs: Long) {
        val clamped = delayMs.coerceAtLeast(0L)
        val inline = testRunner
        if (inline != null) {
            if (clamped > 0L) return
            if (activeDrains.get() > 0) {
                pendingImmediate.set(true)
                return
            }
            if (!inlineRunning.compareAndSet(false, true)) {
                pendingImmediate.set(true)
                return
            }
            try {
                do {
                    pendingImmediate.set(false)
                    inline()
                } while (pendingImmediate.getAndSet(false))
            } finally {
                inlineRunning.set(false)
            }
            return
        }
        if (clamped == 0L && activeDrains.get() > 0) {
            pendingImmediate.set(true)
            return
        }
        enqueueWork(clamped, append = false)
    }

    private fun enqueueWork(delayMs: Long, append: Boolean) {
        val constraints = androidx.work.Constraints.Builder()
            .setRequiredNetworkType(androidx.work.NetworkType.CONNECTED)
            .build()
        val work = androidx.work.WorkManager.getInstance(context)
        if (delayMs > 0L) {
            enqueueDelayedWork(work, constraints, delayMs)
            return
        }
        val builder = androidx.work.OneTimeWorkRequestBuilder<DeliveryWorker>()
            .setConstraints(constraints)
            .setInitialDelay(0L, TimeUnit.MILLISECONDS)
        val request = builder
            .setExpedited(androidx.work.OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .build()
        val policy = if (append) {
            androidx.work.ExistingWorkPolicy.APPEND_OR_REPLACE
        } else {
            androidx.work.ExistingWorkPolicy.KEEP
        }
        try {
            work.enqueueUniqueWork(NAME, policy, request)
        } catch (_: IllegalStateException) {
            val plain = androidx.work.OneTimeWorkRequestBuilder<DeliveryWorker>()
                .setConstraints(constraints)
                .setInitialDelay(0L, TimeUnit.MILLISECONDS)
                .build()
            work.enqueueUniqueWork(NAME, policy, plain)
        }
    }

    private suspend fun enqueueDelayedWorkSuspend(
        work: androidx.work.WorkManager,
        constraints: androidx.work.Constraints,
        delayMs: Long,
    ) {
        val existing = runCatching {
            val override = delayedWorkLookup
            if (override != null) {
                override(work)
            } else {
                withTimeoutOrNull(DELAYED_LOOKUP_TIMEOUT_MS) {
                    work.getWorkInfosForUniqueWorkFlow(DELAYED_NAME).first()
                }
            }
        }.getOrNull()
        applyDelayedWorkPolicy(work, constraints, delayMs, existing)
    }

    private fun enqueueDelayedWork(
        work: androidx.work.WorkManager,
        constraints: androidx.work.Constraints,
        delayMs: Long,
    ) {
        val existing = runCatching {
            work.getWorkInfosForUniqueWork(DELAYED_NAME).get(DELAYED_LOOKUP_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        }.getOrNull()
        applyDelayedWorkPolicy(work, constraints, delayMs, existing)
    }

    private fun applyDelayedWorkPolicy(
        work: androidx.work.WorkManager,
        constraints: androidx.work.Constraints,
        delayMs: Long,
        existing: List<androidx.work.WorkInfo>?,
    ) {
        val now = System.currentTimeMillis()
        val targetAt = now + delayMs
        val policy = chooseDelayedWorkPolicy(
            existing = existing,
            targetAt = targetAt,
            trackedScheduledAt = scheduledDelayedAtMs.get(),
        ) ?: return
        val request = androidx.work.OneTimeWorkRequestBuilder<DeliveryWorker>()
            .setConstraints(constraints)
            .setInitialDelay(delayMs, TimeUnit.MILLISECONDS)
            .build()
        work.enqueueUniqueWork(DELAYED_NAME, policy, request)
        if (policy == androidx.work.ExistingWorkPolicy.REPLACE) {
            scheduledDelayedAtMs.set(targetAt)
        } else {
            scheduledDelayedAtMs.accumulateAndGet(targetAt, ::minOf)
        }
    }

    companion object {
        const val NAME = "notibridge-drain"
        const val DELAYED_NAME = "notibridge-drain-delayed"
        private const val DELAYED_LOOKUP_TIMEOUT_MS = 200L

        internal fun chooseDelayedWorkPolicy(
            existing: List<androidx.work.WorkInfo>?,
            targetAt: Long,
            trackedScheduledAt: Long,
        ): androidx.work.ExistingWorkPolicy? {
            if (existing == null) {
                return androidx.work.ExistingWorkPolicy.APPEND_OR_REPLACE
            }
            val hasRunning = existing.any { it.state == androidx.work.WorkInfo.State.RUNNING }
            if (hasRunning) {
                return androidx.work.ExistingWorkPolicy.APPEND_OR_REPLACE
            }
            val activePending = existing.filter {
                it.state == androidx.work.WorkInfo.State.ENQUEUED || it.state == androidx.work.WorkInfo.State.BLOCKED
            }
            if (activePending.isNotEmpty()) {
                val earliestFromWm = activePending.minOfOrNull { info ->
                    val next = info.nextScheduleTimeMillis
                    if (next > 0L && next < Long.MAX_VALUE) next else Long.MAX_VALUE
                } ?: Long.MAX_VALUE
                val currentEarliest = minOf(trackedScheduledAt, earliestFromWm)
                if (targetAt >= currentEarliest) {
                    return null
                }
                return androidx.work.ExistingWorkPolicy.REPLACE
            }
            return androidx.work.ExistingWorkPolicy.REPLACE
        }
    }
}
