package com.familychat.core.network

import com.familychat.core.data.AuthorizedPhoneEntity
import com.familychat.core.data.MemberEntity
import com.familychat.core.data.MessageEntity
import com.familychat.core.data.RoomEntity
import com.familychat.core.data.WipeTombstoneEntity
import com.familychat.core.security.ServerKeystoreBox
import com.familychat.shared.AuthorizedPhoneDto
import com.familychat.shared.HearthProtocol
import com.familychat.shared.MemberDto
import com.familychat.shared.MessageDto
import com.familychat.shared.RoomDto
import com.familychat.shared.WipeTombstoneDto
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.header
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

internal class AuthRateLimiter(
    private val maxAccountFailures: Int = 5,
    private val maxIpFailures: Int = 15,
    private val windowMillis: Long = 5 * 60_000L
) {
    private val accountAttempts = ConcurrentHashMap<String, MutableList<Long>>()
    private val ipAttempts = ConcurrentHashMap<String, MutableList<Long>>()

    fun isBlocked(clientIp: String, accountIdentity: String): Boolean {
        val now = System.currentTimeMillis()
        val ipBlocked = countRecent(ipAttempts, ipKey(clientIp), now) >= maxIpFailures
        val accBlocked = countRecent(accountAttempts, accountKey(clientIp, accountIdentity), now) >= maxAccountFailures
        return ipBlocked || accBlocked
    }

    fun recordFailure(clientIp: String, accountIdentity: String) {
        val now = System.currentTimeMillis()
        addAttempt(ipAttempts, ipKey(clientIp), now)
        addAttempt(accountAttempts, accountKey(clientIp, accountIdentity), now)
        if (accountAttempts.size > 128) pruneStale(accountAttempts, now)
        if (ipAttempts.size > 128) pruneStale(ipAttempts, now)
    }

    fun clear(clientIp: String, accountIdentity: String) {
        accountAttempts.remove(accountKey(clientIp, accountIdentity))
    }

    private fun ipKey(ip: String): String = "ip:$ip"
    private fun accountKey(ip: String, identity: String): String = "acc:$ip:${identity.trim().lowercase()}"

    private fun countRecent(map: ConcurrentHashMap<String, MutableList<Long>>, key: String, now: Long): Int {
        val list = map[key] ?: return 0
        synchronized(list) {
            list.removeAll { now - it > windowMillis }
            return list.size
        }
    }

    private fun addAttempt(map: ConcurrentHashMap<String, MutableList<Long>>, key: String, now: Long) {
        val list = map.computeIfAbsent(key) { mutableListOf() }
        synchronized(list) {
            list.removeAll { now - it > windowMillis }
            list.add(now)
        }
    }

    private fun pruneStale(map: ConcurrentHashMap<String, MutableList<Long>>, now: Long) {
        map.entries.removeIf { entry ->
            synchronized(entry.value) {
                entry.value.removeAll { now - it > windowMillis }
                entry.value.isEmpty()
            }
        }
    }
}

internal data class ChannelAiTask(
    val room: RoomEntity,
    val messageId: String,
    val ciphertext: String,
    val iv: String
)

internal data class EphemeralMediaRef(
    val mediaId: String,
    val roomId: String,
    val senderId: String,
    val createdAt: Long
)

internal fun isDirectTsnetBridge(call: ApplicationCall): Boolean {
    val hasProxyHeaders = !call.request.header("Cf-Connecting-Ip").isNullOrBlank() ||
        !call.request.header("Cf-Ray").isNullOrBlank() ||
        !call.request.header("X-Forwarded-For").isNullOrBlank() ||
        !call.request.header("X-Forwarded-Host").isNullOrBlank() ||
        !call.request.header("Forwarded").isNullOrBlank()
    val remoteAddr = call.request.local.remoteAddress.trim()
    return !hasProxyHeaders &&
        remoteAddr in setOf("127.0.0.1", "::1", "0:0:0:0:0:0:0:1", "localhost")
}

internal fun resolveClientIp(call: ApplicationCall): String {
    val cfIp = call.request.header("CF-Connecting-IP")?.trim()
    val cfRay = call.request.header("CF-Ray")?.trim()
    if (!cfIp.isNullOrBlank() && !cfRay.isNullOrBlank()) {
        return cfIp
    }
    return call.request.local.remoteAddress.trim().ifBlank { "local" }
}

internal fun extractBearerToken(headerValue: String?): String? {
    val raw = headerValue?.trim()?.takeIf { it.isNotBlank() } ?: return null
    return raw.replaceFirst(Regex("^Bearer\\s+", RegexOption.IGNORE_CASE), "").trim().takeIf { it.isNotBlank() }
}

internal fun sha256Hex(raw: String): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(StandardCharsets.UTF_8))
    return digest.joinToString("") { "%02x".format(it) }
}

internal fun verifyProof(expected: String, actual: String): Boolean {
    if (expected.isBlank() || actual.isBlank()) return false
    return MessageDigest.isEqual(
        expected.lowercase().toByteArray(),
        actual.lowercase().toByteArray()
    )
}

internal fun parseMemberIdsCsv(csv: String): List<String> =
    csv.split(',').map { it.trim() }.filter { it.isNotBlank() }.distinct()

internal fun WipeTombstoneEntity.toDto() = WipeTombstoneDto(
    id = id,
    roomId = roomId,
    senderId = senderId,
    wipeAllSenders = wipeAllSenders,
    cutoffTimestamp = cutoffTimestamp,
    createdAt = createdAt
)

internal fun RoomEntity.toDto(lastMessage: MessageEntity? = null) = RoomDto(
    id = id,
    name = name,
    description = description,
    createdAt = createdAt,
    lastMessagePreview = if (lastMessage != null) "[加密消息]" else null,
    lastMessageAt = lastMessage?.createdAt,
    isPublic = isPublic,
    visibleToAll = visibleToAll,
    visibleMemberIds = parseMemberIdsCsv(visibleMemberIdsCsv),
    channelKey = channelKey,
    aiEnabled = aiEnabled,
    isPrivate = isPrivate
)

internal fun MemberEntity.toDto(online: Boolean) = MemberDto(
    id = id,
    displayName = displayName,
    roleLabel = roleLabel,
    phone = phone,
    online = online,
    isAdmin = isAdmin
)

internal fun MessageEntity.toDto() = MessageDto(
    id = id,
    roomId = roomId,
    senderId = senderId,
    senderName = senderName,
    senderRole = senderRole,
    ciphertext = ciphertext,
    iv = iv,
    createdAt = createdAt
)

internal fun AuthorizedPhoneEntity.toDto(normalizedAdminPhone: String): AuthorizedPhoneDto {
    val isAdminEntry = normalizedAdminPhone.isNotBlank() &&
        HearthProtocol.normalizePhone(phone).equals(normalizedAdminPhone, ignoreCase = true)
    val unsealedPasscode = if (isAdminEntry) "" else ServerKeystoreBox.unseal(passcode)
    return AuthorizedPhoneDto(
        phone = phone,
        note = note,
        passcode = unsealedPasscode,
        createdAt = createdAt,
        usedByMemberId = usedByMemberId,
        usedByDisplayName = usedByDisplayName
    )
}
