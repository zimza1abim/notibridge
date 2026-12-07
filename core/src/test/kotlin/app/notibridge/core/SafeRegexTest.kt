package app.notibridge.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class SafeRegexTest {
    @Before
    fun setUp() {
        SafeRegex.clearCache()
    }

    @Test
    fun catastrophicPatternsFinishInLinearTimeOnRe2jWithoutBacktracking() {
        val longInput = "a".repeat(3_500) + "!"
        val patterns = listOf("(a|aa){1,40}b", "(a+)+$", "([a-z]+)+b")
        val beforeThreads = Thread.getAllStackTraces().keys.count { it.name.contains("notibridge-regex") }
        assertEquals(0, beforeThreads)

        val started = System.nanoTime()
        for (pattern in patterns) {
            repeat(5) {
                val outcome = SafeRegex.test(pattern, longInput, caseSensitive = true)
                assertEquals("Pattern $pattern should not match", SafeRegex.RegexOutcome.NO, outcome)
            }
        }
        val elapsedMs = (System.nanoTime() - started) / 1_000_000

        val afterThreads = Thread.getAllStackTraces().keys.count { it.name.contains("notibridge-regex") }
        assertEquals(0, afterThreads)
        assertTrue("Expected linear-time completion across 15 runs, took ${elapsedMs}ms", elapsedMs < 1_000)
    }

    @Test
    fun catastrophicReplaceFinishesQuicklyAndPreservesInputOnNoMatch() {
        val input = "a".repeat(2_000) + "!"
        val started = System.nanoTime()
        val result = SafeRegex.replace("(a|aa){1,40}b", input, "X")
        val elapsedMs = (System.nanoTime() - started) / 1_000_000
        assertEquals(input, result)
        assertTrue("Expected fast linear replace, took ${elapsedMs}ms", elapsedMs < 500)
        assertEquals(0, Thread.getAllStackTraces().keys.count { it.name.contains("notibridge-regex") })
    }

    @Test
    fun lruCacheReusesPatternsAndCapsSize() {
        assertEquals(0, SafeRegex.cacheSize())
        assertEquals(SafeRegex.RegexOutcome.YES, SafeRegex.test("hello", "hello world", caseSensitive = true))
        assertEquals(1, SafeRegex.cacheSize())
        assertEquals(SafeRegex.RegexOutcome.YES, SafeRegex.test("hello", "hello again", caseSensitive = true))
        assertEquals(1, SafeRegex.cacheSize())
        assertEquals(SafeRegex.RegexOutcome.YES, SafeRegex.test("hello", "HELLO", caseSensitive = false))
        assertEquals(2, SafeRegex.cacheSize())

        for (i in 0 until SafeRegex.MAX_CACHE_SIZE + 50) {
            SafeRegex.test("pat_$i", "pat_$i", caseSensitive = true)
        }
        assertEquals(SafeRegex.MAX_CACHE_SIZE, SafeRegex.cacheSize())
    }

    @Test
    fun validateRejectsLongInvalidUnsupportedAndNestedQuantifierPatterns() {
        assertNull(SafeRegex.validate("delivery|parcel"))
        assertNull(SafeRegex.validate("[a+]+"))
        assertNull(SafeRegex.validate("(foo|bar)+"))
        assertNull(SafeRegex.validate("\\d{4,8}"))

        assertEquals("too_long", SafeRegex.validate("a".repeat(SafeRegex.MAX_PATTERN_LENGTH + 1)))
        assertEquals("syntax", SafeRegex.validate("("))
        assertEquals("unsupported_syntax", SafeRegex.validate("(?=foo)bar"))
        assertEquals("unsupported_syntax", SafeRegex.validate("(?!ad).*"))
        assertEquals("unsupported_syntax", SafeRegex.validate("(?<=code:)\\d+"))
        assertEquals("unsupported_syntax", SafeRegex.validate("(foo)\\1"))
        assertEquals("nested_quantifier", SafeRegex.validate("(a+)+"))
        assertEquals("nested_quantifier", SafeRegex.validate("(a+)+$"))
        assertEquals("nested_quantifier", SafeRegex.validate("([a-z]*)*"))
        assertEquals("nested_quantifier", SafeRegex.validate("(a{2,})+"))
        assertEquals("nested_quantifier", SafeRegex.validate("a{1,500}"))
        assertNotNull(SafeRegex.validate("((a+)){2,}"))
    }

    @Test
    fun replaceFailsClosedWhenPatternCannotCompileInRe2j() {
        val secret = "Secret code:987654 do not share"
        assertEquals(SafeRegex.ReplaceOutcome.Failed, SafeRegex.replaceStrict("(?<=code:)\\d+", secret, "[SECRET]"))
        assertEquals("[SECRET]", SafeRegex.replace("(?<=code:)\\d+", secret, "[SECRET]"))
        assertEquals(SafeRegex.FAIL_CLOSED_MASK, SafeRegex.replace("(?<=code:)\\d+", secret, ""))
        assertEquals(SafeRegex.FAIL_CLOSED_MASK, SafeRegex.replace("(foo)\\1", secret, ""))
        assertEquals(SafeRegex.FAIL_CLOSED_MASK, SafeRegex.replace("(", secret, ""))
        assertEquals("", SafeRegex.replace("(?<=code:)\\d+", "", "[SECRET]"))
    }

    @Test
    fun failClosedTextUsesOnlyLiteralReplacements() {
        assertEquals("***", SafeRegex.failClosedText("***"))
        assertEquals(SafeRegex.FAIL_CLOSED_MASK, SafeRegex.failClosedText(""))
        assertEquals(SafeRegex.FAIL_CLOSED_MASK, SafeRegex.failClosedText("$1-***"))
        assertEquals(SafeRegex.FAIL_CLOSED_MASK, SafeRegex.replace("(?<=code:)\\d+", "code:123456", "$1"))
    }
}
