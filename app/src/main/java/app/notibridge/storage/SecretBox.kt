package app.notibridge.storage

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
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
class AndroidKeystoreSecretBox(
    private val alias: String = "notibridge.master",
) : SecretBox {
    private val store: KeyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    override fun encrypt(plain: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val iv = cipher.iv
        val body = cipher.doFinal(plain)
        return iv + body
    }

    override fun decrypt(cipher: ByteArray): ByteArray {
        require(cipher.size > IV_LEN)
        val iv = cipher.copyOfRange(0, IV_LEN)
        val body = cipher.copyOfRange(IV_LEN, cipher.size)
        val aes = Cipher.getInstance(TRANSFORMATION)
        aes.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv))
        return aes.doFinal(body)
    }

    private fun key(): SecretKey {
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
