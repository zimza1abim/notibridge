package app.notibridge.core

import java.security.MessageDigest
import java.text.Normalizer

object Dedupe {
    const val WINDOW_MS = 30_000L

    fun normalizeBody(body: String): String {
        val nfkc = Normalizer.normalize(body, Normalizer.Form.NFKC)
        return nfkc.trim().replace(Regex("\\s+"), " ")
    }

    fun bucket(postedAtMs: Long, windowMs: Long = WINDOW_MS): Long {
        if (windowMs <= 0L) return postedAtMs
        return Math.floorDiv(postedAtMs, windowMs)
    }

    fun key(
        packageName: String,
        conversationKey: String,
        sender: String,
        body: String,
        postedAtMs: Long,
        windowMs: Long = WINDOW_MS,
    ): String {
        val material = listOf(
            packageName,
            conversationKey,
            sender,
            normalizeBody(body),
            bucket(postedAtMs, windowMs).toString(),
        ).joinToString("\u001f")
        val digest = MessageDigest.getInstance("SHA-256").digest(material.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    /** Content-only hash used for general notification last-seen comparison per sbnKey. */
    fun contentHash(
        packageName: String,
        conversationKey: String,
        sender: String,
        title: String,
        body: String,
    ): String {
        val material = listOf(
            packageName,
            conversationKey,
            sender.trim(),
            title.trim(),
            normalizeBody(body),
        ).joinToString("\u001f")
        val digest = MessageDigest.getInstance("SHA-256").digest(material.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    /** Exact-timestamp event key without fixed 30s time buckets. */
    fun exactKey(
        packageName: String,
        conversationKey: String,
        sender: String,
        body: String,
        postedAtMs: Long,
    ): String = key(
        packageName = packageName,
        conversationKey = conversationKey,
        sender = sender,
        body = body,
        postedAtMs = postedAtMs,
        windowMs = 0L,
    )
}
