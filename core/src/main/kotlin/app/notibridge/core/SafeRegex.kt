package app.notibridge.core

import com.google.re2j.Matcher
import com.google.re2j.Pattern
import com.google.re2j.PatternSyntaxException
import java.util.LinkedHashMap

/**
 * Runs user regexes on RE2J's linear-time NFA engine (identical behavior on JVM and Android ART,
 * with zero reliance on java.util.regex / ICU or CharSequence.charAt() callbacks).
 * Compiled [Pattern] instances are cached in a bounded LRU cache.
 */
object SafeRegex {
    const val MAX_INPUT = 4_000
    const val MAX_PATTERN_LENGTH = 512
    const val MAX_CACHE_SIZE = 128
    const val MAX_REPEAT_COUNT = 200
    const val FAIL_CLOSED_MASK = "[MASKED]"

    enum class RegexOutcome { YES, NO, GAVE_UP }

    sealed interface ReplaceOutcome {
        data class Applied(val text: String) : ReplaceOutcome
        data object Failed : ReplaceOutcome
    }

    private data class CacheKey(val pattern: String, val flags: Int)

    private val cacheLock = Any()
    private val patternCache = object : LinkedHashMap<CacheKey, Pattern>(MAX_CACHE_SIZE, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<CacheKey, Pattern>?): Boolean {
            return size > MAX_CACHE_SIZE
        }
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
        return try {
            if (compiled.matcher(clipped).find()) RegexOutcome.YES else RegexOutcome.NO
        } catch (_: Throwable) {
            RegexOutcome.GAVE_UP
        }
    }

    fun replaceStrict(pattern: String, input: String, replacement: String): ReplaceOutcome {
        val clipped = clipSafely(input, MAX_INPUT)
        val compiled = compileOrNull(pattern, caseSensitive = true) ?: return ReplaceOutcome.Failed
        return try {
            ReplaceOutcome.Applied(compiled.matcher(clipped).replaceAll(replacement))
        } catch (_: IllegalArgumentException) {
            runCatching { ReplaceOutcome.Applied(compiled.matcher(clipped).replaceAll(Matcher.quoteReplacement(replacement))) }
                .getOrDefault(ReplaceOutcome.Failed)
        } catch (_: IndexOutOfBoundsException) {
            runCatching { ReplaceOutcome.Applied(compiled.matcher(clipped).replaceAll(Matcher.quoteReplacement(replacement))) }
                .getOrDefault(ReplaceOutcome.Failed)
        } catch (_: Throwable) {
            ReplaceOutcome.Failed
        }
    }

    fun replace(pattern: String, input: String, replacement: String): String {
        val clipped = clipSafely(input, MAX_INPUT)
        return when (val outcome = replaceStrict(pattern, clipped, replacement)) {
            is ReplaceOutcome.Applied -> outcome.text
            ReplaceOutcome.Failed -> if (clipped.isEmpty()) "" else failClosedText(replacement)
        }
    }

    /**
     * Text that replaces the whole body when a mask cannot run. Uses the rule's replacement only
     * when it is literal text; group references like `$1` have no match to fill, so they fall back.
     */
    fun failClosedText(replacement: String): String =
        if (replacement.isBlank() || replacement.contains('$') || replacement.contains('\\')) FAIL_CLOSED_MASK else replacement

    /**
     * Validates a user-authored regex pattern before saving or importing.
     * Returns null when valid and safe for RE2J, or an error code:
     * - "too_long": exceeds [MAX_PATTERN_LENGTH]
     * - "unsupported_syntax": uses lookaround or backreferences unsupported by RE2 linear engine
     * - "nested_quantifier": contains nested quantifiers or oversized repeat bounds
     * - "syntax": invalid RE2 syntax
     */
    fun validate(pattern: String): String? {
        if (pattern.length > MAX_PATTERN_LENGTH) return "too_long"
        if (hasUnsupportedRe2Syntax(pattern)) return "unsupported_syntax"
        if (hasNestedQuantifier(pattern)) return "nested_quantifier"
        if (exceedsRepeatBound(pattern)) return "nested_quantifier"
        return try {
            Pattern.compile(pattern)
            null
        } catch (_: PatternSyntaxException) {
            "syntax"
        } catch (_: Throwable) {
            "syntax"
        }
    }

    internal fun hasUnsupportedRe2Syntax(pattern: String): Boolean {
        var inCharClass = false
        var escaped = false
        var i = 0
        while (i < pattern.length) {
            val ch = pattern[i]
            if (escaped) {
                if (!inCharClass && ch in '1'..'9') return true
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
            if (ch == '[') {
                inCharClass = true
                i++
                continue
            }
            if (ch == '(' && i + 2 < pattern.length && pattern[i + 1] == '?') {
                val next = pattern[i + 2]
                if (next == '=' || next == '!') return true
                if (next == '<' && i + 3 < pattern.length && (pattern[i + 3] == '=' || pattern[i + 3] == '!')) {
                    return true
                }
            }
            i++
        }
        return false
    }

    internal fun exceedsRepeatBound(pattern: String): Boolean {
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
            if (ch == '[') {
                inCharClass = true
                i++
                continue
            }
            if (ch == '{') {
                val end = pattern.indexOf('}', i + 1)
                if (end != -1) {
                    val body = pattern.substring(i + 1, end)
                    val parts = body.split(',')
                    val nums = parts.mapNotNull { it.trim().takeIf(String::isNotEmpty)?.toIntOrNull() }
                    if (nums.any { it > MAX_REPEAT_COUNT }) return true
                }
            }
            i++
        }
        return false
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
        if (exceedsRepeatBound(pattern)) return null
        val flags = if (caseSensitive) 0 else Pattern.CASE_INSENSITIVE
        val key = CacheKey(pattern, flags)
        synchronized(cacheLock) {
            patternCache[key]?.let { return it }
        }
        val compiled = try {
            Pattern.compile(pattern, flags)
        } catch (_: PatternSyntaxException) {
            return null
        } catch (_: Throwable) {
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
