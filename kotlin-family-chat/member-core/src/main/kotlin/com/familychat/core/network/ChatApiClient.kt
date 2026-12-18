package com.familychat.core.network

import com.familychat.shared.AdminAuthorizePhoneRequest
import com.familychat.shared.AdminAuthorizePhoneResponse
import com.familychat.shared.AdminMetadataSnapshot
import com.familychat.shared.AdminOverviewDto
import com.familychat.shared.AdminResetPinRequest
import com.familychat.shared.AdminToggleLockRequest
import com.familychat.shared.AuthResponse
import com.familychat.shared.ChangePinRequest
import com.familychat.shared.CreateRoomRequest
import com.familychat.shared.ErrorResponse
import com.familychat.shared.HaMigrateMessagesRequest
import com.familychat.shared.HaMigrateMessagesResponse
import com.familychat.shared.LoginRequest
import com.familychat.shared.MediaUploadResponse
import com.familychat.shared.MemberDto
import com.familychat.shared.MessageDto
import com.familychat.shared.OpenDmRoomRequest
import com.familychat.shared.P2pRelayPacket
import com.familychat.shared.P2pRelayResponse
import com.familychat.shared.PasscodeAuthRequest
import com.familychat.shared.RoomDto
import com.familychat.shared.SendMessageRequest
import com.familychat.shared.ServerInfoDto
import com.familychat.shared.TsnetJoinRequest
import com.familychat.shared.UpdateFallbackDomainsRequest
import com.familychat.shared.UpdateProfileRequest
import com.familychat.shared.UpdateRoomConfigRequest
import com.familychat.shared.VideoRoomStateDto
import com.familychat.shared.WipeMessagesRequest
import com.familychat.shared.WipeTombstoneDto
import com.familychat.shared.WsClientFrame
import com.familychat.shared.WsServerFrame
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.ClientRequestException
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import io.ktor.serialization.kotlinx.json.json
import io.ktor.websocket.CloseReason
import io.ktor.websocket.DefaultWebSocketSession
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit

class UnauthorizedSessionException(message: String) : IllegalStateException(message)

/**
 * Dual-transport chat/live/WebRTC client.
 * Accepts either:
 *   - HTTPS Cloudflare Tunnel URLs (`https://chat.example.com`)
 *   - Localhost loopback bridges created by `TsnetMeshManager` (`http://127.0.0.1:<port>`)
 * Public plaintext `http://` to non-loopback hosts remains strictly blocked.
 */
