package app.notibridge.core

object Backoff {
    /** Wait after failure 1..8, in seconds. Failure 9 is dead. */
    val BASE_SECONDS: LongArray = longArrayOf(10, 30, 120, 600, 1_800, 3_600, 10_800, 21_600)

    const val MAX_ATTEMPTS = 9
    const val MAX_AGE_MS = 24L * 60L * 60L * 1_000L

    private val permanent = setOf(400, 404, 405, 410, 413, 415, 422)

    fun delayAfterFailure(failedAttempt: Int, retryAfterMs: Long?, jitterUnit: Double): Long? {
        if (failedAttempt >= MAX_ATTEMPTS) return null
        val index = failedAttempt - 1
        if (index !in BASE_SECONDS.indices) return null
        val baseMs = BASE_SECONDS[index] * 1_000L
        val chosen = maxOf(baseMs, retryAfterMs ?: 0L)
        val jittered = jitter(chosen, jitterUnit)
        return if (retryAfterMs != null) maxOf(retryAfterMs, jittered) else jittered
    }

    fun jitter(baseMs: Long, unit: Double): Long {
        val clamped = unit.coerceIn(0.0, 1.0)
        val factor = 0.8 + clamped * 0.4
        return (baseMs * factor).toLong()
    }

    fun classify(result: AttemptResult): SendOutcome {
        if (result.networkError || result.timedOut) return SendOutcome.RETRY
        val code = result.httpCode ?: return SendOutcome.RETRY
        return when {
            code in 200..299 -> SendOutcome.SENT
            code in 300..399 -> SendOutcome.DEAD
            code == 401 || code == 403 -> SendOutcome.AUTH_PAUSE
            code == 408 || code == 429 -> SendOutcome.RETRY
            code in permanent -> SendOutcome.DEAD
            code in 500..599 -> SendOutcome.RETRY
            else -> SendOutcome.RETRY
        }
    }

    fun agedOut(postedAtMs: Long, nowMs: Long): Boolean = nowMs - postedAtMs >= MAX_AGE_MS

    /** True when the next wait would land after the 24h budget. */
    fun delayExceedsBudget(postedAtMs: Long, nowMs: Long, delayMs: Long): Boolean {
        return nowMs + delayMs > postedAtMs + MAX_AGE_MS
    }
}

data class CapDecision(
    val send: Boolean,
    val retryAtMs: Long?,
    val becauseCap: Boolean = false,
)

object DestinationLimits {
    fun decide(
        nowMs: Long,
        recentSentAt: List<Long>,
        cooldownSec: Int,
        lastSentAtMs: Long?,
        hourlyCap: Int,
    ): CapDecision {
        if (lastSentAtMs != null && cooldownSec > 0) {
            val readyAt = lastSentAtMs + cooldownSec * 1_000L
            if (nowMs < readyAt) return CapDecision(send = false, retryAtMs = readyAt)
        }
        if (hourlyCap > 0) {
            val windowStart = nowMs - 3_600_000L
            val inWindow = recentSentAt.filter { it >= windowStart }
            if (inWindow.size >= hourlyCap) {
                val oldest = inWindow.minOrNull() ?: nowMs
                return CapDecision(send = false, retryAtMs = oldest + 3_600_000L, becauseCap = true)
            }
        }
        return CapDecision(send = true, retryAtMs = null)
    }
}

object SummaryPlanner {
    fun shouldEmit(overCapCount: Int, summaryAlreadySent: Boolean): Boolean {
        return overCapCount > 0 && !summaryAlreadySent
    }
}
