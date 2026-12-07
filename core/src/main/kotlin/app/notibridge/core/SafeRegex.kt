package app.notibridge.core

import java.util.LinkedHashMap
import java.util.regex.Pattern
import java.util.regex.PatternSyntaxException

/**
 * Runs a regex against a truncated input on the caller thread, using a deadline-checking
 * [CharSequence] wrapper so runaway backtracking aborts immediately without spawning threads.
 * Compiled [Pattern] instances are cached in a bounded LRU cache.
 */
object SafeRegex {
    const val MAX_INPUT = 4_000
    const val MAX_PATTERN_LENGTH = 512
    const val MAX_CACHE_SIZE = 128
    const val TIMEOUT_MS = 50L

    enum class RegexOutcome { YES, NO, GAVE_UP }

    private data class CacheKey(val pattern: String, val flags: Int)

    private val cacheLock = Any()
    private val patternCache = object : LinkedHashMap<CacheKey, Pattern>(MAX_CACHE_SIZE, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<CacheKey, Pattern>?): Boolean {
            return size > MAX_CACHE_SIZE
        }
    }

    private class RegexTimeoutException : RuntimeException(null, null, false, false)

    private class BoundedCharSequence(
        private val inner: CharSequence,
        private val deadlineNanos: Long,
    ) : CharSequence {
        private var checks = 0

        override val length: Int get() = inner.length

        override fun get(index: Int): Char {
            if ((++checks and 0x3F) == 0 && System.nanoTime() > deadlineNanos) {
                throw RegexTimeoutException()
            }
            return inner[index]
        }

        override fun subSequence(startIndex: Int, endIndex: Int): CharSequence {
            if (System.nanoTime() > deadlineNanos) throw RegexTimeoutException()
            return BoundedCharSequence(inner.subSequence(startIndex, endIndex), deadlineNanos)
        }

        override fun toString(): String = inner.toString()
    }

    /** Clips [text] to at most [maxLength] UTF-16 code units without splitting a surrogate pair. */
    fun clipSafely(text: String, maxLength: Int): String {
        if (text.length <= maxLength) return text
        if (maxLength <= 0) return ""
        var end = maxLength
        if (Character.isHighSurrogate(text[end - 1])) {
            end -= 1
        }
        return text.substring(0, end)
    }

    fun test(pattern: String, input: String, caseSensitive: Boolean): RegexOutcome {
        val compiled = compileOrNull(pattern, caseSensitive) ?: return RegexOutcome.GAVE_UP
        val clipped = clipSafely(input, MAX_INPUT)
        val bounded = BoundedCharSequence(clipped, System.nanoTime() + TIMEOUT_MS * 1_000_000L)
        return try {
            if (compiled.matcher(bounded).find()) RegexOutcome.YES else RegexOutcome.NO
        } catch (_: RegexTimeoutException) {
            RegexOutcome.GAVE_UP
        } catch (_: Throwable) {
            RegexOutcome.GAVE_UP
        }
    }

    fun replace(pattern: String, input: String, replacement: String): String {
        val clipped = clipSafely(input, MAX_INPUT)
        val compiled = compileOrNull(pattern, caseSensitive = true) ?: return clipped
        val bounded = BoundedCharSequence(clipped, System.nanoTime() + TIMEOUT_MS * 1_000_000L)
        return try {
            compiled.matcher(bounded).replaceAll(replacement)
        } catch (_: RegexTimeoutException) {
            clipped
        } catch (_: Throwable) {
            clipped
        }
    }

    /**
     * Validates a user-authored regex pattern before saving.
     * Returns null when valid, or an error reason when too long, syntactically invalid,
     * or containing nested quantifiers that risk catastrophic backtracking.
     */
    fun validate(pattern: String): String? {
        if (pattern.length > MAX_PATTERN_LENGTH) return "too_long"
        if (hasNestedQuantifier(pattern)) return "nested_quantifier"
        return try {
            Pattern.compile(pattern)
            null
        } catch (_: PatternSyntaxException) {
            "syntax"
        }
    }

    internal fun hasNestedQuantifier(pattern: String): Boolean {
        val groupHasQuantifier = ArrayList<Boolean>()
        var inCharClass = false
        var escaped = false
        var i = 0
        while (i < pattern.length) {
            val ch = pattern[i]
            if (escaped) {
                escaped = false
                i++
                continue
            }
            if (ch == '\\') {
                escaped = true
                i++
                continue
            }
            if (inCharClass) {
                if (ch == ']') inCharClass = false
                i++
                continue
            }
            when (ch) {
                '[' -> inCharClass = true
                '(' -> groupHasQuantifier.add(false)
                ')' -> {
                    val innerHadQuantifier = if (groupHasQuantifier.isNotEmpty()) {
                        groupHasQuantifier.removeAt(groupHasQuantifier.lastIndex)
                    } else {
                        false
                    }
                    val outerQuantified = isRepeatingQuantifierAt(pattern, i + 1)
                    if (innerHadQuantifier && outerQuantified) return true
                    if ((innerHadQuantifier || outerQuantified) && groupHasQuantifier.isNotEmpty()) {
                        groupHasQuantifier[groupHasQuantifier.lastIndex] = true
                    }
                }
                '*', '+' -> {
                    if (groupHasQuantifier.isNotEmpty()) {
                        groupHasQuantifier[groupHasQuantifier.lastIndex] = true
                    }
                }
                '{' -> {
                    if (isRepeatingBraceAt(pattern, i) && groupHasQuantifier.isNotEmpty()) {
                        groupHasQuantifier[groupHasQuantifier.lastIndex] = true
                    }
                }
            }
            i++
        }
        return false
    }

    private fun isRepeatingQuantifierAt(pattern: String, index: Int): Boolean {
        if (index >= pattern.length) return false
        return when (pattern[index]) {
            '*', '+' -> true
            '{' -> isRepeatingBraceAt(pattern, index)
            else -> false
        }
    }

    private fun isRepeatingBraceAt(pattern: String, start: Int): Boolean {
        val end = pattern.indexOf('}', start + 1)
        if (end == -1) return false
        val body = pattern.substring(start + 1, end)
        val comma = body.indexOf(',')
        return if (comma == -1) {
            val count = body.toIntOrNull() ?: return false
            count > 1
        } else {
            val min = body.substring(0, comma).toIntOrNull() ?: return false
            val maxPart = body.substring(comma + 1)
            if (maxPart.isEmpty()) return min >= 0
            val max = maxPart.toIntOrNull() ?: return false
            max > 1
        }
    }

    private fun compileOrNull(pattern: String, caseSensitive: Boolean): Pattern? {
        if (pattern.length > MAX_PATTERN_LENGTH) return null
        val flags = if (caseSensitive) 0 else (Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE)
        val key = CacheKey(pattern, flags)
        synchronized(cacheLock) {
            patternCache[key]?.let { return it }
        }
        val compiled = try {
            Pattern.compile(pattern, flags)
        } catch (_: PatternSyntaxException) {
            return null
        }
        synchronized(cacheLock) {
            patternCache[key] = compiled
        }
        return compiled
    }

    internal fun cacheSize(): Int = synchronized(cacheLock) { patternCache.size }

    internal fun clearCache() {
        synchronized(cacheLock) { patternCache.clear() }
    }
}
