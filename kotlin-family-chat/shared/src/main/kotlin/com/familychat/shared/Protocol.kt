package com.familychat.shared

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Base64

@Serializable
data class ConnectTargetPayload(
    val serverUrl: String = "",
    val fallbackDomains: List<String> = emptyList(),
    val tsnetTarget: String = "",
    val tailscaleAuthKey: String = "",
    val controlUrl: String = "",
    val familyId: String = "",
    val familyName: String = ""
)

@Serializable
data class MemberEnrollToken(
    val v: Int = 2,
    val authKey: String,
    val tsTarget: String = "",
    val domain: String = "",
    val fallbackDomains: List<String> = emptyList(),
    val controlUrl: String = "",
    val familyId: String = "",
    val familyName: String = "",
    val issuedBy: String = "",
    val expiresAt: Long = 0L
)

@Serializable
data class AdminSyncBundle(
    val v: Int = 1,
    val tailnet: String = "-",
    val clientId: String = "",
    val clientSecret: String = "",
    val apiKey: String = "",
    val controlUrl: String = "",
    val familyId: String = "",
    val familyName: String = "",
    val hostTsTarget: String = "",
    val fallbackDomain: String = "",
    val fallbackDomains: List<String> = emptyList(),
    val haSyncSecret: String = "",
    val tunnelToken: String = ""
)

data class MediaFileRef(
    val mediaId: String,
    val mimeType: String,
    val sizeBytes: Long,
    val fileName: String,
    val caption: String
)

object HearthProtocol {
    const val DEFAULT_PORT = 3000
    const val PASSCODE_LENGTH = 16
    const val MAX_FAMILY_SLOTS = 10

    const val ENROLL_CODE_PREFIX = "HC2:"
    const val ADMIN_SYNC_PREFIX = "HCA1:"

    const val AI_SENDER_ID = "ai-assistant"
    const val AI_SENDER_NAME = "AI 助手"
    const val AI_SENDER_ROLE = "AI助手"

    const val ROOM_ID_FAMILY = "channel-family"
    const val ROOM_ID_HOMEWORK = "channel-homework"
    const val ROOM_ID_TABLE = "channel-table"
    const val ROOM_ID_TASKS = "channel-tasks"
    const val ROOM_ID_PRIVATE = "channel-private"

    const val CHANNEL_KEY_FAMILY = "family"
    const val CHANNEL_KEY_HOMEWORK = "homework"
    const val CHANNEL_KEY_TABLE = "table"
    const val CHANNEL_KEY_TASKS = "tasks"
    const val CHANNEL_KEY_PRIVATE = "private"
    const val CHANNEL_KEY_DM = "dm"
    const val PRIVATE_ROOM_PREFIX = "private-"
    const val DM_ROOM_PREFIX = "dm:"

    val FIXED_ROOM_IDS = setOf(
        ROOM_ID_FAMILY,
        ROOM_ID_HOMEWORK,
        ROOM_ID_TABLE,
        ROOM_ID_TASKS,
        ROOM_ID_PRIVATE
    )

    fun isDmRoomId(roomId: String): Boolean = roomId.startsWith(DM_ROOM_PREFIX)

    fun buildDmRoomId(memberIdA: String, memberIdB: String): String {
        val sorted = listOf(memberIdA.trim(), memberIdB.trim()).sorted()
        return "$DM_ROOM_PREFIX${sorted[0]}:${sorted[1]}"
    }

    fun parseDmMemberIds(roomId: String): Pair<String, String>? {
        if (!roomId.startsWith(DM_ROOM_PREFIX)) return null
        val rest = roomId.removePrefix(DM_ROOM_PREFIX)
        val parts = rest.split(':')
        if (parts.size != 2) return null
        val first = parts[0].trim()
        val second = parts[1].trim()
        return if (first.isNotBlank() && second.isNotBlank()) first to second else null
    }

    const val VOICE_MSG_PREFIX = "__HEARTH_VOICE__:"
    const val IMAGE_MSG_PREFIX = "__HEARTH_IMAGE__:"
    const val MEDIA_IMAGE_REF_PREFIX = "__HEARTH_MEDIA_IMAGE__:"
    const val MEDIA_VOICE_REF_PREFIX = "__HEARTH_MEDIA_VOICE__:"
    const val MEDIA_FILE_REF_PREFIX = "__HEARTH_MEDIA_FILE__:"
    const val MEDIA_COMPRESS_THRESHOLD_BYTES = 12L * 1024L * 1024L
    const val MEDIA_MAX_RAW_BYTES = 96L * 1024L * 1024L
    const val MEDIA_MAX_ENCRYPTED_BYTES = 100 * 1024 * 1024

