package app.notibridge.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BackoffP1Test {
    @Test
    fun redirectsAreClassifiedAsImmediateDead() {
        for (code in listOf(301, 302, 307, 308)) {
            assertEquals("Expected DEAD for HTTP $code", SendOutcome.DEAD, Backoff.classify(AttemptResult(httpCode = code)))
        }
    }

    @Test
    fun retryAfterIsNeverShortenedByJitter() {
        val retryAfter = 30_000L
        val low = Backoff.delayAfterFailure(failedAttempt = 1, retryAfterMs = retryAfter, jitterUnit = 0.0)!!
        val mid = Backoff.delayAfterFailure(failedAttempt = 1, retryAfterMs = retryAfter, jitterUnit = 0.5)!!
        val high = Backoff.delayAfterFailure(failedAttempt = 1, retryAfterMs = retryAfter, jitterUnit = 1.0)!!
        assertTrue("Expected delay >= Retry-After, got $low", low >= retryAfter)
        assertTrue("Expected delay >= Retry-After, got $mid", mid >= retryAfter)
        assertTrue("Expected upward jitter > Retry-After, got $high", high > retryAfter)
    }
}
