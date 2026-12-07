package app.notibridge.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RuleEngineTest {
    private val kakao = Incoming(
        packageName = "com.kakao.talk",
        title = "Club room",
        sender = "Club room",
        body = "See you at 7 tomorrow in front of the studio",
        category = "msg",
        channelId = "chat",
        isConversation = true,
        kind = EventKind.APP,
    )

    @Test
    fun emptyMatchMatchesEverythingInScope() {
        val rule = appRule(packages = listOf("com.kakao.talk"))
        val hits = RuleEngine.evaluate(listOf(rule), kakao, nowMs = 1_000)
        assertEquals(1, hits.size)
        assertEquals(kakao.body, hits[0].body)
        assertFalse(hits[0].dropped)
    }

    @Test
    fun outOfScopeDoesNotMatch() {
        val rule = appRule(packages = listOf("com.other"))
        assertTrue(RuleEngine.evaluate(listOf(rule), kakao, 1_000).isEmpty())
    }

    @Test
    fun messagingScopeIgnoresOrdinaryApps() {
        val rule = Rule(
            id = "m",
            name = "Messages",
            scopeKind = ScopeKind.MESSAGING,
            destinationId = "d",
        )
        assertTrue(RuleEngine.evaluate(listOf(rule), kakao, 1_000).isEmpty())
        val sms = kakao.copy(kind = EventKind.SMS, packageName = "configured.by.user")
        assertEquals(1, RuleEngine.evaluate(listOf(rule), sms, 1_000).size)
    }

    @Test
    fun orOfAndGroups() {
        val rule = appRule(packages = listOf("com.kakao.talk")).copy(
            match = MatchExpr(
                any = listOf(
                    MatchGroup(
                        all = listOf(
                            Condition(Field.BODY, Op.CONTAINS, "delivery"),
                            Condition(Field.TITLE, Op.NOT_REGEX, "^ad"),
                        ),
                    ),
                    MatchGroup(
                        all = listOf(Condition(Field.BODY, Op.REGEX, "studio")),
                    ),
                ),
            ),
        )
        assertEquals(1, RuleEngine.evaluate(listOf(rule), kakao, 1_000).size)
        val ad = kakao.copy(title = "ad", body = "delivery started")
        // First group fails the title regex negation, second group fails "studio".
        assertTrue(RuleEngine.evaluate(listOf(rule), ad, 1_000).isEmpty())
        val delivery = kakao.copy(title = "parcel", body = "the delivery has started")
        assertEquals(1, RuleEngine.evaluate(listOf(rule), delivery, 1_000).size)
    }

    @Test
    fun containsIsCaseInsensitiveUnlessAsked() {
        val incoming = kakao.copy(body = "OTP code")
        val loose = appRule(packages = listOf("com.kakao.talk")).copy(
            match = MatchExpr(any = listOf(MatchGroup(listOf(Condition(Field.BODY, Op.CONTAINS, "otp"))))),
        )
        assertEquals(1, RuleEngine.evaluate(listOf(loose), incoming, 1_000).size)
        val strict = loose.copy(
            match = MatchExpr(
                any = listOf(
                    MatchGroup(listOf(Condition(Field.BODY, Op.CONTAINS, "otp", caseSensitive = true))),
                ),
            ),
        )
        assertTrue(RuleEngine.evaluate(listOf(strict), incoming, 1_000).isEmpty())
    }

    @Test
    fun higherPriorityRunsFirstAndStopOnMatchHalts() {
        val low = appRule(id = "low", priority = 1, name = "low")
        val high = appRule(id = "high", priority = 20, name = "high").copy(stopOnMatch = true)
        val hits = RuleEngine.evaluate(listOf(low, high), kakao, 1_000)
        assertEquals(listOf("high"), hits.map { it.rule.id })
    }

    @Test
    fun bothRulesFireWhenNothingStops() {
        val a = appRule(id = "a", priority = 2)
        val b = appRule(id = "b", priority = 1)
        val hits = RuleEngine.evaluate(listOf(a, b), kakao, 1_000)
        assertEquals(listOf("a", "b"), hits.map { it.rule.id })
    }

    @Test
    fun cooldownSkipsTheRule() {
        val rule = appRule().copy(cooldownSec = 60)
        val hits = RuleEngine.evaluate(listOf(rule), kakao, nowMs = 50_000, lastMatchAtMs = { 10_000L })
        assertTrue(hits.isEmpty())
        val later = RuleEngine.evaluate(listOf(rule), kakao, nowMs = 80_000, lastMatchAtMs = { 10_000L })
        assertEquals(1, later.size)
    }

    @Test
    fun otpMaskReplacesFourToEightDigits() {
        val incoming = kakao.copy(body = "Verification code 135790 please enter it 15881234")
        val hits = RuleEngine.evaluate(listOf(appRule()), incoming, 1_000)
        assertEquals(1, hits.size)
        assertTrue(hits[0].otpDetected)
        assertTrue(hits[0].masked)
        assertFalse(Regex("\\d{4,8}").containsMatchIn(hits[0].body))
        assertTrue(hits[0].body.contains("[OTP]"))
    }

    @Test
    fun otpDropRemovesTheEvent() {
        val incoming = kakao.copy(body = "code 135790")
        val rule = appRule().copy(otpPolicy = OtpPolicy.DROP)
        val hits = RuleEngine.evaluate(listOf(rule), incoming, 1_000)
        assertTrue(hits.single().dropped)
        assertEquals("", hits.single().body)
    }

    @Test
    fun otpPassKeepsDigits() {
        val incoming = kakao.copy(body = "code 135790")
        val rule = appRule().copy(otpPolicy = OtpPolicy.PASS)
        val hits = RuleEngine.evaluate(listOf(rule), incoming, 1_000)
        assertTrue(hits.single().otpDetected)
        assertFalse(hits.single().masked)
        assertTrue(hits.single().body.contains("135790"))
    }

    @Test
    fun userMaskAndBodyExclusion() {
        val rule = appRule().copy(
            masks = listOf(MaskRule("studio", "[place]")),
            includeBody = false,
        )
        val hits = RuleEngine.evaluate(listOf(rule), kakao, 1_000)
        assertEquals("", hits.single().body)
    }

    @Test
    fun invalidRegexDoesNotMatch() {
        val rule = appRule().copy(
            match = MatchExpr(
                any = listOf(MatchGroup(listOf(Condition(Field.BODY, Op.REGEX, "(")))),
            ),
        )
        assertTrue(RuleEngine.evaluate(listOf(rule), kakao, 1_000).isEmpty())
    }

    @Test
    fun catastrophicRegexGivesUp() {
        val input = kakao.copy(body = "a".repeat(28) + "!")
        val rule = appRule().copy(
            match = MatchExpr(
                any = listOf(MatchGroup(listOf(Condition(Field.BODY, Op.REGEX, "(a+)+$")))),
            ),
        )
        val started = System.nanoTime()
        val hits = RuleEngine.evaluate(listOf(rule), input, 1_000)
        val elapsedMs = (System.nanoTime() - started) / 1_000_000
        assertTrue(hits.isEmpty())
        assertTrue("regex ran too long: ${elapsedMs}ms", elapsedMs < 2_000)
    }

    @Test
    fun bodyIsTruncatedAtFourThousand() {
        val incoming = kakao.copy(body = "a".repeat(4_050))
        val hits = RuleEngine.evaluate(listOf(appRule()), incoming, 1_000)
        assertEquals(4_000, hits.single().body.length)
        assertTrue(hits.single().truncated)
    }

    @Test
    fun uncompilableMaskRegexFailsClosedWithoutLeakingPlaintext() {
        val incoming = kakao.copy(body = "Secret pin:987654 do not share")
        val ruleWithReplacement = appRule().copy(
            otpPolicy = OtpPolicy.PASS,
            masks = listOf(MaskRule("(?<=pin:)\\d+", "[REDACTED]")),
        )
        val hit1 = RuleEngine.evaluate(listOf(ruleWithReplacement), incoming, 1_000).single()
        assertEquals("[REDACTED]", hit1.body)
        assertTrue(hit1.masked)
        assertFalse(hit1.body.contains("987654"))

        val ruleWithBlankReplacement = appRule().copy(
            otpPolicy = OtpPolicy.PASS,
            masks = listOf(MaskRule("(?<=pin:)\\d+", "")),
        )
        val hit2 = RuleEngine.evaluate(listOf(ruleWithBlankReplacement), incoming, 1_000).single()
        assertEquals(SafeRegex.FAIL_CLOSED_MASK, hit2.body)
        assertTrue(hit2.masked)
        assertFalse(hit2.body.contains("987654"))
    }

    private fun appRule(
        id: String = "r",
        priority: Int = 0,
        name: String = "Rule",
        packages: List<String> = listOf("com.kakao.talk"),
    ) = Rule(
        id = id,
        name = name,
        priority = priority,
        scopeKind = ScopeKind.APP,
        scopePackages = packages,
        destinationId = "d",
    )
}
