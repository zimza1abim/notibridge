package app.notibridge.core

import java.util.Locale

object OtpMasker {
    const val TOKEN = "[OTP]"

    private val digitRun = Regex("(?<!\\d)\\d{4,8}(?!\\d)")

    private val koreanKeywords = listOf(
        "인증",
        "보안코드",
        "확인번호",
        "승인번호",
        "일회용",
        "비밀번호",
        "본인확인",
        "보안번호",
        "임시번호",
        "코드",
    )

    private val englishKeyword = Regex(
        "\\b(otp|code|verify|verification|passcode|pin|2fa|mfa|one[- ]time|auth|security|token)\\b",
        RegexOption.IGNORE_CASE,
    )

    private val nonOtpSuffixes = listOf("원", "달러", "엔", "유로", "년", "월", "일", "시", "분", "초", "%", "km", "krw", "usd")

    fun hasOtpContext(text: String): Boolean {
        if (text.isBlank()) return false
        if (koreanKeywords.any { text.contains(it) }) return true
        return englishKeyword.containsMatchIn(text)
    }

    fun detected(body: String, context: String = body): Boolean {
        if (!hasOtpContext(context)) return false
        return digitRun.findAll(body).any { match -> isCandidateOtp(body, match) }
    }

    /**
     * Masks 4–8 digit OTP codes only when the notification context contains an OTP keyword,
     * avoiding false positives on years, prices, times, and phone numbers.
     */
    fun mask(body: String, context: String = body): String {
        if (!hasOtpContext(context)) return body
        return digitRun.replace(body) { match ->
            if (isCandidateOtp(body, match)) TOKEN else match.value
        }
    }

    private fun isCandidateOtp(text: String, match: MatchResult): Boolean {
        val start = match.range.first
        val end = match.range.last + 1
        val prev = if (start > 0) text[start - 1] else ' '
        val next = if (end < text.length) text[end] else ' '
        // Comma-grouped amounts (e.g. 50,000) or clock times (14:30) or hyphenated phone numbers (010-1234-5678).
        if (prev == ',' || next == ',') return false
        if (prev == ':' || next == ':') return false
        if ((prev == '-' && start >= 2 && text[start - 2].isDigit()) ||
            (next == '-' && end + 1 < text.length && text[end + 1].isDigit())
        ) {
            return false
        }
        val tail = text.substring(end).trimStart().lowercase(Locale.ROOT)
        if (nonOtpSuffixes.any { tail.startsWith(it) }) return false
        return true
    }
}