    fun inferMediaMimeType(fileName: String, reportedMime: String = ""): String {
        val cleanMime = reportedMime.trim().lowercase()
        if (cleanMime.isNotBlank() && cleanMime != "application/octet-stream" && cleanMime != "*/*") {
            return cleanMime
        }
        val ext = fileName.trim().substringAfterLast('.', "").lowercase()
        return when (ext) {
            "mp4", "m4v" -> "video/mp4"
            "mov" -> "video/quicktime"
            "webm" -> "video/webm"
            "3gp", "3gpp" -> "video/3gpp"
            "mkv" -> "video/x-matroska"
            "avi" -> "video/x-msvideo"
            "m4a" -> "audio/mp4"
            "mp3" -> "audio/mpeg"
            "aac" -> "audio/aac"
            "wav" -> "audio/wav"
            "ogg", "oga" -> "audio/ogg"
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "webp" -> "image/webp"
            "gif" -> "image/gif"
            "heic", "heif" -> "image/heic"
            "pdf" -> "application/pdf"
            else -> "application/octet-stream"
        }
    }

    fun isVideoMedia(mimeType: String, fileName: String = ""): Boolean {
        val inferred = inferMediaMimeType(fileName, mimeType)
        return inferred.startsWith("video/")
    }

    fun isAudioMedia(mimeType: String, fileName: String = ""): Boolean {
        val inferred = inferMediaMimeType(fileName, mimeType)
        return inferred.startsWith("audio/")
    }

    fun isImageMedia(mimeType: String, fileName: String = ""): Boolean {
        val inferred = inferMediaMimeType(fileName, mimeType)
        return inferred.startsWith("image/")
    }

    fun parseMediaFileRef(plaintext: String): MediaFileRef? {
        if (!plaintext.startsWith(MEDIA_FILE_REF_PREFIX)) return null
        val rest = plaintext.removePrefix(MEDIA_FILE_REF_PREFIX)
        val pipeIdx = rest.indexOf('|')
        val header = if (pipeIdx >= 0) rest.substring(0, pipeIdx) else rest
        val caption = if (pipeIdx >= 0) rest.substring(pipeIdx + 1).trim() else ""
        val parts = header.split(';', limit = 4)
        val mediaId = parts.getOrNull(0)?.trim().orEmpty()
        if (mediaId.isBlank()) return null
        val fileName = parts.getOrNull(3)?.trim().orEmpty().ifBlank { "shared_file" }
        val rawMime = parts.getOrNull(1)?.trim().orEmpty()
        val mimeType = inferMediaMimeType(fileName, rawMime)
        val sizeBytes = parts.getOrNull(2)?.trim()?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
        return MediaFileRef(
            mediaId = mediaId,
            mimeType = mimeType,
            sizeBytes = sizeBytes,
            fileName = fileName,
            caption = caption
        )
    }

    private val codecJson = Json {
        ignoreUnknownKeys = true
        encodeDefaults = false
    }

    private val UUID_REGEX = Regex(
        "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$"
    )

    fun isValidUuid(id: String): Boolean = UUID_REGEX.matches(id.trim())

    fun normalizePhone(raw: String): String = raw.trim().replace(Regex("[\\s-]+"), "")

    fun normalizePasscode(raw: String): String = raw.trim()

    fun resolveHttpsUrl(url: String = "", domain: String = ""): String {
        val candidate = url.trim().ifBlank { domain.trim() }.removeSuffix("/")
        if (candidate.isBlank()) return ""
        val hostOrPath = candidate
            .replaceFirst(Regex("^https?://", RegexOption.IGNORE_CASE), "")
            .removeSuffix("/")
        return if (hostOrPath.isBlank()) "" else "https://$hostOrPath"
    }

    fun encodeMemberEnrollToken(token: MemberEnrollToken): String {
        val raw = codecJson.encodeToString(token).toByteArray(StandardCharsets.UTF_8)
        val b64 = Base64.getUrlEncoder().withoutPadding().encodeToString(raw)
        return "$ENROLL_CODE_PREFIX$b64"
    }

