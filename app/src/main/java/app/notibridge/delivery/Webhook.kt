package app.notibridge.delivery

import app.notibridge.core.AttemptResult
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException

data class WireResult(
    val attempt: AttemptResult,
    val snippet: String?,
    val errorClass: String?,
    val durationMs: Long,
)

class WebhookClient(
    private val clients: () -> OkHttpClient,
) {
    fun send(
        url: String,
        method: String,
        body: ByteArray,
        headers: Map<String, String>,
        timeoutMs: Int,
    ): WireResult {
        val started = System.nanoTime()
        val parsedUrl = WebhookRequests.parseHttpsUrl(url) ?: return WireResult(
            attempt = AttemptResult(httpCode = 400),
            snippet = null,
            errorClass = "config",
            durationMs = 0,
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
            return WireResult(
                attempt = AttemptResult(httpCode = 400),
                snippet = error.message?.take(200),
                errorClass = "config",
                durationMs = elapsed(started),
            )
        }
        val client = try {
            clients().newBuilder()
                .callTimeout(timeoutMs.toLong(), TimeUnit.MILLISECONDS)
                .connectTimeout(timeoutMs.toLong(), TimeUnit.MILLISECONDS)
                .readTimeout(timeoutMs.toLong(), TimeUnit.MILLISECONDS)
                .followRedirects(false)
                .followSslRedirects(false)
                .build()
        } catch (error: Exception) {
            return WireResult(
                attempt = AttemptResult(httpCode = 400),
                snippet = error.message?.take(200),
                errorClass = "config",
                durationMs = elapsed(started),
            )
        }
        return try {
            client.newCall(request).execute().use { response ->
                val snippet = response.body?.string()?.take(200)
                val retryAfter = parseRetryAfter(response.header("Retry-After"))
                val errorClass = if (response.isSuccessful) null else "http"
                WireResult(
                    attempt = AttemptResult(
                        httpCode = response.code,
                        retryAfterMs = retryAfter,
                    ),
                    snippet = snippet,
                    errorClass = errorClass,
                    durationMs = elapsed(started),
                )
            }
        } catch (error: SocketTimeoutException) {
            WireResult(AttemptResult(timedOut = true), null, "timeout", elapsed(started))
        } catch (error: InterruptedIOException) {
            WireResult(AttemptResult(timedOut = true), null, "timeout", elapsed(started))
        } catch (error: SSLException) {
            WireResult(AttemptResult(networkError = true), null, "tls", elapsed(started))
        } catch (error: Exception) {
            WireResult(AttemptResult(networkError = true), null, "network", elapsed(started))
        }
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
        const val USER_AGENT = "NotiBridge/0.1.0"
    }
}

class DrainScheduler(
    private val context: android.content.Context,
) {
    @Volatile
    var testRunner: (() -> Unit)? = null

    private val inlineRunning = java.util.concurrent.atomic.AtomicBoolean(false)

    fun enqueue(delayMs: Long) {
        val inline = testRunner
        if (inline != null) {
            if (delayMs > 0L) return
            if (!inlineRunning.compareAndSet(false, true)) return
            try {
                inline()
            } finally {
                inlineRunning.set(false)
            }
            return
        }
        val constraints = androidx.work.Constraints.Builder()
            .setRequiredNetworkType(androidx.work.NetworkType.CONNECTED)
            .build()
        val builder = androidx.work.OneTimeWorkRequestBuilder<DeliveryWorker>()
            .setConstraints(constraints)
            .setInitialDelay(delayMs.coerceAtLeast(0L), java.util.concurrent.TimeUnit.MILLISECONDS)
        val request = if (delayMs <= 0L) {
            builder.setExpedited(androidx.work.OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST).build()
        } else {
            builder.build()
        }
        val work = androidx.work.WorkManager.getInstance(context)
        try {
            work.enqueueUniqueWork(NAME, androidx.work.ExistingWorkPolicy.REPLACE, request)
        } catch (_: IllegalStateException) {
            val plain = androidx.work.OneTimeWorkRequestBuilder<DeliveryWorker>()
                .setConstraints(constraints)
                .setInitialDelay(delayMs.coerceAtLeast(0L), java.util.concurrent.TimeUnit.MILLISECONDS)
                .build()
            work.enqueueUniqueWork(NAME, androidx.work.ExistingWorkPolicy.REPLACE, plain)
        }
    }

    companion object {
        const val NAME = "notibridge-drain"
    }
}
