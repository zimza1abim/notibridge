package app.notibridge.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SimpleFilterTest {
    private fun sends(filter: SimpleFilter, title: String = "", body: String = "", sender: String = "") =
        RuleEngine.conditionsMatch(filter.toMatch(), Incoming("pkg", title, sender, body))

    @Test
    fun emptyFilterSendsEverything() {
        assertEquals(MatchExpr(), SimpleFilter().toMatch())
        assertTrue(sends(SimpleFilter(), "a", "b"))
    }

    @Test
    fun exceptWordBlocksOnlyWhereItIsLookedFor() {
        val anywhere = SimpleFilter(except = listOf(FilterWord("광고")))
        assertFalse(sends(anywhere, title = "(광고) 세일"))
        assertFalse(sends(anywhere, body = "광고입니다"))
        assertFalse(sends(anywhere, title = "단체방", sender = "광고봇", body = "안녕"))
        assertTrue(sends(anywhere, title = "엄마", body = "밥 먹자"))

        val title = SimpleFilter(except = listOf(FilterWord("광고", WordPlace.TITLE)))
        assertFalse(sends(title, title = "광고"))
        assertTrue(sends(title, title = "친구", body = "광고 봤어?"))

        val body = SimpleFilter(except = listOf(FilterWord("광고", WordPlace.BODY)))
        assertTrue(sends(body, title = "광고"))
        assertFalse(sends(body, body = "광고"))
    }

    @Test
    fun anyOnlyWordIsEnoughButExceptAlwaysWins() {
        val filter = SimpleFilter(
            only = listOf(FilterWord("입금"), FilterWord("Order", WordPlace.TITLE)),
            except = listOf(FilterWord("광고"), FilterWord("쿠폰", WordPlace.BODY)),
        )
        assertTrue(sends(filter, body = "입금 1,000원"))
        assertTrue(sends(filter, title = "your order"))
        assertFalse(sends(filter, body = "your order"))
        assertFalse(sends(filter, body = "입금 이벤트 쿠폰"))
        assertFalse(sends(filter, title = "광고 order"))
    }

    @Test
    fun storedFilterReadsBackTheSame() {
        val words = listOf(FilterWord("a"), FilterWord("b", WordPlace.TITLE), FilterWord("c", WordPlace.BODY))
        for (filter in listOf(
            SimpleFilter(),
            SimpleFilter(only = words),
            SimpleFilter(except = words),
            SimpleFilter(only = words, except = words.reversed()),
        )) {
            assertEquals(filter, SimpleFilter.fromMatch(filter.toMatch()))
        }
    }

    @Test
    fun rulesTheSimpleFormCannotShowAreLeftToTheExpertEditor() {
        fun match(vararg groups: List<Condition>) = MatchExpr(groups.map { MatchGroup(it) })
        val a = Condition(Field.BODY, Op.CONTAINS, "a")
        val b = Condition(Field.BODY, Op.CONTAINS, "b")
        val notC = Condition(Field.BODY, Op.NOT_CONTAINS, "c")
        assertNull(SimpleFilter.fromMatch(match(listOf(a, b))))
        assertNull(SimpleFilter.fromMatch(match(listOf(a, notC), listOf(b))))
        assertNull(SimpleFilter.fromMatch(match(listOf(a), emptyList())))
        assertNull(SimpleFilter.fromMatch(match(listOf(a.copy(op = Op.REGEX)))))
        assertNull(SimpleFilter.fromMatch(match(listOf(a.copy(caseSensitive = true)))))
        assertNull(SimpleFilter.fromMatch(match(listOf(a.copy(field = Field.SENDER)))))
        assertNull(SimpleFilter.fromMatch(match(listOf(a.copy(field = Field.CHANNEL_ID)))))
    }

    @Test
    fun typedWordsAreSplitTrimmedAndDeduplicated() {
        val start = listOf(FilterWord("광고", WordPlace.TITLE))
        assertEquals(start + FilterWord("무료 쿠폰"), start.plusTyped(" 광고, 무료 쿠폰 ,, 무료 쿠폰"))
        assertEquals(start, start.plusTyped("  "))
    }
}