    fun decodeMemberEnrollToken(raw: String): MemberEnrollToken? {
        val trimmed = raw.trim()
        if (!trimmed.startsWith(ENROLL_CODE_PREFIX, ignoreCase = true)) return null
        return runCatching {
            val b64 = trimmed.substring(ENROLL_CODE_PREFIX.length).trim()
            val decoded = String(Base64.getUrlDecoder().decode(b64), StandardCharsets.UTF_8)
            codecJson.decodeFromString<MemberEnrollToken>(decoded)
        }.getOrNull()
    }

    fun encodeAdminSyncBundle(bundle: AdminSyncBundle): String {
        val raw = codecJson.encodeToString(bundle).toByteArray(StandardCharsets.UTF_8)
        val b64 = Base64.getUrlEncoder().withoutPadding().encodeToString(raw)
        return "$ADMIN_SYNC_PREFIX$b64"
    }

    fun decodeAdminSyncBundle(raw: String): AdminSyncBundle? {
        val trimmed = raw.trim()
        if (!trimmed.startsWith(ADMIN_SYNC_PREFIX, ignoreCase = true)) return null
        return runCatching {
            val b64 = trimmed.substring(ADMIN_SYNC_PREFIX.length).trim()
            val decoded = String(Base64.getUrlDecoder().decode(b64), StandardCharsets.UTF_8)
            codecJson.decodeFromString<AdminSyncBundle>(decoded)
        }.getOrNull()
    }

    fun mergeDomains(primary: String = "", extra: List<String> = emptyList()): List<String> {
        val seen = linkedSetOf<String>()
        val addCandidate = { raw: String ->
            val trimmed = raw.trim()
            if (trimmed.isNotBlank() && !trimmed.startsWith("http://", ignoreCase = true)) {
                val resolved = resolveHttpsUrl(trimmed)
                if (resolved.isNotBlank() && isValidDomainUrl(resolved) && !isTailscaleAddress(resolved)) {
                    seen.add(resolved)
                }
            }
        }
        if (primary.isNotBlank()) addCandidate(primary)
        extra.forEach { addCandidate(it) }
        return seen.toList()
    }

    fun buildConnectLinkPayload(
        serverUrl: String = "",
        fallbackDomains: List<String> = emptyList(),
        tsnetTarget: String = "",
        tailscaleAuthKey: String = "",
        controlUrl: String = "",
        familyId: String = "",
        familyName: String = ""
    ): String {
        val cleanUrl = if (serverUrl.isNotBlank()) resolveHttpsUrl(serverUrl) else ""
        val cleanFallbacks = mergeDomains(extra = fallbackDomains)
            .filterNot { it.equals(cleanUrl, ignoreCase = true) }
        val cleanTs = tsnetTarget.trim()
        if (cleanUrl.isBlank() && cleanFallbacks.isEmpty() && cleanTs.isBlank() && tailscaleAuthKey.isBlank()) return ""
        val enc = { s: String -> URLEncoder.encode(s, StandardCharsets.UTF_8.name()) }
        val params = mutableListOf<String>()
        if (cleanUrl.isNotBlank()) params.add("domain=${enc(cleanUrl)}")
        if (cleanFallbacks.isNotEmpty()) params.add("fallback=${enc(cleanFallbacks.joinToString(","))}")
        if (cleanTs.isNotBlank()) params.add("ts=${enc(cleanTs)}")
        if (tailscaleAuthKey.isNotBlank()) params.add("authKey=${enc(tailscaleAuthKey.trim())}")
        if (controlUrl.isNotBlank()) params.add("control=${enc(controlUrl.trim())}")
        if (familyId.isNotBlank()) params.add("familyId=${enc(familyId.trim())}")
        if (familyName.isNotBlank()) params.add("name=${enc(familyName.trim())}")
        return "hearthchat://connect?${params.joinToString("&")}"
    }

