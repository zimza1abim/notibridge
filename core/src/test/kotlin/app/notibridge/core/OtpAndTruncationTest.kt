package app.notibridge.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OtpAndTruncationTest {
    @Test
    fun otpDoesNotOverMaskYearsPricesTimesOrPhoneNumbers() {
        val payment = "2026년 12월 7일 50000원 결제 완료 14:30 (12,500원 잔액)"
        assertFalse(OtpMasker.detected(payment))
        assertEquals(payment, OtpMasker.mask(payment))

        val phone = "연락처 010-1234-5678 1430에 만나요"
        assertFalse(OtpMasker.detected(phone))
        assertEquals(phone, OtpMasker.mask(phone))
    }

    @Test
    fun otpMasksNearKeywordsWhilePreservingPricesInSameMessage() {
        val mixed = "인증번호 [123456] 입력 후 50000원 결제를 진행하세요"
        assertTrue(OtpMasker.detected(mixed))
        val masked = OtpMasker.mask(mixed)
        assertEquals("인증번호 [[OTP]] 입력 후 50000원 결제를 진행하세요", masked)
    }

    @Test
    fun titleAndSenderOtpsAreDetectedAndMasked() {
        val incoming = Incoming(
            packageName = "com.bank.app",
            title = "인증번호 482910",
            sender = "OTP 991122",
            body = "화면에 입력하세요",
        )
        val rule = Rule(
            id = "r1",
            name = "Bank",
            scopeKind = ScopeKind.APP,
            scopePackages = listOf("com.bank.app"),
            otpPolicy = OtpPolicy.MASK,
            destinationId = "d1",
        )
        val eval = RuleEngine.evaluate(listOf(rule), incoming, 1_000L).single()
        assertTrue(eval.otpDetected)
        assertTrue(eval.masked)
        assertEquals("인증번호 [OTP]", eval.title)
        assertEquals("OTP [OTP]", eval.sender)
        assertFalse(eval.title.contains("482910"))
    }

    @Test
    fun customMaskPreservesTruncatedFlagAndSurrogatePairs() {
        // Put an emoji (2 UTF-16 code units: high+low surrogate) straddling index 3999..4000.
        val body = "a".repeat(3_999) + "😊" + "secret"
        val incoming = Incoming(
            packageName = "com.example.chat",
            title = "Chat",
            sender = "Alice",
            body = body,
        )
        val rule = Rule(
            id = "r-mask",
            name = "Mask",
            scopeKind = ScopeKind.APP,
            scopePackages = listOf("com.example.chat"),
            masks = listOf(MaskRule("secret", "[redacted]")),
            destinationId = "d1",
        )
        val eval = RuleEngine.evaluate(listOf(rule), incoming, 1_000L).single()
        assertTrue("truncated flag must be true when input > 4000 even with mask rules", eval.truncated)
        assertEquals(3_999, eval.body.length)
        assertFalse("Must not end with dangling high surrogate", Character.isHighSurrogate(eval.body.last()))
    }
}
