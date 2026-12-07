package app.notibridge.core

import java.security.SecureRandom

object Ulid {
    private const val ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"
    private val random = SecureRandom()

    fun generate(timeMs: Long = System.currentTimeMillis(), entropy: ByteArray = randomEntropy()): String {
        require(entropy.size >= 10) { "entropy" }
        val chars = CharArray(26)
        chars[0] = ALPHABET[((timeMs ushr 45) and 31).toInt()]
        chars[1] = ALPHABET[((timeMs ushr 40) and 31).toInt()]
        chars[2] = ALPHABET[((timeMs ushr 35) and 31).toInt()]
        chars[3] = ALPHABET[((timeMs ushr 30) and 31).toInt()]
        chars[4] = ALPHABET[((timeMs ushr 25) and 31).toInt()]
        chars[5] = ALPHABET[((timeMs ushr 20) and 31).toInt()]
        chars[6] = ALPHABET[((timeMs ushr 15) and 31).toInt()]
        chars[7] = ALPHABET[((timeMs ushr 10) and 31).toInt()]
        chars[8] = ALPHABET[((timeMs ushr 5) and 31).toInt()]
        chars[9] = ALPHABET[(timeMs and 31).toInt()]
        val e = entropy
        fun b(i: Int) = e[i].toInt() and 0xFF
        chars[10] = ALPHABET[b(0) ushr 3]
        chars[11] = ALPHABET[((b(0) shl 2) or (b(1) ushr 6)) and 31]
        chars[12] = ALPHABET[(b(1) ushr 1) and 31]
        chars[13] = ALPHABET[((b(1) shl 4) or (b(2) ushr 4)) and 31]
        chars[14] = ALPHABET[((b(2) shl 1) or (b(3) ushr 7)) and 31]
        chars[15] = ALPHABET[(b(3) ushr 2) and 31]
        chars[16] = ALPHABET[((b(3) shl 3) or (b(4) ushr 5)) and 31]
        chars[17] = ALPHABET[b(4) and 31]
        chars[18] = ALPHABET[b(5) ushr 3]
        chars[19] = ALPHABET[((b(5) shl 2) or (b(6) ushr 6)) and 31]
        chars[20] = ALPHABET[(b(6) ushr 1) and 31]
        chars[21] = ALPHABET[((b(6) shl 4) or (b(7) ushr 4)) and 31]
        chars[22] = ALPHABET[((b(7) shl 1) or (b(8) ushr 7)) and 31]
        chars[23] = ALPHABET[(b(8) ushr 2) and 31]
        chars[24] = ALPHABET[((b(8) shl 3) or (b(9) ushr 5)) and 31]
        chars[25] = ALPHABET[b(9) and 31]
        return String(chars)
    }

    private fun randomEntropy(): ByteArray = ByteArray(10).also { random.nextBytes(it) }
}
