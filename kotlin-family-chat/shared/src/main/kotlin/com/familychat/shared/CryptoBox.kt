package com.familychat.shared

import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * AES-256-GCM encryption box using a shared family key.
 * Messages and media attachments are encrypted on client/server endpoints
 * using per-family PBKDF2-HMAC-SHA256 derived keys.
 */
object CryptoBox {
    private const val ALGORITHM = "AES/GCM/NoPadding"
    private const val KEY_FACTORY_ALGO = "PBKDF2WithHmacSHA256"
    private const val GCM_TAG_BITS = 128
    private const val IV_BYTES = 12
    private const val STREAM_CHUNK_BYTES = 64 * 1024
    private const val ITERATIONS = 65_536
    private const val KEY_LENGTH_BITS = 256
    private const val MAX_KEY_CACHE_SIZE = 32
    private val LEGACY_FAMILY_SALT = "hearthchat-family-e2ee-salt-v1".toByteArray(StandardCharsets.UTF_8)
    private val random = SecureRandom()
    private val keyCache = ConcurrentHashMap<String, SecretKey>()

    data class EncryptedPayload(
        val ciphertext: String,
        val iv: String
    )

    fun deriveKey(passphrase: String, familyId: String = ""): SecretKey {
        val normalizedFamily = familyId.trim().lowercase()
        val cacheKey = sha256Hex("$normalizedFamily\u0000$passphrase")
        keyCache[cacheKey]?.let { return it }

        val salt = if (normalizedFamily.isNotEmpty()) {
            "hearthchat-family-e2ee-v2:$normalizedFamily".toByteArray(StandardCharsets.UTF_8)
        } else {
            LEGACY_FAMILY_SALT
        }
        val chars = passphrase.toCharArray()
        val spec = PBEKeySpec(
            chars,
            salt,
            ITERATIONS,
            KEY_LENGTH_BITS
        )
        val derived = try {
            val factory = SecretKeyFactory.getInstance(KEY_FACTORY_ALGO)
            val secret = factory.generateSecret(spec).encoded
            SecretKeySpec(secret, "AES")
        } finally {
            spec.clearPassword()
            chars.fill('\u0000')
        }
        if (keyCache.size >= MAX_KEY_CACHE_SIZE) {
            keyCache.clear()
        }
        keyCache[cacheKey] = derived
        return derived
    }

    fun deriveLegacyKey(passphrase: String): SecretKey = deriveKey(passphrase, "")

    fun encrypt(plaintext: String, key: SecretKey): EncryptedPayload {
        val iv = ByteArray(IV_BYTES)
        random.nextBytes(iv)
        val cipher = Cipher.getInstance(ALGORITHM)
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
        val encrypted = cipher.doFinal(plaintext.toByteArray(StandardCharsets.UTF_8))
        val encoder = Base64.getEncoder()
        return EncryptedPayload(
            ciphertext = encoder.encodeToString(encrypted),
            iv = encoder.encodeToString(iv)
        )
    }

    fun decrypt(ciphertextBase64: String, ivBase64: String, key: SecretKey): Result<String> =
        runCatching {
            val decoder = Base64.getDecoder()
            val iv = decoder.decode(ivBase64)
            val encrypted = decoder.decode(ciphertextBase64)
            val cipher = Cipher.getInstance(ALGORITHM)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
            val plainBytes = cipher.doFinal(encrypted)
            String(plainBytes, StandardCharsets.UTF_8)
        }

    fun encryptBytes(plainBytes: ByteArray, key: SecretKey): ByteArray {
        val iv = ByteArray(IV_BYTES)
        random.nextBytes(iv)
        val cipher = Cipher.getInstance(ALGORITHM)
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
        val encrypted = cipher.doFinal(plainBytes)
        val combined = ByteArray(1 + iv.size + encrypted.size)
        combined[0] = iv.size.toByte()
        System.arraycopy(iv, 0, combined, 1, iv.size)
        System.arraycopy(encrypted, 0, combined, 1 + iv.size, encrypted.size)
        return combined
    }

    fun decryptBytes(combined: ByteArray, key: SecretKey): Result<ByteArray> = runCatching {
        require(combined.size > 1 + IV_BYTES) { "加密媒体数据格式无效" }
        val ivLen = combined[0].toInt() and 0xFF
        require(ivLen in 12..16 && combined.size > 1 + ivLen) { "加密媒体 IV 长度无效" }
        val iv = combined.copyOfRange(1, 1 + ivLen)
        val encrypted = combined.copyOfRange(1 + ivLen, combined.size)
        val cipher = Cipher.getInstance(ALGORITHM)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
        cipher.doFinal(encrypted)
    }

    fun encryptFile(input: File, output: File, key: SecretKey): Result<Long> = runCatching {
        require(input.exists() && input.isFile && input.length() > 0L) { "待加密媒体文件不存在" }
        val iv = ByteArray(IV_BYTES)
        random.nextBytes(iv)
        val cipher = Cipher.getInstance(ALGORITHM)
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
        output.parentFile?.mkdirs()
        FileOutputStream(output).use { out ->
            out.write(iv.size)
            out.write(iv)
            FileInputStream(input).use { inp ->
                val buf = ByteArray(STREAM_CHUNK_BYTES)
                while (true) {
                    val n = inp.read(buf)
                    if (n <= 0) break
                    cipher.update(buf, 0, n)?.takeIf { it.isNotEmpty() }?.let { out.write(it) }
                }
            }
            val finalBytes = cipher.doFinal()
            if (finalBytes.isNotEmpty()) out.write(finalBytes)
        }
        output.length()
    }.onFailure {
        runCatching { output.delete() }
    }

    fun decryptFile(input: File, output: File, key: SecretKey): Result<Long> = runCatching {
        require(input.exists() && input.isFile && input.length() > 1 + IV_BYTES) { "加密媒体文件无效" }
        output.parentFile?.mkdirs()
        FileInputStream(input).use { inp ->
            val ivLen = inp.read()
            require(ivLen in 12..16) { "加密媒体 IV 长度无效" }
            val iv = ByteArray(ivLen)
            var readIv = 0
            while (readIv < ivLen) {
                val r = inp.read(iv, readIv, ivLen - readIv)
                require(r > 0) { "加密媒体头不完整" }
                readIv += r
            }
            val cipher = Cipher.getInstance(ALGORITHM)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
            FileOutputStream(output).use { out ->
                val buf = ByteArray(STREAM_CHUNK_BYTES)
                while (true) {
                    val n = inp.read(buf)
                    if (n <= 0) break
                    cipher.update(buf, 0, n)?.takeIf { it.isNotEmpty() }?.let { out.write(it) }
                }
                val finalBytes = cipher.doFinal()
                if (finalBytes.isNotEmpty()) out.write(finalBytes)
            }
        }
        output.length()
    }.onFailure {
        runCatching { output.delete() }
    }

    fun hmacSha256Hex(secretKeyText: String, payload: String): String {
        val mac = javax.crypto.Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(secretKeyText.toByteArray(StandardCharsets.UTF_8), "HmacSHA256"))
        return mac.doFinal(payload.toByteArray(StandardCharsets.UTF_8)).joinToString("") { "%02x".format(it) }
    }

    private fun sha256Hex(raw: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(raw.toByteArray(StandardCharsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }
}
