package com.familychat.core.security

import com.familychat.shared.HearthProtocol
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

data class VerifiedToken(
    val memberId: String,
    val tokenVersion: Int
)

object AuthSecurity {
    private const val LEGACY_PBKDF2_ITERATIONS = 32_000
    private const val PBKDF2_ITERATIONS_V2 = 120_000
    private const val TOKEN_TTL_MS = 30L * 24L * 60L * 60L * 1000L

    private val random = SecureRandom()
    private val encoder = Base64.getUrlEncoder().withoutPadding()
    private val decoder = Base64.getUrlDecoder()

    fun generateSalt(): String {
        val bytes = ByteArray(16)
        random.nextBytes(bytes)
        return encoder.encodeToString(bytes)
    }

    fun generateServerSecret(): String {
        val bytes = ByteArray(32)
        random.nextBytes(bytes)
        return encoder.encodeToString(bytes)
    }

    fun generateFamilyCipherKey(): String {
        val bytes = ByteArray(32)
        random.nextBytes(bytes)
        return encoder.encodeToString(bytes)
    }

    fun generatePasscode16(): String {
        val alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789"
        val length = HearthProtocol.PASSCODE_LENGTH
        return buildString(length) {
            repeat(length) {
                append(alphabet[random.nextInt(alphabet.length)])
            }
        }
    }

    private fun derivePinHash(pin: String, saltBase64: String, iterations: Int): String {
        val salt = decoder.decode(saltBase64)
        val chars = pin.toCharArray()
        val spec = PBEKeySpec(chars, salt, iterations, 256)
        return try {
            val encoded = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                .generateSecret(spec).encoded
            encoder.encodeToString(encoded)
        } finally {
            spec.clearPassword()
            chars.fill('\u0000')
        }
    }

    fun hashPin(pin: String, saltBase64: String): String {
        val digest = derivePinHash(pin, saltBase64, PBKDF2_ITERATIONS_V2)
        return "v2\$$PBKDF2_ITERATIONS_V2\$$digest"
    }

    fun verifyPin(pin: String, saltBase64: String, expectedHash: String): Boolean {
        if (saltBase64.isBlank() || expectedHash.isBlank()) return false
        return if (expectedHash.startsWith("v2$")) {
            val parts = expectedHash.split('$')
            if (parts.size != 3) return false
            val iterations = parts[1].toIntOrNull()?.coerceIn(10_000, 500_000) ?: return false
            val targetDigest = parts[2]
            val actualDigest = derivePinHash(pin, saltBase64, iterations)
            MessageDigest.isEqual(
                actualDigest.toByteArray(StandardCharsets.UTF_8),
                targetDigest.toByteArray(StandardCharsets.UTF_8)
            )
        } else {
            val actualLegacy = derivePinHash(pin, saltBase64, LEGACY_PBKDF2_ITERATIONS)
            MessageDigest.isEqual(
                actualLegacy.toByteArray(StandardCharsets.UTF_8),
                expectedHash.toByteArray(StandardCharsets.UTF_8)
            )
        }
    }

    fun issueToken(
        memberId: String,
        displayName: String,
        serverSecret: String,
        tokenVersion: Int = 1
    ): String {
        val issuedAt = System.currentTimeMillis()
        val expiresAt = issuedAt + TOKEN_TTL_MS
        val safeName = displayName.replace('|', '_')
        val payload = "$memberId|$safeName|$tokenVersion|$issuedAt|$expiresAt"
        val payloadB64 = encoder.encodeToString(payload.toByteArray(StandardCharsets.UTF_8))
        val sig = hmacSha256(payloadB64, serverSecret)
        return "$payloadB64.$sig"
    }

    fun verifyToken(token: String, serverSecret: String): VerifiedToken? {
        if (serverSecret.isBlank()) return null
        val parts = token.split('.')
        if (parts.size != 2) return null
        val payloadB64 = parts[0]
        val providedSig = parts[1]
        val expectedSig = hmacSha256(payloadB64, serverSecret)
        val valid = MessageDigest.isEqual(
            providedSig.toByteArray(StandardCharsets.UTF_8),
            expectedSig.toByteArray(StandardCharsets.UTF_8)
        )
        if (!valid) return null
        return runCatching {
            val decoded = String(decoder.decode(payloadB64), StandardCharsets.UTF_8)
            val segments = decoded.split('|')
            val memberId = segments.getOrNull(0)?.takeIf { it.isNotBlank() } ?: return null
            val version = if (segments.size >= 4) segments[2].toIntOrNull() ?: 1 else 1
            val issuedAt = segments.getOrNull(3)?.toLongOrNull() ?: return null
            val expiresAt = segments.getOrNull(4)?.toLongOrNull() ?: (issuedAt + TOKEN_TTL_MS)
            if (System.currentTimeMillis() > expiresAt) return null
            VerifiedToken(memberId = memberId, tokenVersion = version)
        }.getOrNull()
    }

    fun sha256Hex(raw: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(raw.toByteArray(StandardCharsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    private fun hmacSha256(data: String, secret: String): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(secret.toByteArray(StandardCharsets.UTF_8), "HmacSHA256"))
        val digest = mac.doFinal(data.toByteArray(StandardCharsets.UTF_8))
        return encoder.encodeToString(digest)
    }
}