    fun parseConnectTarget(raw: String): ConnectTargetPayload {
        val trimmed = raw.trim()
        require(trimmed.isNotBlank()) { "授权码、连接链接或域名不能为空" }

        decodeMemberEnrollToken(trimmed)?.let { token ->
            val domainUrl = if (token.domain.isNotBlank()) resolveHttpsUrl(token.domain) else ""
            val fallbacks = mergeDomains(domainUrl, token.fallbackDomains)
            require(
                token.authKey.isNotBlank() || token.tsTarget.isNotBlank() || domainUrl.isNotBlank() || fallbacks.isNotEmpty()
            ) { "授权码内容不完整" }
            return ConnectTargetPayload(
                serverUrl = domainUrl.ifBlank { fallbacks.firstOrNull().orEmpty() },
                fallbackDomains = fallbacks,
                tsnetTarget = token.tsTarget.trim(),
                tailscaleAuthKey = token.authKey.trim(),
                controlUrl = token.controlUrl.trim(),
                familyId = token.familyId.trim(),
                familyName = token.familyName.trim()
            )
        }

        if (trimmed.startsWith("tskey-auth-", ignoreCase = true)) {
            return ConnectTargetPayload(tailscaleAuthKey = trimmed)
        }

        if (trimmed.startsWith("hearthchat://", ignoreCase = true)) {
            val uri = runCatching { URI(trimmed) }.getOrElse {
                throw IllegalArgumentException("无法解析连接链接格式")
            }
            val queryParams = (uri.rawQuery ?: "")
                .split("&")
                .filter { it.isNotBlank() }
                .associate { pair ->
                    val idx = pair.indexOf('=')
                    val k = if (idx >= 0) pair.substring(0, idx) else pair
                    val v = if (idx >= 0) pair.substring(idx + 1) else ""
                    URLDecoder.decode(k, StandardCharsets.UTF_8.name()) to
                        URLDecoder.decode(v, StandardCharsets.UTF_8.name())
                }
            val rawTarget = (queryParams["domain"] ?: queryParams["url"] ?: queryParams["serverUrl"] ?: "").trim()
            if (rawTarget.startsWith("http://", ignoreCase = true)) {
                throw IllegalArgumentException("公网兜底域名仅支持 HTTPS，不允许明文 HTTP")
            }
            val resolvedDomain = if (rawTarget.isNotBlank()) resolveHttpsUrl(rawTarget) else ""
            if (resolvedDomain.isNotBlank()) {
                require(isValidDomainUrl(resolvedDomain)) { "连接链接中兜底域名格式无效" }
            }
            val rawFallbackParam = (queryParams["fallback"] ?: queryParams["domains"] ?: "").trim()
            val extraFallbacks = rawFallbackParam.split(",")
                .map { it.trim() }
                .filter { it.isNotBlank() }
            if (extraFallbacks.any { it.startsWith("http://", ignoreCase = true) }) {
                throw IllegalArgumentException("备用兜底域名仅支持 HTTPS，不允许明文 HTTP")
            }
            val allDomains = mergeDomains(resolvedDomain, extraFallbacks)
            val tsTarget = (queryParams["ts"] ?: queryParams["tsnet"] ?: "").trim()
            val authKey = (queryParams["authKey"] ?: queryParams["tsAuthKey"] ?: "").trim()
            require(allDomains.isNotEmpty() || tsTarget.isNotBlank() || authKey.isNotBlank()) {
                "连接链接中缺少可用的节点或域名"
            }
            return ConnectTargetPayload(
                serverUrl = resolvedDomain.ifBlank { allDomains.firstOrNull().orEmpty() },
                fallbackDomains = allDomains,
                tsnetTarget = tsTarget,
                tailscaleAuthKey = authKey,
                controlUrl = queryParams["control"].orEmpty().trim(),
                familyId = queryParams["familyId"].orEmpty().trim(),
                familyName = (queryParams["name"] ?: queryParams["familyName"]).orEmpty().trim()
            )
        }

        if (trimmed.startsWith("{")) {
            val obj = runCatching { Json.parseToJsonElement(trimmed).jsonObject }.getOrElse {
                throw IllegalArgumentException("无法解析 JSON 格式连接配置")
            }
            val rawTarget = (
                obj["domain"]?.jsonPrimitive?.contentOrNull
                    ?: obj["url"]?.jsonPrimitive?.contentOrNull
                    ?: obj["serverUrl"]?.jsonPrimitive?.contentOrNull
                    ?: ""
                ).trim()
            if (rawTarget.startsWith("http://", ignoreCase = true)) {
                throw IllegalArgumentException("公网兜底域名仅支持 HTTPS，不允许明文 HTTP")
            }
            val resolved = if (rawTarget.isNotBlank()) resolveHttpsUrl(rawTarget) else ""
            if (resolved.isNotBlank()) {
                require(isValidDomainUrl(resolved)) { "JSON 连接配置中域名格式无效" }
            }
            val rawJsonFallbacks = when (val elem = obj["fallbackDomains"] ?: obj["fallback"]) {
                is JsonArray -> elem.jsonArray.mapNotNull { it.jsonPrimitive.contentOrNull?.trim() }
                else -> elem?.jsonPrimitive?.contentOrNull?.split(",")?.map { it.trim() }.orEmpty()
            }.filter { it.isNotBlank() }
            val allDomains = mergeDomains(resolved, rawJsonFallbacks)
            val tsTarget = (obj["tsTarget"]?.jsonPrimitive?.contentOrNull ?: obj["ts"]?.jsonPrimitive?.contentOrNull ?: "").trim()
            val authKey = (obj["authKey"]?.jsonPrimitive?.contentOrNull ?: "").trim()
            val fid = (obj["familyId"]?.jsonPrimitive?.contentOrNull ?: obj["tunnelId"]?.jsonPrimitive?.contentOrNull ?: "").trim()
            val fname = (obj["familyName"]?.jsonPrimitive?.contentOrNull ?: obj["name"]?.jsonPrimitive?.contentOrNull ?: "").trim()
            require(allDomains.isNotEmpty() || tsTarget.isNotBlank() || authKey.isNotBlank()) {
                "连接配置中缺少有效的域名或连接地址"
            }
            return ConnectTargetPayload(
                serverUrl = resolved.ifBlank { allDomains.firstOrNull().orEmpty() },
                fallbackDomains = allDomains,
                tsnetTarget = tsTarget,
                tailscaleAuthKey = authKey,
                controlUrl = obj["controlUrl"]?.jsonPrimitive?.contentOrNull.orEmpty().trim(),
                familyId = fid,
                familyName = fname
            )
        }

        if (trimmed.startsWith("http://", ignoreCase = true)) {
            throw IllegalArgumentException("公网域名仅支持 HTTPS，请使用 https:// 或粘贴授权码")
        }
        if (isTailscaleAddress(trimmed)) {
            return ConnectTargetPayload(tsnetTarget = trimmed)
        }
        val cleanTarget = trimmed.substringBefore("?").substringBefore("#").trim().removeSuffix("/")
        val resolved = resolveHttpsUrl(cleanTarget)
        require(isValidDomainUrl(resolved)) { "无法识别的授权码、域名或连接地址" }
        return ConnectTargetPayload(serverUrl = resolved, fallbackDomains = listOf(resolved))
    }

