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
    fun catastrophicPatternAbortsOnCallerThreadWithoutLeakingThreads() {
        val input = "a".repeat(40) + "!"
        val pattern = "(a|aa){1,40}b"
        val beforeThreads = Thread.getAllStackTraces().keys.count { it.name.contains("notibridge-regex") }
        assertEquals(0, beforeThreads)

        val started = System.nanoTime()
        repeat(5) {
            val outcome = SafeRegex.test(pattern, input, caseSensitive = true)
            assertEquals(SafeRegex.RegexOutcome.GAVE_UP, outcome)
        }
        val elapsedMs = (System.nanoTime() - started) / 1_000_000

        val afterThreads = Thread.getAllStackTraces().keys.count { it.name.contains("notibridge-regex") }
        assertEquals(0, afterThreads)
        assertTrue("Expected bounded abort across 5 runs, took ${elapsedMs}ms", elapsedMs < 2_000)
    }

    @Test
    fun catastrophicReplaceReturnsClippedInputWithoutLeakingThreads() {
        val input = "a".repeat(40) + "!"
        val result = SafeRegex.replace("(a|aa){1,40}b", input, "X")
        assertEquals(input, result)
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
    fun validateRejectsLongInvalidAndNestedQuantifierPatterns() {
        assertNull(SafeRegex.validate("delivery|parcel"))
        assertNull(SafeRegex.validate("[a+]+"))
        assertNull(SafeRegex.validate("(foo|bar)+"))
        assertNull(SafeRegex.validate("\\d{4,8}"))

        assertEquals("too_long", SafeRegex.validate("a".repeat(SafeRegex.MAX_PATTERN_LENGTH + 1)))
        assertEquals("syntax", SafeRegex.validate("("))
        assertEquals("nested_quantifier", SafeRegex.validate("(a+)+"))
        assertEquals("nested_quantifier", SafeRegex.validate("([a-z]*)*"))
        assertEquals("nested_quantifier", SafeRegex.validate("(a{2,})+"))
        assertNotNull(SafeRegex.validate("((a+)){2,}"))
    }
}