class ChatApiClient {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        classDiscriminator = "type"
    }

    private val restClient = HttpClient(OkHttp) {
        engine {
            config {
                connectTimeout(6, TimeUnit.SECONDS)
                readTimeout(45, TimeUnit.SECONDS)
                writeTimeout(45, TimeUnit.SECONDS)
                callTimeout(60, TimeUnit.SECONDS)
            }
        }
        install(ContentNegotiation) {
            json(json)
        }
    }

    private val mediaClient = HttpClient(OkHttp) {
        engine {
            config {
                connectTimeout(15, TimeUnit.SECONDS)
                readTimeout(180, TimeUnit.SECONDS)
                writeTimeout(180, TimeUnit.SECONDS)
                callTimeout(0, TimeUnit.MILLISECONDS)
            }
        }
        install(ContentNegotiation) {
            json(json)
        }
    }

    private val probeClient = HttpClient(OkHttp) {
        engine {
            config {
                connectTimeout(4, TimeUnit.SECONDS)
                readTimeout(6, TimeUnit.SECONDS)
                callTimeout(8, TimeUnit.SECONDS)
            }
        }
        install(ContentNegotiation) {
            json(json)
        }
    }

    private val wsClient = HttpClient(OkHttp) {
        engine {
            config {
                connectTimeout(6, TimeUnit.SECONDS)
                readTimeout(0, TimeUnit.SECONDS)
                pingInterval(20, TimeUnit.SECONDS)
            }
        }
        install(WebSockets) {
            pingIntervalMillis = 20_000L
        }
    }

    // Alias REST operations to bounded restClient while WebSocket sessions use wsClient
    private val client: HttpClient
        get() = restClient

    @Volatile
    private var wsSession: DefaultWebSocketSession? = null
    private val wsSendMutex = Mutex()

    fun close() {
        runCatching { restClient.close() }
        runCatching { mediaClient.close() }
        runCatching { probeClient.close() }
        runCatching { wsClient.close() }
    }

    suspend fun fetchServerInfo(baseUrl: String): Result<ServerInfoDto> = runCatching {
        val resp = probeClient.get("${normalizeUrl(baseUrl)}/api/v1/info")
        ensureSuccess(resp).body()
    }

    suspend fun probeFirstReachableDomain(
        candidates: List<String>,
        expectedFamilyId: String = ""
    ): Result<Pair<String, ServerInfoDto>> = runCatching {
        val unique = candidates
            .mapNotNull { raw -> runCatching { normalizeUrl(raw) }.getOrNull() }
            .distinctBy { it.lowercase() }
        require(unique.isNotEmpty()) { "暂无可用的 HTTPS 域名列表" }
        var lastError: Throwable? = null
        for (domain in unique) {
            val res = fetchServerInfo(domain)
            val info = res.getOrNull()
            if (info != null) {
                if (expectedFamilyId.isNotBlank() && info.familyId.isNotBlank() && info.familyId != expectedFamilyId) {
                    lastError = IllegalStateException("备用域名「$domain」对应的家庭标识不匹配")
                    continue
                }
                return@runCatching domain to info
            }
            lastError = res.exceptionOrNull()
        }
        throw (lastError ?: IllegalStateException("所有已保存的主/备用域名均暂时无法连接"))
    }

    suspend fun tsnetJoin(baseUrl: String, request: TsnetJoinRequest): Result<AuthResponse> = runCatching {
        val resp = client.post("${normalizeUrl(baseUrl)}/api/v1/auth/tsnet-join") {
            contentType(ContentType.Application.Json)
            setBody(request)
        }
        ensureSuccess(resp).body()
    }

    suspend fun passcodeLogin(baseUrl: String, request: PasscodeAuthRequest): Result<AuthResponse> = runCatching {
        val resp = client.post("${normalizeUrl(baseUrl)}/api/v1/auth/passcode-login") {
            contentType(ContentType.Application.Json)
            setBody(request)
        }
        ensureSuccess(resp).body()
    }

    suspend fun login(baseUrl: String, request: LoginRequest): Result<AuthResponse> = runCatching {
        val resp = client.post("${normalizeUrl(baseUrl)}/api/v1/auth/login") {
            contentType(ContentType.Application.Json)
            setBody(request)
        }
        ensureSuccess(resp).body()
    }

    suspend fun changePin(
        baseUrl: String,
        token: String,
        request: ChangePinRequest
    ): Result<AuthResponse> = runCatching {
        val resp = client.post("${normalizeUrl(baseUrl)}/api/v1/auth/change-pin") {
            header(HttpHeaders.Authorization, "Bearer $token")
            contentType(ContentType.Application.Json)
            setBody(request)
        }
        ensureSuccess(resp).body()
    }

    suspend fun updateProfile(
        baseUrl: String,
        token: String,
        displayName: String
    ): Result<MemberDto> = runCatching {
        val resp = client.post("${normalizeUrl(baseUrl)}/api/v1/auth/profile") {
            header(HttpHeaders.Authorization, "Bearer $token")
            contentType(ContentType.Application.Json)
            setBody(UpdateProfileRequest(displayName = displayName))
        }
        ensureSuccess(resp).body()
    }

    suspend fun fetchMembers(baseUrl: String, token: String): Result<List<MemberDto>> = runCatching {
        val resp = client.get("${normalizeUrl(baseUrl)}/api/v1/members") {
            header(HttpHeaders.Authorization, "Bearer $token")
        }
        ensureSuccess(resp).body()
    }

    suspend fun fetchRooms(baseUrl: String, token: String): Result<List<RoomDto>> = runCatching {
        val resp = client.get("${normalizeUrl(baseUrl)}/api/v1/rooms") {
            header(HttpHeaders.Authorization, "Bearer $token")
        }
        ensureSuccess(resp).body()
    }

    suspend fun updateRoomConfig(
        baseUrl: String,
        token: String,
        roomId: String,
        visibleToAll: Boolean,
        visibleMemberIds: List<String>,
        aiEnabled: Boolean
    ): Result<RoomDto> = runCatching {
        val encodedRoomId = encodePathSegment(roomId)
        val resp = client.post("${normalizeUrl(baseUrl)}/api/v1/admin/rooms/$encodedRoomId/config") {
            header(HttpHeaders.Authorization, "Bearer $token")
            contentType(ContentType.Application.Json)
            setBody(
                UpdateRoomConfigRequest(
                    visibleToAll = visibleToAll,
                    visibleMemberIds = visibleMemberIds,
                    aiEnabled = aiEnabled
                )
            )
        }
        ensureSuccess(resp).body()
    }

    suspend fun createPrivateRoom(
        baseUrl: String,
        token: String,
        request: CreateRoomRequest
    ): Result<RoomDto> = runCatching {
        val resp = client.post("${normalizeUrl(baseUrl)}/api/v1/admin/rooms") {
            header(HttpHeaders.Authorization, "Bearer $token")
            contentType(ContentType.Application.Json)
            setBody(request)
        }
        ensureSuccess(resp).body()
    }

    suspend fun deletePrivateRoom(
        baseUrl: String,
        token: String,
        roomId: String
    ): Result<Unit> = runCatching {
        val encodedRoomId = encodePathSegment(roomId)
        val resp = client.delete("${normalizeUrl(baseUrl)}/api/v1/admin/rooms/$encodedRoomId") {
            header(HttpHeaders.Authorization, "Bearer $token")
        }
        ensureSuccess(resp)
    }

    suspend fun openDmRoom(
        baseUrl: String,
        token: String,
        peerMemberId: String
    ): Result<RoomDto> = runCatching {
        val resp = client.post("${normalizeUrl(baseUrl)}/api/v1/rooms/dm") {
            header(HttpHeaders.Authorization, "Bearer $token")
            contentType(ContentType.Application.Json)
            setBody(OpenDmRoomRequest(peerMemberId = peerMemberId))
        }
        ensureSuccess(resp).body()
    }

    suspend fun fetchWipeTombstones(
        baseUrl: String,
        token: String,
        roomId: String = ""
    ): Result<List<WipeTombstoneDto>> = runCatching {
        val resp = client.get("${normalizeUrl(baseUrl)}/api/v1/wipes") {
            header(HttpHeaders.Authorization, "Bearer $token")
            if (roomId.isNotBlank()) {
                url { parameters.append("roomId", roomId) }
            }
        }
        ensureSuccess(resp).body()
    }

    suspend fun wipeMessages(
        baseUrl: String,
        token: String,
        request: WipeMessagesRequest
    ): Result<WipeTombstoneDto> = runCatching {
        val resp = client.post("${normalizeUrl(baseUrl)}/api/v1/wipes") {
            header(HttpHeaders.Authorization, "Bearer $token")
            contentType(ContentType.Application.Json)
            setBody(request)
        }
        ensureSuccess(resp).body()
    }

    suspend fun fetchMessages(
        baseUrl: String,
        token: String,
        roomId: String,
        before: Long? = null
    ): Result<List<MessageDto>> = runCatching {
        val encodedRoomId = encodePathSegment(roomId)
        val query = if (before != null) "?before=$before" else ""
        val resp = client.get("${normalizeUrl(baseUrl)}/api/v1/rooms/$encodedRoomId/messages$query") {
            header(HttpHeaders.Authorization, "Bearer $token")
        }
        ensureSuccess(resp).body()
    }

    suspend fun sendMessageRest(
        baseUrl: String,
        token: String,
        roomId: String,
        request: SendMessageRequest
    ): Result<MessageDto> = runCatching {
        val encodedRoomId = encodePathSegment(roomId)
        val resp = client.post("${normalizeUrl(baseUrl)}/api/v1/rooms/$encodedRoomId/messages") {
            header(HttpHeaders.Authorization, "Bearer $token")
            contentType(ContentType.Application.Json)
            setBody(request)
        }
        ensureSuccess(resp).body()
    }

    suspend fun uploadEncryptedMedia(
        baseUrl: String,
        token: String,
        roomId: String,
        encryptedBytes: ByteArray
    ): Result<MediaUploadResponse> = runCatching {
        val encodedRoomId = encodePathSegment(roomId)
        val resp = mediaClient.post("${normalizeUrl(baseUrl)}/api/v1/rooms/$encodedRoomId/media") {
            header(HttpHeaders.Authorization, "Bearer $token")
            contentType(ContentType.Application.OctetStream)
            setBody(encryptedBytes)
        }
        ensureSuccess(resp).body()
    }

    suspend fun uploadEncryptedMediaFile(
        baseUrl: String,
        token: String,
        roomId: String,
        encryptedFile: File,
        onProgress: (Int) -> Unit = {}
    ): Result<MediaUploadResponse> = runCatching {
        require(encryptedFile.exists() && encryptedFile.isFile && encryptedFile.length() > 0L) {
            "加密媒体文件为空"
        }
        val totalBytes = encryptedFile.length().coerceAtLeast(1L)
        val encodedRoomId = encodePathSegment(roomId)
        val targetUrl = "${normalizeUrl(baseUrl)}/api/v1/rooms/$encodedRoomId/media"
        withContext(Dispatchers.IO) {
            val conn = (URL(targetUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 15_000
                readTimeout = 300_000
                doOutput = true
                setRequestProperty("Authorization", "Bearer $token")
                setRequestProperty("Content-Type", "application/octet-stream")
                setFixedLengthStreamingMode(totalBytes)
            }
            try {
                var sentBytes = 0L
                var lastPct = -1
                conn.outputStream.use { out ->
                    FileInputStream(encryptedFile).use { inp ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val n = inp.read(buf)
                            if (n <= 0) break
                            out.write(buf, 0, n)
                            sentBytes += n
                            val pct = ((sentBytes * 100L) / totalBytes).toInt().coerceIn(0, 99)
                            if (pct != lastPct) {
                                lastPct = pct
                                onProgress(pct)
                            }
                        }
                    }
                    out.flush()
                }
                val code = conn.responseCode
                val bodyText = (if (code in 200..299) conn.inputStream else conn.errorStream)
                    ?.bufferedReader(StandardCharsets.UTF_8)
                    ?.use { it.readText() }
                    .orEmpty()
                if (code == 401) {
                    throw UnauthorizedSessionException("登录凭证已失效，请重新登录")
                }
                if (code !in 200..299) {
                    val errMsg = runCatching { json.decodeFromString<ErrorResponse>(bodyText).error }.getOrNull()
                        ?: "上传失败 ($code)"
                    throw IllegalStateException(errMsg)
                }
                onProgress(100)
                json.decodeFromString<MediaUploadResponse>(bodyText)
            } finally {
                conn.disconnect()
            }
        }
    }

    suspend fun downloadEncryptedMedia(
        baseUrl: String,
        token: String,
        roomId: String,
        mediaId: String
    ): Result<ByteArray> = runCatching {
        val encodedRoomId = encodePathSegment(roomId)
        val encodedMediaId = encodePathSegment(mediaId)
        val resp = mediaClient.get("${normalizeUrl(baseUrl)}/api/v1/rooms/$encodedRoomId/media/$encodedMediaId") {
            header(HttpHeaders.Authorization, "Bearer $token")
        }
        ensureSuccess(resp).body()
    }

    suspend fun downloadEncryptedMediaToFile(
        baseUrl: String,
        token: String,
        roomId: String,
        mediaId: String,
        destFile: File
    ): Result<File> = runCatching {
        val encodedRoomId = encodePathSegment(roomId)
        val encodedMediaId = encodePathSegment(mediaId)
        val targetUrl = "${normalizeUrl(baseUrl)}/api/v1/rooms/$encodedRoomId/media/$encodedMediaId"
        destFile.parentFile?.mkdirs()
        withContext(Dispatchers.IO) {
            val conn = (URL(targetUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 10_000
                readTimeout = 300_000
                setRequestProperty("Authorization", "Bearer $token")
            }
            try {
                val code = conn.responseCode
                if (code == 401) {
                    throw UnauthorizedSessionException("登录凭证已失效，请重新登录")
                }
                if (code !in 200..299) {
                    val errText = conn.errorStream?.bufferedReader(StandardCharsets.UTF_8)?.use { it.readText() }.orEmpty()
                    val errMsg = runCatching { json.decodeFromString<ErrorResponse>(errText).error }.getOrNull()
                        ?: "媒体下载失败 ($code)"
                    throw IllegalStateException(errMsg)
                }
                conn.inputStream.use { inp ->
                    FileOutputStream(destFile).use { out ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val n = inp.read(buf)
                            if (n <= 0) break
                            out.write(buf, 0, n)
                        }
                    }
                }
                destFile
            } finally {
                conn.disconnect()
            }
        }
    }.onFailure {
        runCatching { destFile.delete() }
    }

    suspend fun fetchVideoRoomStatus(baseUrl: String, token: String): Result<VideoRoomStateDto> = runCatching {
        val resp = client.get("${normalizeUrl(baseUrl)}/api/v1/video-room/status") {
            if (token.isNotBlank()) header(HttpHeaders.Authorization, "Bearer $token")
        }
        ensureSuccess(resp).body()
    }

    suspend fun updateFallbackDomains(
        baseUrl: String,
        token: String,
        primaryDomain: String,
        fallbackDomains: List<String>
    ): Result<ServerInfoDto> = runCatching {
        val resp = client.post("${normalizeUrl(baseUrl)}/api/v1/admin/fallback-domains") {
            header(HttpHeaders.Authorization, "Bearer $token")
            contentType(ContentType.Application.Json)
            setBody(
                UpdateFallbackDomainsRequest(
                    primaryDomain = primaryDomain,
                    fallbackDomains = fallbackDomains
                )
            )
        }
        ensureSuccess(resp).body()
    }

    suspend fun fetchAdminOverview(baseUrl: String, token: String): Result<AdminOverviewDto> = runCatching {
        val resp = client.get("${normalizeUrl(baseUrl)}/api/v1/admin/overview") {
            header(HttpHeaders.Authorization, "Bearer $token")
        }
        ensureSuccess(resp).body()
    }

    suspend fun authorizePhone(
        baseUrl: String,
        token: String,
        phone: String,
        note: String = ""
    ): Result<AdminAuthorizePhoneResponse> = runCatching {
        val resp = client.post("${normalizeUrl(baseUrl)}/api/v1/admin/authorized-phones") {
            header(HttpHeaders.Authorization, "Bearer $token")
            contentType(ContentType.Application.Json)
            setBody(AdminAuthorizePhoneRequest(phone = phone, note = note))
        }
        ensureSuccess(resp).body()
    }

    suspend fun revokeAuthorizedPhone(
        baseUrl: String,
        token: String,
        phone: String
    ): Result<AdminOverviewDto> = runCatching {
        val encodedPhone = encodePathSegment(phone)
        val resp = client.delete("${normalizeUrl(baseUrl)}/api/v1/admin/authorized-phones/$encodedPhone") {
            header(HttpHeaders.Authorization, "Bearer $token")
        }
        ensureSuccess(resp).body()
    }

    suspend fun setRegistrationLock(
        baseUrl: String,
        token: String,
        locked: Boolean
    ): Result<AdminOverviewDto> = runCatching {
        val resp = client.post("${normalizeUrl(baseUrl)}/api/v1/admin/registration-lock") {
            header(HttpHeaders.Authorization, "Bearer $token")
            contentType(ContentType.Application.Json)
            setBody(AdminToggleLockRequest(locked = locked))
        }
        ensureSuccess(resp).body()
    }

    suspend fun adminResetMemberPin(
        baseUrl: String,
        token: String,
        memberId: String,
        newPin: String
    ): Result<Unit> = runCatching {
        val encodedMemberId = encodePathSegment(memberId)
        val resp = client.post("${normalizeUrl(baseUrl)}/api/v1/admin/members/$encodedMemberId/reset-pin") {
            header(HttpHeaders.Authorization, "Bearer $token")
            contentType(ContentType.Application.Json)
            setBody(AdminResetPinRequest(newPin = newPin))
        }
        ensureSuccess(resp)
    }

    suspend fun adminRemoveMember(
        baseUrl: String,
        token: String,
        memberId: String
    ): Result<Unit> = runCatching {
        val encodedMemberId = encodePathSegment(memberId)
        val resp = client.delete("${normalizeUrl(baseUrl)}/api/v1/admin/members/$encodedMemberId") {
            header(HttpHeaders.Authorization, "Bearer $token")
        }
        ensureSuccess(resp)
    }

    suspend fun relayP2pMessage(
        baseUrl: String,
        packet: P2pRelayPacket
    ): Result<P2pRelayResponse> = runCatching {
        val resp = client.post("${normalizeUrl(baseUrl)}/api/v1/p2p/relay") {
            contentType(ContentType.Application.Json)
            setBody(packet)
        }
        ensureSuccess(resp).body()
    }

    suspend fun fetchHaMetadata(
        baseUrl: String,
        proof: String
    ): Result<AdminMetadataSnapshot> = runCatching {
        val resp = client.get("${normalizeUrl(baseUrl)}/api/v1/ha/metadata") {
            url { parameters.append("proof", proof) }
        }
        ensureSuccess(resp).body()
    }

    suspend fun pushHaMetadata(
        baseUrl: String,
        proof: String,
        snapshot: AdminMetadataSnapshot
    ): Result<Unit> = runCatching {
        val resp = client.post("${normalizeUrl(baseUrl)}/api/v1/ha/metadata-sync") {
            url { parameters.append("proof", proof) }
            contentType(ContentType.Application.Json)
            setBody(snapshot)
        }
        ensureSuccess(resp)
    }

    suspend fun migrateMessagesToHost(
        baseUrl: String,
        request: HaMigrateMessagesRequest
    ): Result<HaMigrateMessagesResponse> = runCatching {
        val resp = client.post("${normalizeUrl(baseUrl)}/api/v1/ha/migrate-messages") {
            contentType(ContentType.Application.Json)
            setBody(request)
        }
        ensureSuccess(resp).body()
    }

    fun observeWebSocket(
        baseUrl: String,
        token: String,
        onConnected: () -> Unit = {}
    ): Flow<WsServerFrame> = flow {
        val normalized = normalizeUrl(baseUrl)
        val wsBase = when {
            normalized.startsWith("https://", ignoreCase = true) ->
                normalized.replaceFirst(Regex("^https://", RegexOption.IGNORE_CASE), "wss://")
            normalized.startsWith("http://127.0.0.1", ignoreCase = true) ->
                normalized.replaceFirst(Regex("^http://", RegexOption.IGNORE_CASE), "ws://")
            else -> throw IllegalStateException("不支持的 WebSocket 协议")
        }
        val session = try {
            wsClient.webSocketSession("$wsBase/ws/chat") {
                header(HttpHeaders.Authorization, "Bearer $token")
            }
        } catch (err: ClientRequestException) {
            if (err.response.status == HttpStatusCode.Unauthorized) {
                throw UnauthorizedSessionException("登录凭证已失效，请重新登录")
            }
            throw err
        }
        wsSession = session
        onConnected()
        try {
            for (frame in session.incoming) {
                if (frame is Frame.Text) {
                    val decoded = runCatching {
                        json.decodeFromString<WsServerFrame>(frame.readText())
                    }.getOrNull()
                    if (decoded != null) emit(decoded)
                }
            }
            val reason = runCatching { session.closeReason.await() }.getOrNull()
            if (reason?.code == CloseReason.Codes.VIOLATED_POLICY.code) {
                throw UnauthorizedSessionException(reason.message.ifBlank { "登录凭证已失效，请重新登录" })
            }
        } finally {
            if (wsSession === session) {
                wsSession = null
            }
            runCatching { session.close() }
        }
    }

    suspend fun sendWsFrame(frame: WsClientFrame): Result<Unit> = runCatching {
        val session = wsSession ?: error("WebSocket 尚未连接")
        val encoded = json.encodeToString<WsClientFrame>(frame)
        if (frame is WsClientFrame.CallMediaFrame) {
            if (!wsSendMutex.tryLock()) return@runCatching
            try {
                session.send(Frame.Text(encoded))
            } finally {
                wsSendMutex.unlock()
            }
        } else {
            wsSendMutex.withLock {
                session.send(Frame.Text(encoded))
            }
        }
    }

    suspend fun sendEncryptedMessage(frame: WsClientFrame.SendMessage): Result<Unit> = sendWsFrame(frame)

    suspend fun disconnectWebSocket() {
        val session = wsSession
        wsSession = null
        runCatching { session?.close() }
    }

    private suspend fun ensureSuccess(response: HttpResponse): HttpResponse {
        if (response.status.isSuccess()) return response
        val errMsg = runCatching { response.body<ErrorResponse>().error }.getOrNull()
            ?: "请求失败 (${response.status.value})"
        if (response.status == HttpStatusCode.Unauthorized) {
            throw UnauthorizedSessionException(errMsg)
        }
        throw IllegalStateException(errMsg)
    }

    private fun encodePathSegment(raw: String): String =
        URLEncoder.encode(raw, StandardCharsets.UTF_8.name()).replace("+", "%20")

    fun normalizeUrl(url: String): String {
        val trimmed = url.trim().removeSuffix("/")
        if (trimmed.startsWith("http://127.0.0.1", ignoreCase = true) ||
            trimmed.startsWith("http://localhost", ignoreCase = true)
        ) {
            return trimmed
        }
        if (trimmed.startsWith("http://", ignoreCase = true)) {
            throw IllegalStateException("公网连接已禁用明文 HTTP，请通过 tsnet 组网或 HTTPS 专属域名")
        }
        return if (trimmed.startsWith("https://", ignoreCase = true)) {
            trimmed
        } else {
            "https://$trimmed"
        }
    }
}