    fun isTailscaleAddress(raw: String): Boolean {
        val hostPort = raw.trim()
            .replaceFirst(Regex("^https?://", RegexOption.IGNORE_CASE), "")
            .substringBefore("/")
        val host = hostPort.substringBefore(":").lowercase()
        return host.endsWith(".ts.net") ||
            Regex("^100\\.(6[4-9]|[7-9]\\d|1[0-1]\\d|12[0-7])\\.\\d{1,3}\\.\\d{1,3}$").matches(host)
    }

    fun isValidDomainUrl(httpsUrl: String): Boolean {
        if (!httpsUrl.startsWith("https://", ignoreCase = true)) return false
        val hostPort = httpsUrl.replaceFirst(Regex("^https://", RegexOption.IGNORE_CASE), "").substringBefore("/")
        val host = hostPort.substringBefore(":")
        return host.isNotBlank() && !host.contains(" ") && host.contains(".")
    }
}

@Serializable
data class ServerInfoDto(
    val familyName: String,
    val version: String = "3.1.0",
    val memberCount: Int = 0,
    val roomCount: Int = 0,
    val familyId: String = "",
    val authorizedAdminAccount: String = "",
    val paired: Boolean = false,
    val adminRegistered: Boolean = false,
    val registrationLocked: Boolean = false,
    val tsnetAddress: String = "",
    val primaryDomain: String = "",
    val fallbackDomains: List<String> = emptyList(),
    val videoRoomActive: Boolean = false,
    val videoRoomParticipantCount: Int = 0
)

@Serializable
data class UpdateFallbackDomainsRequest(
    val primaryDomain: String = "",
    val fallbackDomains: List<String> = emptyList()
)

@Serializable
data class VideoRoomParticipantDto(
    val memberId: String,
    val displayName: String,
    val roleLabel: String = "",
    val mediaType: String = "video",
    val micMuted: Boolean = false,
    val camOff: Boolean = false,
    val joinedAt: Long = 0L
)

