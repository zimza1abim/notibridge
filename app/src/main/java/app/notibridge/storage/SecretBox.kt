package app.notibridge.storage

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.ProviderException
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

interface SecretBox {
    fun encrypt(plain: ByteArray): ByteArray
    fun decrypt(cipher: ByteArray): ByteArray

    fun encryptText(value: String): ByteArray = encrypt(value.toByteArray(Charsets.UTF_8))

    fun decryptText(cipher: ByteArray): String = decrypt(cipher).toString(Charsets.UTF_8)
}

/**
 * AES-256-GCM with a non-exportable Android Keystore key.
 * Stored blob is 12-byte IV followed by ciphertext and tag.
 * User authentication is off so a background send can decrypt.
 */
class AndroidKeystoreSecretBox internal constructor(
    private val alias: String,
    private val keyLoader: (() -> SecretKey)?,
) : SecretBox {
    constructor(alias: String = "notibridge.master") : this(alias, null)

    private val keyLock = Any()

    @Volatile
    private var cachedKey: SecretKey? = null

    private val store: KeyStore by lazy {
        KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    }

    override fun encrypt(plain: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        val activeKey = key()
        return try {
            cipher.init(Cipher.ENCRYPT_MODE, activeKey)
            val iv = cipher.iv
            val body = cipher.doFinal(plain)
            iv + body
        } catch (error: Exception) {
            if (shouldInvalidate(error)) invalidateKey(activeKey)
            throw error
        }
    }

    override fun decrypt(cipher: ByteArray): ByteArray {
        require(cipher.size > IV_LEN)
        val iv = cipher.copyOfRange(0, IV_LEN)
        val body = cipher.copyOfRange(IV_LEN, cipher.size)
        val aes = Cipher.getInstance(TRANSFORMATION)
        val activeKey = key()
        return try {
            aes.init(Cipher.DECRYPT_MODE, activeKey, GCMParameterSpec(128, iv))
            aes.doFinal(body)
        } catch (error: Exception) {
            if (shouldInvalidate(error)) invalidateKey(activeKey)
            throw error
        }
    }

    private fun shouldInvalidate(error: Throwable): Boolean =
        (error is GeneralSecurityException && error !is AEADBadTagException) || error is ProviderException

    private fun invalidateKey(failedKey: SecretKey) {
        synchronized(keyLock) {
            if (cachedKey === failedKey) {
                cachedKey = null
            }
        }
    }

    private fun key(): SecretKey {
        cachedKey?.let { return it }
        return synchronized(keyLock) {
            cachedKey?.let { return@synchronized it }
            val loaded = keyLoader?.invoke() ?: loadOrCreateKeystoreKey()
            cachedKey = loaded
            loaded
        }
    }

    private fun loadOrCreateKeystoreKey(): SecretKey {
        val existing = store.getKey(alias, null) as? SecretKey
        if (existing != null) return existing
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        val spec = KeyGenParameterSpec.Builder(
            alias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)
            .setUserAuthenticationRequired(false)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }

    companion object {
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val IV_LEN = 12
    }
}

/** Same blob layout as the keystore box, for tests where Keystore is unavailable. */
class SoftwareSecretBox(
    seed: ByteArray = ByteArray(32) { index -> (index * 17 + 3).toByte() },
) : SecretBox {
    private val key: SecretKey = SecretKeySpec(seed.copyOf(32), "AES")

    override fun encrypt(plain: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        return cipher.iv + cipher.doFinal(plain)
    }

    override fun decrypt(cipher: ByteArray): ByteArray {
        require(cipher.size > 12)
        val aes = Cipher.getInstance("AES/GCM/NoPadding")
        aes.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, cipher.copyOfRange(0, 12)))
        return aes.doFinal(cipher.copyOfRange(12, cipher.size))
    }
}

fun Context.defaultSecretBox(): SecretBox = AndroidKeystoreSecretBox()
