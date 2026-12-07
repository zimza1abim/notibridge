package app.notibridge.core

/**
 * Runs a regex against a truncated input. If the pattern is invalid or does not finish
 * in time, the result is [RegexOutcome.GAVE_UP] and the caller fails the condition closed.
 * A runaway match is left on a daemon thread so the pipeline can move on.
 */
object SafeRegex {
    const val MAX_INPUT = 4_000
    const val TIMEOUT_MS = 50L

    enum class RegexOutcome { YES, NO, GAVE_UP }

    fun test(pattern: String, input: String, caseSensitive: Boolean): RegexOutcome {
        val flags = if (caseSensitive) emptySet() else setOf(RegexOption.IGNORE_CASE)
        val result = runBounded<Boolean> {
            Regex(pattern, flags).containsMatchIn(input.take(MAX_INPUT))
        }
        return when (result) {
            null -> RegexOutcome.GAVE_UP
            true -> RegexOutcome.YES
            false -> RegexOutcome.NO
        }
    }

    fun replace(pattern: String, input: String, replacement: String): String {
        val clipped = input.take(MAX_INPUT)
        val result = runBounded<String> {
            Regex(pattern).replace(clipped, replacement)
        }
        return result ?: clipped
    }

    private fun <T> runBounded(block: () -> T): T? {
        val box = arrayOfNulls<Any>(1)
        val present = booleanArrayOf(false)
        var thrown = false
        val thread = Thread {
            try {
                box[0] = block()
                present[0] = true
            } catch (_: Throwable) {
                thrown = true
            }
        }
        thread.isDaemon = true
        thread.name = "notibridge-regex"
        thread.start()
        thread.join(TIMEOUT_MS)
        if (thread.isAlive || thrown || !present[0]) return null
        @Suppress("UNCHECKED_CAST")
        return box[0] as T
    }
}