@Serializable
data class VideoRoomStateDto(
    val active: Boolean = false,
    val roomTitle: String = "家庭多人视频聊天室",
    val participants: List<VideoRoomParticipantDto> = emptyList(),
    val startedAt: Long = 0L,
    val hostMemberId: String = "",
    val hostDisplayName: String = "",
    val invitedMemberIds: List<String> = emptyList()
)

@Serializable
data class AuthorizedPhoneDto(
    val phone: String,
    val note: String = "",
    val passcode: String = "",
    val createdAt: Long = 0L,
    val usedByMemberId: String? = null,
    val usedByDisplayName: String? = null
)

@Serializable
data class AdminAuthorizePhoneRequest(
    val phone: String,
    val note: String = ""
)

@Serializable
data class AdminOverviewDto(
    val familyName: String,
    val familyId: String,
    val registrationLocked: Boolean,
    val authorizedAdminAccount: String,
    val memberCount: Int,
    val roomCount: Int,
    val messageCount: Int,
    val authorizedPhones: List<AuthorizedPhoneDto> = emptyList(),
    val maxFamilySlots: Int = HearthProtocol.MAX_FAMILY_SLOTS,
    val occupiedSlots: Int = 0
)

@Serializable
data class AdminAuthorizePhoneResponse(
    val overview: AdminOverviewDto,
    val authorizedPhone: AuthorizedPhoneDto? = null
)

@Serializable
data class AdminResetPinRequest(
    val newPin: String
)

@Serializable
data class AdminToggleLockRequest(
    val locked: Boolean
)

@Serializable
data class TsnetJoinRequest(
    val tsnetAuthKey: String,
    val displayName: String,
    val roleLabel: String = "成员",
    val expectedFamilyId: String = ""
)

@Serializable
data class PasscodeAuthRequest(
    val phone: String,
    val passcode: String,
    val displayName: String = "",
    val password: String = "",
    val roleLabel: String = "成员",
    val expectedFamilyId: String = ""
)

@Serializable
data class UpdateProfileRequest(
    val displayName: String
)

@Serializable
data class LoginRequest(
    val displayName: String = "",
    val pin: String,
    val account: String = "",
    val expectedFamilyId: String = ""
)

@Serializable
data class ChangePinRequest(
    val currentPin: String,
    val newPin: String
)

@Serializable
data class AuthResponse(
    val token: String,
    val user: MemberDto,
    val familyId: String = "",
    val familyCipherKey: String = ""
)

@Serializable
data class MemberDto(
    val id: String,
    val displayName: String,
    val roleLabel: String,
    val phone: String = "",
    val online: Boolean = false,
    val isAdmin: Boolean = false
)

@Serializable
data class RoomDto(
    val id: String,
    val name: String,
    val description: String,
    val createdAt: Long,
    val lastMessagePreview: String? = null,
    val lastMessageAt: Long? = null,
    val isPublic: Boolean = false,
    val visibleToAll: Boolean = true,
    val visibleMemberIds: List<String> = emptyList(),
    val channelKey: String = "",
    val aiEnabled: Boolean = false,
    val isPrivate: Boolean = false
)

@Serializable
data class CreateRoomRequest(
    val name: String,
    val description: String = "",
    val visibleToAll: Boolean = false,
    val visibleMemberIds: List<String> = emptyList(),
    val aiEnabled: Boolean = false,
    val isPrivate: Boolean = true
)

@Serializable
data class OpenDmRoomRequest(
    val peerMemberId: String
)

@Serializable
data class UpdateRoomVisibilityRequest(
    val visibleToAll: Boolean = true,
    val visibleMemberIds: List<String> = emptyList()
)

@Serializable
data class UpdateRoomConfigRequest(
    val visibleToAll: Boolean = true,
    val visibleMemberIds: List<String> = emptyList(),
    val aiEnabled: Boolean = false
)

@Serializable
data class MessageDto(
    val id: String,
    val roomId: String,
    val senderId: String,
    val senderName: String,
    val senderRole: String,
    val ciphertext: String,
    val iv: String,
    val createdAt: Long
)

@Serializable
data class SendMessageRequest(
    val ciphertext: String,
    val iv: String,
    val clientMessageId: String = ""
)

@Serializable
data class WipeTombstoneDto(
    val id: String,
    val roomId: String,
    val senderId: String = "",
    val wipeAllSenders: Boolean = false,
    val cutoffTimestamp: Long,
    val createdAt: Long
)

