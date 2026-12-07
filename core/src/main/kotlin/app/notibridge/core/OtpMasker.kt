package app.notibridge.core

object OtpMasker {
    const val TOKEN = "[OTP]"
    private val run = Regex("\\d{4,8}")

    fun detected(body: String): Boolean = run.containsMatchIn(body)

    /** Replaces every contiguous 4–8 digit run. Longer runs are peeled until none of that length remain. */
    fun mask(body: String): String {
        var current = body
        var guard = 0
        while (run.containsMatchIn(current) && guard < 8) {
            current = run.replace(current, TOKEN)
            guard++
        }
        return current
    }
}