@Serializable
data class WipeMessagesRequest(
    val roomId: String,
    val wipeAllSenders: Boolean = false,
    val cutoffTimestamp: Long = 0L
)

@Serializable
data class MediaUploadResponse(
    val mediaId: String,
    val sizeBytes: Long
)

@Serializable
data class ErrorResponse(
    val error: String
)

@Serializable
sealed interface WsClientFrame {
    @Serializable
    @SerialName("send_message")
    data class SendMessage(
        val roomId: String,
        val ciphertext: String,
        val iv: String,
        val clientMessageId: String
    ) : WsClientFrame

    @Serializable
    @SerialName("call_invite")
    data class CallInvite(
        val callId: String,
        val targetMemberId: String = "",
        val mediaType: String = "video" // "audio" | "video"
    ) : WsClientFrame

    @Serializable
    @SerialName("call_accept")
    data class CallAccept(
        val callId: String,
        val targetMemberId: String = ""
    ) : WsClientFrame

    @Serializable
    @SerialName("call_offer")
    data class CallOffer(
        val callId: String,
        val targetMemberId: String = "",
        val sdp: String,
        val mediaType: String = "video"
    ) : WsClientFrame

    @Serializable
    @SerialName("call_answer")
    data class CallAnswer(
        val callId: String,
        val targetMemberId: String = "",
        val sdp: String
    ) : WsClientFrame

    @Serializable
    @SerialName("call_ice")
    data class CallIce(
        val callId: String,
        val targetMemberId: String = "",
        val candidateJson: String
    ) : WsClientFrame

    @Serializable
    @SerialName("call_hangup")
    data class CallHangup(
        val callId: String,
        val targetMemberId: String = "",
        val reason: String = "ended"
    ) : WsClientFrame

    @Serializable
    @SerialName("call_media_frame")
    data class CallMediaFrame(
        val callId: String,
        val targetMemberId: String = "",
        val kind: String = "video", // "video" | "audio"
        val payload: String
    ) : WsClientFrame

    @Serializable
    @SerialName("video_room_join")
    data class VideoRoomJoin(
        val mediaType: String = "video",
        val micMuted: Boolean = false,
        val camOff: Boolean = false,
        val invitedMemberIds: List<String> = emptyList()
    ) : WsClientFrame

    @Serializable
    @SerialName("video_room_invite")
    data class VideoRoomInvite(
        val memberIds: List<String> = emptyList()
    ) : WsClientFrame

    @Serializable
    @SerialName("video_room_leave")
    data class VideoRoomLeave(
        val timestamp: Long = 0L
    ) : WsClientFrame

    @Serializable
    @SerialName("video_room_toggle")
    data class VideoRoomToggle(
        val micMuted: Boolean = false,
        val camOff: Boolean = false
    ) : WsClientFrame

    @Serializable
    @SerialName("wipe_messages")
    data class WipeMessages(
        val roomId: String,
        val wipeAllSenders: Boolean = false,
        val cutoffTimestamp: Long = 0L
    ) : WsClientFrame

    @Serializable
    @SerialName("ping")
    data class Ping(val timestamp: Long) : WsClientFrame
}

@Serializable
sealed interface WsServerFrame {
    @Serializable
    @SerialName("new_message")
    data class NewMessage(val message: MessageDto) : WsServerFrame

    @Serializable
    @SerialName("room_created")
    data class RoomCreated(val room: RoomDto) : WsServerFrame

    @Serializable
    @SerialName("room_updated")
    data class RoomUpdated(val room: RoomDto) : WsServerFrame

    @Serializable
    @SerialName("room_removed")
    data class RoomRemoved(val roomId: String) : WsServerFrame

    @Serializable
    @SerialName("room_cleared")
    data class RoomCleared(val roomId: String, val cutoffTimestamp: Long = 0L) : WsServerFrame

    @Serializable
    @SerialName("messages_wiped")
    data class MessagesWiped(val tombstone: WipeTombstoneDto) : WsServerFrame

    @Serializable
    @SerialName("presence")
    data class Presence(val onlineMembers: List<MemberDto>) : WsServerFrame

    @Serializable
    @SerialName("call_invite")
    data class CallInvite(
        val callId: String,
        val fromMemberId: String,
        val fromMemberName: String,
        val targetMemberId: String = "",
        val mediaType: String = "video"
    ) : WsServerFrame

    @Serializable
    @SerialName("call_accept")
    data class CallAccept(
        val callId: String,
        val fromMemberId: String,
        val targetMemberId: String = ""
    ) : WsServerFrame

    @Serializable
    @SerialName("call_offer")
    data class CallOffer(
        val callId: String,
        val fromMemberId: String,
        val fromMemberName: String,
        val targetMemberId: String = "",
        val sdp: String,
        val mediaType: String = "video"
    ) : WsServerFrame

    @Serializable
    @SerialName("call_answer")
    data class CallAnswer(
        val callId: String,
        val fromMemberId: String,
        val targetMemberId: String = "",
        val sdp: String
    ) : WsServerFrame

    @Serializable
    @SerialName("call_ice")
    data class CallIce(
        val callId: String,
        val fromMemberId: String,
        val targetMemberId: String = "",
        val candidateJson: String
    ) : WsServerFrame

    @Serializable
    @SerialName("call_hangup")
    data class CallHangup(
        val callId: String,
        val fromMemberId: String,
        val targetMemberId: String = "",
        val reason: String = "ended"
    ) : WsServerFrame

    @Serializable
    @SerialName("call_media_frame")
    data class CallMediaFrame(
        val callId: String,
        val fromMemberId: String,
        val kind: String = "video", // "video" | "audio"
        val payload: String
    ) : WsServerFrame

    @Serializable
    @SerialName("video_room_state")
    data class VideoRoomState(val state: VideoRoomStateDto) : WsServerFrame

    @Serializable
    @SerialName("fallback_domains_updated")
    data class FallbackDomainsUpdated(
        val primaryDomain: String = "",
        val fallbackDomains: List<String> = emptyList()
    ) : WsServerFrame

    @Serializable
    @SerialName("pong")
    data class Pong(val timestamp: Long) : WsServerFrame

    @Serializable
    @SerialName("error")
    data class ErrorFrame(val reason: String) : WsServerFrame
}

@Serializable
data class P2pRelayPacket(
    val familyId: String,
    val message: MessageDto,
    val authProof: String,
    val senderTsnetIp: String = "",
    val ttl: Int = 2
)

@Serializable
data class P2pRelayResponse(
    val accepted: Boolean,
    val duplicate: Boolean = false
)

@Serializable
data class AdminMemberSyncDto(
    val id: String,
    val displayName: String,
    val roleLabel: String,
    val pinHash: String,
    val salt: String,
    val createdAt: Long,
    val isAdmin: Boolean = false,
    val tokenVersion: Int = 1,
    val phone: String = ""
)

@Serializable
data class AdminAuthorizedPhoneSyncDto(
    val phone: String,
    val note: String = "",
    val plainPasscode: String = "",
    val passcodeHash: String = "",
    val passcodeSalt: String = "",
    val createdAt: Long = 0L,
    val usedByMemberId: String? = null,
    val usedByDisplayName: String? = null
)

@Serializable
data class AdminRoomSyncDto(
    val id: String,
    val name: String,
    val description: String,
    val createdAt: Long,
    val isPublic: Boolean = false,
    val visibleToAll: Boolean = true,
    val visibleMemberIdsCsv: String = "",
    val channelKey: String = "",
    val aiEnabled: Boolean = false,
    val autoCleanDays: Int = 0,
    val isPrivate: Boolean = false
)

/**
 * Dual-Admin HA Metadata Snapshot.
 * Intentionally excludes chat messages and media blobs so Standby Admin stays lightweight.
 */
@Serializable
data class AdminMetadataSnapshot(
    val familyId: String,
    val familyName: String,
    val familyCipherKey: String,
    val serverSecret: String,
    val authorizedAdminAccount: String = "",
    val adminPasscodeHash: String = "",
    val adminPasscodeSalt: String = "",
    val registrationLocked: Boolean = false,
    val primaryDomain: String = "",
    val fallbackDomains: List<String> = emptyList(),
    val members: List<AdminMemberSyncDto> = emptyList(),
    val authorizedPhones: List<AdminAuthorizedPhoneSyncDto> = emptyList(),
    val rooms: List<AdminRoomSyncDto> = emptyList(),
    val syncedAt: Long = 0L
)

@Serializable
data class HaMigrateMessagesRequest(
    val familyId: String,
    val messages: List<MessageDto> = emptyList(),
    val authProof: String
)

@Serializable
data class HaMigrateMessagesResponse(
    val acceptedCount: Int = 0,
    val totalMessagesOnPrimary: Int = 0
)
