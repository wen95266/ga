package com.familychat.core.network

import com.familychat.core.data.AuthorizedPhoneEntity
import com.familychat.core.data.HearthNodeDatabase
import com.familychat.core.data.MemberEntity
import com.familychat.core.data.MessageEntity
import com.familychat.core.data.RoomEntity
import com.familychat.core.data.ServerConfigEntity
import com.familychat.core.data.WipeTombstoneEntity
import com.familychat.core.security.AuthSecurity
import com.familychat.core.security.ServerKeystoreBox
import com.familychat.core.video.VideoRoomManager
import com.familychat.shared.AdminAuthorizePhoneResponse
import com.familychat.shared.AdminAuthorizedPhoneSyncDto
import com.familychat.shared.AdminMemberSyncDto
import com.familychat.shared.AdminMetadataSnapshot
import com.familychat.shared.AdminOverviewDto
import com.familychat.shared.AdminRoomSyncDto
import com.familychat.shared.CryptoBox
import com.familychat.shared.ErrorResponse
import com.familychat.shared.HearthProtocol
import com.familychat.shared.MemberDto
import com.familychat.shared.MessageDto
import com.familychat.shared.P2pRelayPacket
import com.familychat.shared.RoomDto
import com.familychat.shared.ServerInfoDto
import com.familychat.shared.VideoRoomStateDto
import com.familychat.shared.WipeTombstoneDto
import com.familychat.shared.WsClientFrame
import com.familychat.shared.WsServerFrame
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.install
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.netty.NettyApplicationEngine
import io.ktor.server.plugins.BadRequestException
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.plugins.statuspages.StatusPages
import io.ktor.server.request.header
import io.ktor.server.response.respond
import io.ktor.server.routing.routing
import io.ktor.server.websocket.WebSockets
import io.ktor.server.websocket.pingPeriod
import io.ktor.server.websocket.timeout
import io.ktor.server.websocket.webSocket
import io.ktor.websocket.CloseReason
import io.ktor.websocket.DefaultWebSocketSession
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.Base64
import java.util.Collections
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Duration.Companion.seconds

/**
 * Local embedded Ktor engine for each member/admin node.
 * Routes are organized across:
 *   - KtorAuthRoutes.kt
 *   - KtorRoomMediaRoutes.kt
 *   - KtorAdminHaRoutes.kt
 * Core lifecycle, WebSocket `/ws/chat`, call/media relay, distributed room queue, and HA snapshots stay here.
 */
class KtorChatEngine(
    internal val db: HearthNodeDatabase,
    internal val mediaDir: File,
    internal val videoRoomManager: VideoRoomManager,
    internal val tsnetAddressProvider: () -> String = { "" },
    internal val onRegistrationLockChanged: (Boolean) -> Unit = {},
    internal val onFallbackDomainsChanged: (String, List<String>) -> Unit = { _, _ -> },
    private val onMetadataSynced: (Long) -> Unit = {},
    internal val onP2pForwardNeeded: suspend (P2pRelayPacket) -> Unit = {},
    private val onProcessChannelAi: suspend (channelKey: String, channelName: String, captionOrText: String, imageBase64: String?, recentContext: List<String>) -> String? = { _, _, _, _, _ -> null }
) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        classDiscriminator = "type"
    }

    private var engine: EmbeddedServer<NettyApplicationEngine, NettyApplicationEngine.Configuration>? = null
    internal var aiScope: CoroutineScope? = null
    private var aiChannel: Channel<ChannelAiTask>? = null
    private data class OutboundWsPayload(val text: String, val isEphemeralMedia: Boolean = false)

    internal val connections = ConcurrentHashMap<String, MutableSet<DefaultWebSocketSession>>()
    private val sessionOutboundChannels = ConcurrentHashMap<DefaultWebSocketSession, Channel<OutboundWsPayload>>()
    private val busyMediaSessions = ConcurrentHashMap.newKeySet<DefaultWebSocketSession>()
    private val pendingDistributedByMemberId = ConcurrentHashMap<String, MutableList<MessageDto>>()
    private val distributedAiContextBuffer = ConcurrentHashMap<String, MutableList<MessageDto>>()
    internal val ephemeralMediaRefs = ConcurrentHashMap<String, EphemeralMediaRef>()
    private val broadcastMutex = Mutex()
    private val lifecycleMutex = Mutex()
    internal val authRateLimiter = AuthRateLimiter()

    private val _onlineMemberIds = MutableStateFlow<Set<String>>(emptySet())
    val onlineMemberIds: StateFlow<Set<String>> = _onlineMemberIds.asStateFlow()

    internal val _p2pIncomingMessages = MutableSharedFlow<MessageDto>(extraBufferCapacity = 64)
    val p2pIncomingMessages: SharedFlow<MessageDto> = _p2pIncomingMessages.asSharedFlow()

    internal val p2pSeenIds = Collections.synchronizedSet(object : LinkedHashSet<String>() {
        override fun add(element: String): Boolean {
            val added = super.add(element)
            if (size > 512) {
                val it = iterator()
                if (it.hasNext()) {
                    it.next()
                    it.remove()
                }
            }
            return added
        }
    })

    suspend fun ensureDefaults(defaultFamilyName: String = "") {
        val configDao = db.configDao()
        if (defaultFamilyName.isNotBlank() && configDao.getValue(KEY_FAMILY_NAME).isNullOrBlank()) {
            configDao.setValue(ServerConfigEntity(KEY_FAMILY_NAME, defaultFamilyName))
        }
        ensureServerSecret()
        ensureFamilyCipherKey()

        val roomDao = db.roomDao()
        roomDao.getAll().forEach { existing ->
            val keepCustomPrivate = existing.isPrivate || existing.id.startsWith(HearthProtocol.PRIVATE_ROOM_PREFIX)
            val keepDm = HearthProtocol.isDmRoomId(existing.id)
            if (existing.id !in HearthProtocol.FIXED_ROOM_IDS && !keepCustomPrivate && !keepDm) {
                roomDao.deleteById(existing.id)
            }
        }

        val fixedDefaults = listOf(
            RoomEntity(
                id = HearthProtocol.ROOM_ID_FAMILY,
                name = "家庭",
                description = "家庭日常沟通交流，默认全体成员可见（分布式本地存储）",
                createdAt = 1L,
                isPublic = false,
                visibleToAll = true,
                visibleMemberIdsCsv = "",
                channelKey = HearthProtocol.CHANNEL_KEY_FAMILY,
                aiEnabled = false,
                isPrivate = false
            ),
            RoomEntity(
                id = HearthProtocol.ROOM_ID_HOMEWORK,
                name = "作业",
                description = "发送题目或拍照，开启 AI 后自动生成通俗辅导（分布式本地存储）",
                createdAt = 2L,
                isPublic = false,
                visibleToAll = true,
                visibleMemberIdsCsv = "",
                channelKey = HearthProtocol.CHANNEL_KEY_HOMEWORK,
                aiEnabled = true,
                isPrivate = false
            ),
            RoomEntity(
                id = HearthProtocol.ROOM_ID_TABLE,
                name = "表格",
                description = "发送图片或文本，开启 AI 后自动整理成规范表格（分布式本地存储）",
                createdAt = 3L,
                isPublic = false,
                visibleToAll = true,
                visibleMemberIdsCsv = "",
                channelKey = HearthProtocol.CHANNEL_KEY_TABLE,
                aiEnabled = true,
                isPrivate = false
            ),
            RoomEntity(
                id = HearthProtocol.ROOM_ID_TASKS,
                name = "任务",
                description = "家庭待办分工与事项提醒（分布式本地存储）",
                createdAt = 4L,
                isPublic = false,
                visibleToAll = true,
                visibleMemberIdsCsv = "",
                channelKey = HearthProtocol.CHANNEL_KEY_TASKS,
                aiEnabled = false,
                isPrivate = false
            ),
            RoomEntity(
                id = HearthProtocol.ROOM_ID_PRIVATE,
                name = "私密",
                description = "私密交流频道，仅授权成员可见（由主管理端持久保存）",
                createdAt = 5L,
                isPublic = false,
                visibleToAll = false,
                visibleMemberIdsCsv = "",
                channelKey = HearthProtocol.CHANNEL_KEY_PRIVATE,
                aiEnabled = false,
                isPrivate = true
            )
        )

        fixedDefaults.forEach { fixed ->
            val current = roomDao.findById(fixed.id)
            if (current == null) {
                roomDao.insert(fixed)
            } else if (current.channelKey != fixed.channelKey || current.isPublic || current.isPrivate != fixed.isPrivate) {
                roomDao.upsert(
                    current.copy(
                        name = fixed.name,
                        description = fixed.description,
                        createdAt = fixed.createdAt,
                        isPublic = false,
                        channelKey = fixed.channelKey,
                        isPrivate = fixed.isPrivate
                    )
                )
            }
        }
    }

    suspend fun start(port: Int) {
        lifecycleMutex.withLock {
            if (engine != null) return
            mediaDir.mkdirs()
            ensureDefaults()

            val workerScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            val workerChannel = Channel<ChannelAiTask>(capacity = 16, onBufferOverflow = BufferOverflow.DROP_OLDEST)
            workerScope.launch {
                for (task in workerChannel) {
                    processAutomatedChannelAiReply(task.room, task.messageId, task.ciphertext, task.iv)
                }
            }
            aiScope = workerScope
            aiChannel = workerChannel

            val server = embeddedServer(Netty, port = port, host = "127.0.0.1") {
                install(ContentNegotiation) {
                    json(json)
                }
                install(WebSockets) {
                    pingPeriod = 20.seconds
                    timeout = 40.seconds
                    maxFrameSize = 2L * 1024L * 1024L
                    masking = false
                }
                install(StatusPages) {
                    exception<BadRequestException> { call, _ ->
                        call.respond(HttpStatusCode.BadRequest, ErrorResponse("请求参数格式无效"))
                    }
                    exception<SerializationException> { call, _ ->
                        call.respond(HttpStatusCode.BadRequest, ErrorResponse("请求参数格式无效"))
                    }
                    exception<Throwable> { call, _ ->
                        call.respond(HttpStatusCode.InternalServerError, ErrorResponse("服务器内部错误"))
                    }
                }

                routing {
                    registerHearthAuthRoutes(this@KtorChatEngine)
                    registerHearthRoomMediaRoutes(this@KtorChatEngine)
                    registerHearthAdminAndHaRoutes(this@KtorChatEngine)

                    webSocket("/ws/chat") {
                        val token = extractBearerToken(call.request.header(HttpHeaders.Authorization))
                            ?: call.request.queryParameters["token"]?.trim()?.takeIf { it.isNotBlank() }
                        val secret = ensureServerSecret()
                        val verified = token?.let { AuthSecurity.verifyToken(it, secret) }
                        val member = verified?.let { db.memberDao().findById(it.memberId) }
                            ?.takeIf { it.tokenVersion == verified.tokenVersion }

                        if (member == null) {
                            close(CloseReason(CloseReason.Codes.VIOLATED_POLICY, "Unauthorized"))
                            return@webSocket
                        }

                        val outboundChannel = Channel<OutboundWsPayload>(capacity = 256)
                        sessionOutboundChannels[this] = outboundChannel
                        val writerJob = launch {
                            for (payload in outboundChannel) {
                                val sent = runCatching {
                                    withTimeoutOrNull(2500L) {
                                        send(Frame.Text(payload.text))
                                        true
                                    }
                                }.getOrNull()
                                if (payload.isEphemeralMedia) {
                                    busyMediaSessions.remove(this@webSocket)
                                }
                                if (sent != true) {
                                    break
                                }
                            }
                        }

                        connections.computeIfAbsent(member.id) { ConcurrentHashMap.newKeySet() }.add(this)
                        _onlineMemberIds.value = connections.keys.toSet()
                        broadcastPresence()
                        sendToSession(this, WsServerFrame.VideoRoomState(videoRoomManager.currentSnapshot()))
                        val currentInfo = buildServerInfoDto()
                        if (currentInfo.fallbackDomains.isNotEmpty() || currentInfo.primaryDomain.isNotBlank()) {
                            sendToSession(
                                this,
                                WsServerFrame.FallbackDomainsUpdated(
                                    primaryDomain = currentInfo.primaryDomain,
                                    fallbackDomains = currentInfo.fallbackDomains
                                )
                            )
                        }

                        try {
                            for (frame in incoming) {
                                if (frame is Frame.Text) {
                                    handleClientFrame(member, frame.readText(), this)
                                }
                            }
                        } finally {
                            busyMediaSessions.remove(this)
                            sessionOutboundChannels.remove(this)
                            outboundChannel.close()
                            writerJob.cancel()
                            connections[member.id]?.remove(this)
                            if (connections[member.id]?.isEmpty() == true) {
                                connections.remove(member.id)
                                val updatedRoom = videoRoomManager.leave(member.id)
                                broadcastVideoRoomState(updatedRoom)
                            }
                            _onlineMemberIds.value = connections.keys.toSet()
                            broadcastPresence()
                        }
                    }
                }
            }
            try {
                server.start(wait = false)
                engine = server
            } catch (t: Throwable) {
                runCatching { server.stop(gracePeriodMillis = 100, timeoutMillis = 500) }
                aiChannel?.close()
                aiChannel = null
                aiScope?.cancel()
                aiScope = null
                throw t
            }
        }
    }

    fun stop() {
        runCatching { engine?.stop(gracePeriodMillis = 500, timeoutMillis = 1500) }
        engine = null
        aiChannel?.close()
        aiChannel = null
        aiScope?.cancel()
        aiScope = null
        sessionOutboundChannels.values.forEach { it.close() }
        sessionOutboundChannels.clear()
        connections.clear()
        busyMediaSessions.clear()
        pendingDistributedByMemberId.clear()
        distributedAiContextBuffer.clear()
        ephemeralMediaRefs.clear()
        videoRoomManager.clear()
        _onlineMemberIds.value = emptySet()
    }

    suspend fun broadcastVideoRoomState(state: VideoRoomStateDto) {
        broadcastFrame(WsServerFrame.VideoRoomState(state))
    }

    suspend fun broadcastFallbackDomains(primaryDomain: String, fallbackDomains: List<String>) {
        broadcastFrame(WsServerFrame.FallbackDomainsUpdated(primaryDomain, fallbackDomains))
    }

    suspend fun kickMember(memberId: String) {
        val sessions = connections.remove(memberId)
        sessions?.forEach { session ->
            busyMediaSessions.remove(session)
            sessionOutboundChannels.remove(session)?.close()
            runCatching {
                session.close(CloseReason(CloseReason.Codes.VIOLATED_POLICY, "Session invalidated"))
            }
        }
        val nextRoom = videoRoomManager.leave(memberId)
        broadcastVideoRoomState(nextRoom)
        _onlineMemberIds.value = connections.keys.toSet()
        broadcastPresence()
    }

    suspend fun clearRoomMessages(roomId: String): Int {
        val room = db.roomDao().findById(roomId) ?: return 0
        val toDelete = db.messageDao().getAllByRoom(roomId)
        cleanupMediaFilesForMessages(toDelete)
        val deleted = db.messageDao().deleteByRoom(roomId)
        pendingDistributedByMemberId.values.forEach { list ->
            synchronized(list) { list.removeAll { it.roomId == roomId } }
        }
        distributedAiContextBuffer.remove(roomId)
        ephemeralMediaRefs.entries.removeIf { (_, ref) ->
            val match = ref.roomId == roomId
            if (match) resolveMediaFile(ref.mediaId)?.let { if (it.exists()) runCatching { it.delete() } }
            match
        }
        broadcastMessageToRoom(room, WsServerFrame.RoomCleared(roomId = roomId, cutoffTimestamp = System.currentTimeMillis()))
        broadcastRoomUpdate(
            room = room,
            visibleFrame = WsServerFrame.RoomUpdated(room.toDto(lastMessage = null)),
            notifyInaccessibleRemoved = false
        )
        return deleted
    }

    suspend fun clearAllRoomMessages(): Int {
        val rooms = db.roomDao().getAll()
        val deleted = db.messageDao().deleteAll()
        pendingDistributedByMemberId.clear()
        distributedAiContextBuffer.clear()
        ephemeralMediaRefs.clear()
        clearMediaDirectory()
        rooms.forEach { room ->
            broadcastMessageToRoom(room, WsServerFrame.RoomCleared(roomId = room.id, cutoffTimestamp = System.currentTimeMillis()))
            broadcastRoomUpdate(
                room = room,
                visibleFrame = WsServerFrame.RoomUpdated(room.toDto(lastMessage = null)),
                notifyInaccessibleRemoved = false
            )
        }
        return deleted
    }

    suspend fun runScheduledAutoClean(): Int {
        val now = System.currentTimeMillis()
        var totalDeleted = 0
        val ephemeralCutoff = now - 24L * 60L * 60L * 1000L
        ephemeralMediaRefs.entries.removeIf { (_, ref) ->
            if (ref.createdAt < ephemeralCutoff) {
                resolveMediaFile(ref.mediaId)?.let { if (it.exists()) runCatching { it.delete() } }
                true
            } else false
        }
        db.roomDao().getAll().forEach { room ->
            if (room.autoCleanDays > 0) {
                val cutoff = now - room.autoCleanDays.toLong() * 24L * 60L * 60L * 1000L
                val expired = db.messageDao().getOlderThanByRoom(room.id, cutoff)
                if (expired.isNotEmpty()) cleanupMediaFilesForMessages(expired)
                val deleted = db.messageDao().deleteOlderThanByRoom(room.id, cutoff)
                if (deleted > 0) {
                    totalDeleted += deleted
                    broadcastMessageToRoom(room, WsServerFrame.RoomCleared(roomId = room.id, cutoffTimestamp = cutoff))
                    val lastMsg = if (room.isPrivate) db.messageDao().getLastByRoom(room.id) else null
                    broadcastRoomUpdate(room, WsServerFrame.RoomUpdated(room.toDto(lastMsg)), false)
                }
            }
        }
        return totalDeleted
    }

    fun clearMediaDirectory() {
        runCatching {
            if (mediaDir.exists()) {
                mediaDir.listFiles()?.forEach { file ->
                    if (file.isFile) runCatching { file.delete() }
                }
            }
        }
    }

    suspend fun kickAll() {
        connections.keys.toList().forEach { memberId ->
            connections.remove(memberId)?.forEach { session ->
                busyMediaSessions.remove(session)
                runCatching {
                    session.close(CloseReason(CloseReason.Codes.VIOLATED_POLICY, "Server pairing reset"))
                }
            }
        }
        _onlineMemberIds.value = emptySet()
    }

    internal fun resolveMediaFile(mediaId: String): File? {
        if (!HearthProtocol.isValidUuid(mediaId)) return null
        val base = mediaDir.canonicalFile
        val target = File(base, "${mediaId.trim()}.enc").canonicalFile
        val prefix = base.path + File.separator
        return if (target.path.startsWith(prefix)) target else null
    }

    private suspend fun cleanupMediaFilesForMessages(messages: List<MessageEntity>) {
        if (messages.isEmpty()) return
        val cipherKey = ensureFamilyCipherKey()
        val familyId = db.configDao().getValue(KEY_FAMILY_ID).orEmpty()
        if (cipherKey.isBlank()) return
        val key = CryptoBox.deriveKey(cipherKey, familyId)
        val legacyKey = if (familyId.isNotBlank()) CryptoBox.deriveLegacyKey(cipherKey) else null
        messages.forEach { msg ->
            val plain = CryptoBox.decrypt(msg.ciphertext, msg.iv, key).getOrNull()
                ?: legacyKey?.let { CryptoBox.decrypt(msg.ciphertext, msg.iv, it).getOrNull() }
                ?: return@forEach
            val mediaId = when {
                plain.startsWith(HearthProtocol.MEDIA_IMAGE_REF_PREFIX) ->
                    plain.removePrefix(HearthProtocol.MEDIA_IMAGE_REF_PREFIX).substringBefore('|').substringBefore(';').trim()
                plain.startsWith(HearthProtocol.MEDIA_VOICE_REF_PREFIX) ->
                    plain.removePrefix(HearthProtocol.MEDIA_VOICE_REF_PREFIX).substringBefore(':').trim()
                plain.startsWith(HearthProtocol.MEDIA_FILE_REF_PREFIX) ->
                    HearthProtocol.parseMediaFileRef(plain)?.mediaId.orEmpty()
                else -> ""
            }
            if (mediaId.isNotBlank()) {
                resolveMediaFile(mediaId)?.let { if (it.exists()) runCatching { it.delete() } }
            }
        }
    }

    internal suspend fun authenticate(call: ApplicationCall): MemberEntity? {
        val auth = extractBearerToken(call.request.header(HttpHeaders.Authorization))
            ?: call.request.queryParameters["token"]?.trim()?.takeIf { it.isNotBlank() }
        val secret = ensureServerSecret()
        val verified = auth?.let { AuthSecurity.verifyToken(it, secret) }
        val member = verified?.let { db.memberDao().findById(it.memberId) }
            ?.takeIf { it.tokenVersion == verified.tokenVersion }
        if (member == null) {
            call.respond(HttpStatusCode.Unauthorized, ErrorResponse("未登录或凭证已失效"))
            return null
        }
        return member
    }

    internal suspend fun authenticateAdmin(call: ApplicationCall): MemberEntity? {
        val member = authenticate(call) ?: return null
        val authorizedAdmin = db.configDao().getValue(KEY_AUTHORIZED_ADMIN) ?: ""
        val normalizedAdmin = HearthProtocol.normalizePhone(authorizedAdmin)
        val isAuthorizedAdmin = normalizedAdmin.isNotBlank() &&
            HearthProtocol.normalizePhone(member.phone).equals(normalizedAdmin, ignoreCase = true)
        if (!member.isAdmin && !isAuthorizedAdmin) {
            call.respond(HttpStatusCode.Forbidden, ErrorResponse("仅家庭管理员可执行此操作"))
            return null
        }
        return member
    }

    suspend fun ensureServerSecret(): String {
        val configDao = db.configDao()
        val raw = configDao.getValue(KEY_SERVER_SECRET)
        val unsealed = ServerKeystoreBox.unseal(raw)
        if (unsealed.isNotBlank()) {
            if (!ServerKeystoreBox.isSealed(raw)) {
                configDao.setValue(ServerConfigEntity(KEY_SERVER_SECRET, ServerKeystoreBox.seal(unsealed)))
            }
            return unsealed
        }
        val generated = AuthSecurity.generateServerSecret()
        configDao.setValue(ServerConfigEntity(KEY_SERVER_SECRET, ServerKeystoreBox.seal(generated)))
        return generated
    }

    suspend fun ensureFamilyCipherKey(): String {
        val configDao = db.configDao()
        val raw = configDao.getValue(KEY_FAMILY_CIPHER_KEY)
        val unsealed = ServerKeystoreBox.unseal(raw)
        if (unsealed.isNotBlank()) {
            if (!ServerKeystoreBox.isSealed(raw)) {
                configDao.setValue(ServerConfigEntity(KEY_FAMILY_CIPHER_KEY, ServerKeystoreBox.seal(unsealed)))
            }
            return unsealed
        }
        val generated = AuthSecurity.generateFamilyCipherKey()
        configDao.setValue(ServerConfigEntity(KEY_FAMILY_CIPHER_KEY, ServerKeystoreBox.seal(generated)))
        return generated
    }

    internal suspend fun computeOccupiedFamilySlots(authorizedAdmin: String): Int {
        val slots = linkedSetOf<String>()
        val normAdmin = HearthProtocol.normalizePhone(authorizedAdmin)
        if (normAdmin.isNotBlank()) slots += "phone:${normAdmin.lowercase()}"
        db.authorizedPhoneDao().getAll().forEach { entry ->
            val p = HearthProtocol.normalizePhone(entry.phone)
            if (p.isNotBlank()) slots += "phone:${p.lowercase()}"
        }
        db.memberDao().getAll().forEach { member ->
            val p = HearthProtocol.normalizePhone(member.phone)
            if (p.isNotBlank()) slots += "phone:${p.lowercase()}" else slots += "member:${member.id}"
        }
        return slots.size
    }

    internal suspend fun buildServerInfoDto(): ServerInfoDto {
        val configDao = db.configDao()
        val familyName = configDao.getValue(KEY_FAMILY_NAME)?.ifBlank { null } ?: "加密聊天室"
        val familyId = configDao.getValue(KEY_FAMILY_ID) ?: ""
        val authorizedAdmin = configDao.getValue(KEY_AUTHORIZED_ADMIN) ?: ""
        val normalizedAdmin = HearthProtocol.normalizePhone(authorizedAdmin)
        val paired = configDao.getValue(KEY_PAIRED) == "true"
        val registrationLocked = configDao.getValue(KEY_REGISTRATION_LOCKED) == "true"
        val adminRegistered = db.memberDao().findAdmin() != null || (
            normalizedAdmin.isNotBlank() && db.memberDao().findByPhone(normalizedAdmin) != null
            )
        val primaryDomain = configDao.getValue(KEY_TUNNEL_DOMAIN).orEmpty()
        val extraFallbacks = configDao.getValue(KEY_FALLBACK_DOMAINS).orEmpty()
            .split(",")
            .map { it.trim() }
            .filter { it.isNotBlank() }
        val allDomains = HearthProtocol.mergeDomains(primaryDomain, extraFallbacks)
        val videoState = videoRoomManager.currentSnapshot()
        return ServerInfoDto(
            familyName = familyName,
            memberCount = db.memberDao().count(),
            roomCount = db.roomDao().count(),
            familyId = familyId,
            authorizedAdminAccount = authorizedAdmin,
            paired = paired,
            adminRegistered = adminRegistered,
            registrationLocked = registrationLocked,
            tsnetAddress = tsnetAddressProvider(),
            primaryDomain = primaryDomain,
            fallbackDomains = allDomains,
            videoRoomActive = videoState.active,
            videoRoomParticipantCount = videoState.participants.size
        )
    }

    internal suspend fun buildAdminOverview(): AdminOverviewDto {
        val configDao = db.configDao()
        val authorizedAdmin = configDao.getValue(KEY_AUTHORIZED_ADMIN) ?: ""
        val normalizedAdmin = HearthProtocol.normalizePhone(authorizedAdmin)
        val authorizedPhones = db.authorizedPhoneDao().getAll().map { it.toDto(normalizedAdmin) }
        val occupiedSlots = computeOccupiedFamilySlots(authorizedAdmin)
        return AdminOverviewDto(
            familyName = configDao.getValue(KEY_FAMILY_NAME)?.ifBlank { null } ?: "加密聊天室",
            familyId = configDao.getValue(KEY_FAMILY_ID) ?: "",
            registrationLocked = configDao.getValue(KEY_REGISTRATION_LOCKED) == "true",
            authorizedAdminAccount = authorizedAdmin,
            memberCount = db.memberDao().count(),
            roomCount = db.roomDao().count(),
            messageCount = db.messageDao().count(),
            authorizedPhones = authorizedPhones,
            maxFamilySlots = HearthProtocol.MAX_FAMILY_SLOTS,
            occupiedSlots = occupiedSlots
        )
    }

    suspend fun getAdminOverviewLocal(): AdminOverviewDto = buildAdminOverview()

    suspend fun listMembersLocal(): List<MemberDto> {
        val online = _onlineMemberIds.value
        return db.memberDao().getAll().map { it.toDto(online = it.id in online) }
    }

    suspend fun listRoomsLocal(): List<RoomDto> {
        ensureDefaults()
        return db.roomDao().getAll()
            .filter { !HearthProtocol.isDmRoomId(it.id) }
            .map { room ->
                room.toDto(if (room.isPrivate) db.messageDao().getLastByRoom(room.id) else null)
            }
    }

    suspend fun createPrivateRoomLocal(
        name: String,
        description: String,
        visibleMemberIds: List<String>,
        aiEnabled: Boolean,
        creatorId: String? = null
    ): Result<RoomDto> = runCatching {
        val cleanName = name.trim().take(24)
        require(cleanName.isNotEmpty()) { "请输入私密频道名称" }
        val cleanDesc = description.trim().ifBlank { "管理端创建的私密频道（仅指定成员可见 · 历史存主管理端）" }
        val allowed = (visibleMemberIds + listOfNotNull(creatorId))
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .distinct()
        val room = RoomEntity(
            id = "${HearthProtocol.PRIVATE_ROOM_PREFIX}${UUID.randomUUID().toString().take(8)}",
            name = cleanName,
            description = cleanDesc,
            createdAt = System.currentTimeMillis(),
            isPublic = false,
            visibleToAll = false,
            visibleMemberIdsCsv = allowed.joinToString(","),
            channelKey = HearthProtocol.CHANNEL_KEY_PRIVATE,
            aiEnabled = aiEnabled,
            autoCleanDays = 0,
            isPrivate = true
        )
        db.roomDao().upsert(room)
        val dto = room.toDto(lastMessage = null)
        broadcastRoomUpdate(room, WsServerFrame.RoomCreated(dto), notifyInaccessibleRemoved = false)
        dto
    }

    suspend fun deletePrivateRoomLocal(roomId: String): Result<Unit> = runCatching {
        require(roomId !in HearthProtocol.FIXED_ROOM_IDS) { "固定频道不可删除" }
        val existing = db.roomDao().findById(roomId) ?: error("私密频道不存在")
        require(existing.isPrivate || roomId.startsWith(HearthProtocol.PRIVATE_ROOM_PREFIX)) {
            "仅支持删除管理员创建的私密频道"
        }
        val toDelete = db.messageDao().getAllByRoom(roomId)
        cleanupMediaFilesForMessages(toDelete)
        db.messageDao().deleteByRoom(roomId)
        db.roomDao().deleteById(roomId)
        distributedAiContextBuffer.remove(roomId)
        broadcastFrame(WsServerFrame.RoomRemoved(roomId))
    }

    internal suspend fun openDmRoomForMember(member: MemberEntity, peerMemberId: String): Result<RoomDto> = runCatching {
        val cleanPeer = peerMemberId.trim()
        require(cleanPeer.isNotBlank() && cleanPeer != member.id) { "请选择有效的联系人发起私聊" }
        val peer = db.memberDao().findById(cleanPeer) ?: error("对方成员不存在或已离线移除")
        val dmRoomId = HearthProtocol.buildDmRoomId(member.id, peer.id)
        val existing = db.roomDao().findById(dmRoomId)
        if (existing != null) {
            return@runCatching existing.toDto(lastMessage = null)
        }
        val dmRoom = RoomEntity(
            id = dmRoomId,
            name = "${member.displayName} · ${peer.displayName}",
            description = "成员一对一分布式私聊（防截屏 · 禁下载 · 任一方删除即双向销毁）",
            createdAt = System.currentTimeMillis(),
            isPublic = false,
            visibleToAll = false,
            visibleMemberIdsCsv = listOf(member.id, peer.id).sorted().joinToString(","),
            channelKey = HearthProtocol.CHANNEL_KEY_DM,
            aiEnabled = false,
            autoCleanDays = 0,
            isPrivate = false
        )
        db.roomDao().upsert(dmRoom)
        val dto = dmRoom.toDto(lastMessage = null)
        broadcastMessageToRoom(dmRoom, WsServerFrame.RoomCreated(dto))
        dto
    }

    suspend fun setRegistrationLockLocal(locked: Boolean): AdminOverviewDto {
        db.configDao().setValue(ServerConfigEntity(KEY_REGISTRATION_LOCKED, locked.toString()))
        onRegistrationLockChanged(locked)
        return buildAdminOverview()
    }

    suspend fun authorizeMemberPhoneLocal(phone: String, note: String): Result<AdminAuthorizePhoneResponse> = runCatching {
        val cleanPhone = HearthProtocol.normalizePhone(phone)
        require(cleanPhone.length >= 3) { "请输入有效的成员账号或手机号（至少 3 位）" }
        val authorizedAdmin = HearthProtocol.normalizePhone(
            db.configDao().getValue(KEY_AUTHORIZED_ADMIN) ?: ""
        )
        require(!cleanPhone.equals(authorizedAdmin, ignoreCase = true)) {
            "无需为管理员本人额外生成成员口令"
        }
        val existingAuthorized = db.authorizedPhoneDao().findByPhone(cleanPhone)
        val existingMember = db.memberDao().findByPhone(cleanPhone)
        if (existingAuthorized == null && existingMember == null) {
            val occupiedSlots = computeOccupiedFamilySlots(authorizedAdmin)
            require(occupiedSlots < HearthProtocol.MAX_FAMILY_SLOTS) {
                "最多仅支持 ${HearthProtocol.MAX_FAMILY_SLOTS} 个家庭成员名额"
            }
        }
        val passcode16 = AuthSecurity.generatePasscode16()
        val salt = AuthSecurity.generateSalt()
        val hash = AuthSecurity.hashPin(passcode16, salt)
        val entity = AuthorizedPhoneEntity(
            phone = cleanPhone,
            note = note.trim(),
            passcode = ServerKeystoreBox.seal(passcode16),
            passcodeHash = hash,
            passcodeSalt = salt,
            syncedToManager = true,
            createdAt = System.currentTimeMillis(),
            usedByMemberId = existingMember?.id,
            usedByDisplayName = existingMember?.displayName
        )
        db.authorizedPhoneDao().insert(entity)
        val savedDto = db.authorizedPhoneDao().findByPhone(cleanPhone)?.toDto(authorizedAdmin)
        AdminAuthorizePhoneResponse(overview = buildAdminOverview(), authorizedPhone = savedDto)
    }

    suspend fun revokeAuthorizedPhoneLocal(phone: String): Result<AdminOverviewDto> = runCatching {
        val cleanPhone = HearthProtocol.normalizePhone(phone)
        val authorizedAdmin = HearthProtocol.normalizePhone(
            db.configDao().getValue(KEY_AUTHORIZED_ADMIN) ?: ""
        )
        require(cleanPhone.isNotBlank() && !cleanPhone.equals(authorizedAdmin, ignoreCase = true)) {
            "不能撤销管理员本人账号"
        }
        db.authorizedPhoneDao().deleteByPhone(cleanPhone)
        val boundMember = db.memberDao().findByPhone(cleanPhone)
        if (boundMember != null && !boundMember.isAdmin) {
            db.memberDao().bumpTokenVersion(boundMember.id)
            db.memberDao().deleteById(boundMember.id)
            kickMember(boundMember.id)
        }
        buildAdminOverview()
    }

    suspend fun updateRoomConfigLocal(
        roomId: String,
        visibleToAll: Boolean,
        visibleMemberIds: List<String>,
        aiEnabled: Boolean
    ): Result<RoomDto> = runCatching {
        val existing = db.roomDao().findById(roomId) ?: error("频道不存在")
        val allowedIds = visibleMemberIds.map { it.trim() }.filter { it.isNotBlank() }.distinct()
        val effectiveVisibleToAll = if (existing.isPrivate) false else visibleToAll
        val csv = if (effectiveVisibleToAll) "" else allowedIds.joinToString(",")
        db.roomDao().updateConfig(roomId, effectiveVisibleToAll, csv, aiEnabled)
        val updated = db.roomDao().findById(roomId) ?: existing.copy(
            visibleToAll = effectiveVisibleToAll,
            visibleMemberIdsCsv = csv,
            aiEnabled = aiEnabled
        )
        val dto = updated.toDto(if (updated.isPrivate) db.messageDao().getLastByRoom(roomId) else null)
        broadcastRoomUpdate(updated, WsServerFrame.RoomUpdated(dto), notifyInaccessibleRemoved = true)
        dto
    }

    suspend fun setRoomAutoCleanDaysLocal(roomId: String, days: Int): Result<Unit> = runCatching {
        val room = db.roomDao().findById(roomId) ?: error("频道不存在")
        val safeDays = days.coerceAtLeast(0)
        db.roomDao().updateAutoCleanDays(roomId, safeDays)
        if (safeDays > 0) {
            runScheduledAutoClean()
        } else {
            val lastMsg = if (room.isPrivate) db.messageDao().getLastByRoom(roomId) else null
            broadcastRoomUpdate(room.copy(autoCleanDays = 0), WsServerFrame.RoomUpdated(room.toDto(lastMsg)), false)
        }
    }

    suspend fun resetMemberPinLocal(memberId: String, newPin: String): Result<Unit> = runCatching {
        require(newPin.length >= 4) { "新密码至少需要 4 位" }
        val target = db.memberDao().findById(memberId) ?: error("成员不存在")
        val salt = AuthSecurity.generateSalt()
        val pinHash = AuthSecurity.hashPin(newPin, salt)
        db.memberDao().updatePinAndBumpVersion(target.id, pinHash, salt)
        kickMember(target.id)
    }

    suspend fun removeMemberLocal(memberId: String): Result<Unit> = runCatching {
        val target = db.memberDao().findById(memberId) ?: error("成员不存在")
        require(!target.isAdmin) { "不能移除管理员账号" }
        db.memberDao().bumpTokenVersion(target.id)
        db.memberDao().deleteById(target.id)
        if (target.phone.isNotBlank()) {
            db.authorizedPhoneDao().deleteByPhone(target.phone)
        }
        kickMember(target.id)
    }

    private suspend fun handleClientFrame(
        sender: MemberEntity,
        rawText: String,
        session: DefaultWebSocketSession
    ) {
        val frame = runCatching { json.decodeFromString<WsClientFrame>(rawText) }.getOrNull()
        if (frame == null) {
            sendToSession(session, WsServerFrame.ErrorFrame("消息格式无效"))
            return
        }
        when (frame) {
            is WsClientFrame.Ping -> sendToSession(session, WsServerFrame.Pong(frame.timestamp))

            is WsClientFrame.SendMessage -> {
                postMessageFromMember(
                    sender = sender,
                    roomId = frame.roomId,
                    ciphertext = frame.ciphertext,
                    iv = frame.iv,
                    clientMessageId = frame.clientMessageId,
                    replySession = session
                ).onFailure { err ->
                    sendToSession(session, WsServerFrame.ErrorFrame(err.message ?: "消息发送失败"))
                }
            }

            is WsClientFrame.WipeMessages -> {
                val room = db.roomDao().findById(frame.roomId)
                if (room == null) {
                    sendToSession(session, WsServerFrame.ErrorFrame("目标频道不存在"))
                    return
                }
                if (!canMemberAccessRoom(sender, room)) {
                    sendToSession(session, WsServerFrame.ErrorFrame("您无权清理该会话记录"))
                    return
                }
                recordAndBroadcastWipe(
                    actor = sender,
                    room = room,
                    wipeAllRequested = frame.wipeAllSenders,
                    cutoffTimestamp = frame.cutoffTimestamp
                )
            }

            is WsClientFrame.CallInvite -> {
                val targetOnline = frame.targetMemberId.isBlank() ||
                    connections[frame.targetMemberId]?.isNotEmpty() == true
                if (!targetOnline) {
                    sendToSession(
                        session,
                        WsServerFrame.CallHangup(
                            callId = frame.callId,
                            fromMemberId = frame.targetMemberId,
                            targetMemberId = sender.id,
                            reason = "offline"
                        )
                    )
                } else {
                    relayCallFrame(
                        senderId = sender.id,
                        targetMemberId = frame.targetMemberId,
                        frame = WsServerFrame.CallInvite(
                            callId = frame.callId,
                            fromMemberId = sender.id,
                            fromMemberName = sender.displayName,
                            targetMemberId = frame.targetMemberId,
                            mediaType = frame.mediaType
                        )
                    )
                }
            }

            is WsClientFrame.CallAccept -> {
                relayCallFrame(
                    senderId = sender.id,
                    targetMemberId = frame.targetMemberId,
                    frame = WsServerFrame.CallAccept(
                        callId = frame.callId,
                        fromMemberId = sender.id,
                        targetMemberId = frame.targetMemberId
                    )
                )
            }

            is WsClientFrame.CallOffer -> {
                relayCallFrame(
                    senderId = sender.id,
                    targetMemberId = frame.targetMemberId,
                    frame = WsServerFrame.CallOffer(
                        callId = frame.callId,
                        fromMemberId = sender.id,
                        fromMemberName = sender.displayName,
                        targetMemberId = frame.targetMemberId,
                        sdp = frame.sdp,
                        mediaType = frame.mediaType
                    )
                )
            }

            is WsClientFrame.CallAnswer -> {
                relayCallFrame(
                    senderId = sender.id,
                    targetMemberId = frame.targetMemberId,
                    frame = WsServerFrame.CallAnswer(
                        callId = frame.callId,
                        fromMemberId = sender.id,
                        targetMemberId = frame.targetMemberId,
                        sdp = frame.sdp
                    )
                )
            }

            is WsClientFrame.CallIce -> {
                relayCallFrame(
                    senderId = sender.id,
                    targetMemberId = frame.targetMemberId,
                    frame = WsServerFrame.CallIce(
                        callId = frame.callId,
                        fromMemberId = sender.id,
                        targetMemberId = frame.targetMemberId,
                        candidateJson = frame.candidateJson
                    )
                )
            }

            is WsClientFrame.CallHangup -> {
                relayCallFrame(
                    senderId = sender.id,
                    targetMemberId = frame.targetMemberId,
                    frame = WsServerFrame.CallHangup(
                        callId = frame.callId,
                        fromMemberId = sender.id,
                        targetMemberId = frame.targetMemberId,
                        reason = frame.reason
                    )
                )
            }

            is WsClientFrame.CallMediaFrame -> {
                relayEphemeralMediaFrameNonBlocking(
                    senderId = sender.id,
                    callId = frame.callId,
                    targetMemberId = frame.targetMemberId,
                    frame = WsServerFrame.CallMediaFrame(
                        callId = frame.callId,
                        fromMemberId = sender.id,
                        kind = frame.kind,
                        payload = frame.payload
                    )
                )
            }

            is WsClientFrame.VideoRoomJoin -> {
                videoRoomManager.join(
                    memberId = sender.id,
                    displayName = sender.displayName,
                    roleLabel = sender.roleLabel,
                    mediaType = frame.mediaType,
                    micMuted = frame.micMuted,
                    camOff = frame.camOff,
                    invitedMemberIds = frame.invitedMemberIds
                ).onSuccess { next ->
                    broadcastVideoRoomState(next)
                }.onFailure { err ->
                    sendToSession(session, WsServerFrame.ErrorFrame(err.message ?: "无法加入多人视频房间"))
                }
            }

            is WsClientFrame.VideoRoomInvite -> {
                videoRoomManager.inviteMembers(
                    requesterId = sender.id,
                    memberIds = frame.memberIds
                ).onSuccess { next ->
                    broadcastVideoRoomState(next)
                }.onFailure { err ->
                    sendToSession(session, WsServerFrame.ErrorFrame(err.message ?: "邀请联系人失败"))
                }
            }

            is WsClientFrame.VideoRoomLeave -> {
                val next = videoRoomManager.leave(sender.id)
                broadcastVideoRoomState(next)
            }

            is WsClientFrame.VideoRoomToggle -> {
                val next = videoRoomManager.toggleMedia(
                    memberId = sender.id,
                    micMuted = frame.micMuted,
                    camOff = frame.camOff
                )
                broadcastVideoRoomState(next)
            }
        }
    }

    private val recentDistributedMessages = ConcurrentHashMap<String, MessageDto>()

    internal suspend fun postMessageFromMember(
        sender: MemberEntity,
        roomId: String,
        ciphertext: String,
        iv: String,
        clientMessageId: String,
        replySession: DefaultWebSocketSession? = null
    ): Result<MessageDto> {
        if (ciphertext.isBlank() || iv.isBlank()) {
            return Result.failure(IllegalArgumentException("消息密文或随机向量不能为空"))
        }
        val room = db.roomDao().findById(roomId)
            ?: return Result.failure(NoSuchElementException("目标频道不存在"))
        if (!canMemberAccessRoom(sender, room)) {
            return Result.failure(SecurityException("您未被授权在该频道发言"))
        }
        val messageId = clientMessageId.ifBlank { UUID.randomUUID().toString() }
        val resultDto: MessageDto = if (room.isPrivate) {
            val existing = db.messageDao().findById(messageId)
            if (existing != null) {
                val dto = existing.toDto()
                if (replySession != null) {
                    sendToSession(replySession, WsServerFrame.NewMessage(dto))
                }
                return Result.success(dto)
            }
            val entity = MessageEntity(
                id = messageId,
                roomId = roomId,
                senderId = sender.id,
                senderName = sender.displayName,
                senderRole = sender.roleLabel,
                ciphertext = ciphertext,
                iv = iv,
                createdAt = System.currentTimeMillis()
            )
            db.messageDao().insert(entity)
            entity.toDto().also { dto ->
                broadcastMessageToRoom(room, WsServerFrame.NewMessage(dto))
            }
        } else {
            val dedupKey = "${room.id}:$messageId"
            recentDistributedMessages[dedupKey]?.let { existingDto ->
                if (replySession != null) {
                    sendToSession(replySession, WsServerFrame.NewMessage(existingDto))
                }
                return Result.success(existingDto)
            }
            val dto = MessageDto(
                id = messageId,
                roomId = roomId,
                senderId = sender.id,
                senderName = sender.displayName,
                senderRole = sender.roleLabel,
                ciphertext = ciphertext,
                iv = iv,
                createdAt = System.currentTimeMillis()
            )
            if (recentDistributedMessages.size > 800) {
                recentDistributedMessages.keys.take(200).forEach { recentDistributedMessages.remove(it) }
            }
            recentDistributedMessages[dedupKey] = dto
            enqueueDistributedMessage(room, dto, excludeMemberId = sender.id)
            recordDistributedAiContext(room, dto)
            broadcastMessageToRoom(room, WsServerFrame.NewMessage(dto))
            dto
        }

        if (room.aiEnabled && sender.id != HearthProtocol.AI_SENDER_ID) {
            aiChannel?.trySend(ChannelAiTask(room, messageId, ciphertext, iv))
        }
        return Result.success(resultDto)
    }

    private suspend fun relayCallFrame(
        senderId: String,
        targetMemberId: String,
        frame: WsServerFrame
    ) {
        val encoded = json.encodeToString<WsServerFrame>(frame)
        val targets = if (targetMemberId.isNotBlank()) {
            connections[targetMemberId]?.toList().orEmpty()
        } else {
            connections.entries
                .filter { it.key != senderId }
                .flatMap { it.value.toList() }
        }
        dispatchRawFrameToSessions(targets, encoded, timeoutMs = 1500L)
    }

    private fun relayEphemeralMediaFrameNonBlocking(
        senderId: String,
        callId: String,
        targetMemberId: String,
        frame: WsServerFrame.CallMediaFrame
    ) {
        val targets: List<DefaultWebSocketSession> = if (targetMemberId.isNotBlank()) {
            connections[targetMemberId]?.toList().orEmpty()
        } else if (callId == "family-video-room") {
            videoRoomManager.currentSnapshot().participants
                .map { it.memberId }
                .filter { it != senderId }
                .flatMap { pid -> connections[pid]?.toList().orEmpty() }
        } else {
            emptyList()
        }
        if (targets.isEmpty()) return
        val encoded = json.encodeToString<WsServerFrame>(frame)
        targets.forEach { session ->
            val ch = sessionOutboundChannels[session] ?: return@forEach
            if (!busyMediaSessions.add(session)) return@forEach
            val queued = ch.trySend(OutboundWsPayload(encoded, isEphemeralMedia = true))
            if (!queued.isSuccess) {
                busyMediaSessions.remove(session)
            }
        }
    }

    private suspend fun processAutomatedChannelAiReply(
        room: RoomEntity,
        triggerMessageId: String,
        ciphertext: String,
        iv: String
    ) {
        runCatching {
            val cipherKey = ensureFamilyCipherKey()
            val familyId = db.configDao().getValue(KEY_FAMILY_ID).orEmpty()
            if (cipherKey.isBlank()) return
            val key = CryptoBox.deriveKey(cipherKey, familyId)
            val legacyKey = if (familyId.isNotBlank()) CryptoBox.deriveLegacyKey(cipherKey) else null
            val plaintext = CryptoBox.decrypt(ciphertext, iv, key).getOrNull()
                ?: legacyKey?.let { CryptoBox.decrypt(ciphertext, iv, it).getOrNull() }
            if (plaintext.isNullOrBlank()) return
            if (plaintext.startsWith(HearthProtocol.VOICE_MSG_PREFIX) ||
                plaintext.startsWith(HearthProtocol.MEDIA_VOICE_REF_PREFIX)
            ) return

            var captionOrText = plaintext
            var imageBase64: String? = null
            when {
                plaintext.startsWith(HearthProtocol.MEDIA_IMAGE_REF_PREFIX) -> {
                    val rest = plaintext.removePrefix(HearthProtocol.MEDIA_IMAGE_REF_PREFIX)
                    val pipeIdx = rest.indexOf('|')
                    val headerPart = if (pipeIdx >= 0) rest.substring(0, pipeIdx) else rest
                    captionOrText = if (pipeIdx >= 0) rest.substring(pipeIdx + 1).trim() else ""
                    val mediaId = headerPart.substringBefore(';').trim()
                    val encFile = resolveMediaFile(mediaId)
                    if (encFile != null && encFile.exists() && encFile.isFile) {
                        val encBytes = encFile.readBytes()
                        val plainBytes = CryptoBox.decryptBytes(encBytes, key).getOrNull()
                            ?: legacyKey?.let { CryptoBox.decryptBytes(encBytes, it).getOrNull() }
                        if (plainBytes != null && plainBytes.isNotEmpty()) {
                            imageBase64 = Base64.getEncoder().encodeToString(plainBytes)
                        }
                    }
                }

                plaintext.startsWith(HearthProtocol.IMAGE_MSG_PREFIX) -> {
                    val rest = plaintext.removePrefix(HearthProtocol.IMAGE_MSG_PREFIX)
                    val pipeIdx = rest.indexOf('|')
                    val mediaPart = if (pipeIdx >= 0) rest.substring(0, pipeIdx) else rest
                    captionOrText = if (pipeIdx >= 0) rest.substring(pipeIdx + 1).trim() else ""
                    imageBase64 = mediaPart.substringAfter(';', mediaPart).trim().takeIf { it.isNotBlank() }
                }

                plaintext.startsWith(HearthProtocol.MEDIA_FILE_REF_PREFIX) -> {
                    val fileRef = HearthProtocol.parseMediaFileRef(plaintext)
                    if (fileRef == null || fileRef.caption.isBlank()) return
                    captionOrText = "[文件: ${fileRef.fileName}] ${fileRef.caption}"
                }
            }

            val channelKey = room.channelKey.ifBlank {
                when (room.id) {
                    HearthProtocol.ROOM_ID_HOMEWORK -> HearthProtocol.CHANNEL_KEY_HOMEWORK
                    HearthProtocol.ROOM_ID_TABLE -> HearthProtocol.CHANNEL_KEY_TABLE
                    HearthProtocol.ROOM_ID_TASKS -> HearthProtocol.CHANNEL_KEY_TASKS
                    HearthProtocol.ROOM_ID_PRIVATE -> HearthProtocol.CHANNEL_KEY_PRIVATE
                    else -> HearthProtocol.CHANNEL_KEY_FAMILY
                }
            }
            val recentContext = runCatching {
                val recentRaw: List<MessageDto> = if (room.isPrivate) {
                    db.messageDao().getRecentByRoom(room.id, 6).asReversed().map { it.toDto() }
                } else {
                    val buf = distributedAiContextBuffer[room.id]
                    if (buf == null) emptyList() else synchronized(buf) { buf.toList() }
                }
                recentRaw
                    .filter { it.id != triggerMessageId }
                    .mapNotNull { prev ->
                        val dec = CryptoBox.decrypt(prev.ciphertext, prev.iv, key).getOrNull()
                            ?: legacyKey?.let { CryptoBox.decrypt(prev.ciphertext, prev.iv, it).getOrNull() }
                            ?: return@mapNotNull null
                        val summary = when {
                            dec.startsWith(HearthProtocol.VOICE_MSG_PREFIX) ||
                                dec.startsWith(HearthProtocol.MEDIA_VOICE_REF_PREFIX) -> null
                            dec.startsWith(HearthProtocol.MEDIA_IMAGE_REF_PREFIX) ||
                                dec.startsWith(HearthProtocol.IMAGE_MSG_PREFIX) -> {
                                val cap = dec.substringAfter('|', "").trim()
                                if (cap.isNotBlank()) "[图片] $cap" else "[图片]"
                            }
                            dec.startsWith(HearthProtocol.MEDIA_FILE_REF_PREFIX) -> {
                                val ref = HearthProtocol.parseMediaFileRef(dec)
                                if (ref != null) {
                                    if (ref.caption.isNotBlank()) "[文件: ${ref.fileName}] ${ref.caption}" else "[文件: ${ref.fileName}]"
                                } else "[文件]"
                            }
                            else -> dec.trim()
                        }?.takeIf { it.isNotBlank() }
                        summary?.let { "${prev.senderName}: ${it.take(220)}" }
                    }
                    .takeLast(4)
            }.getOrDefault(emptyList())

            val aiReply = onProcessChannelAi(channelKey, room.name, captionOrText, imageBase64, recentContext)
                ?.trim()
                ?.takeIf { it.isNotBlank() }
                ?: return

            val encrypted = CryptoBox.encrypt(aiReply, key)
            val aiDto = MessageDto(
                id = UUID.randomUUID().toString(),
                roomId = room.id,
                senderId = HearthProtocol.AI_SENDER_ID,
                senderName = HearthProtocol.AI_SENDER_NAME,
                senderRole = HearthProtocol.AI_SENDER_ROLE,
                ciphertext = encrypted.ciphertext,
                iv = encrypted.iv,
                createdAt = System.currentTimeMillis()
            )
            if (room.isPrivate) {
                db.messageDao().insert(
                    MessageEntity(
                        id = aiDto.id,
                        roomId = aiDto.roomId,
                        senderId = aiDto.senderId,
                        senderName = aiDto.senderName,
                        senderRole = aiDto.senderRole,
                        ciphertext = aiDto.ciphertext,
                        iv = aiDto.iv,
                        createdAt = aiDto.createdAt
                    )
                )
            } else {
                enqueueDistributedMessage(room, aiDto, excludeMemberId = null)
                recordDistributedAiContext(room, aiDto)
            }
            val latestRoom = db.roomDao().findById(room.id) ?: room
            broadcastMessageToRoom(latestRoom, WsServerFrame.NewMessage(aiDto))
        }
    }

    internal fun recordDistributedAiContext(room: RoomEntity, dto: MessageDto) {
        if (room.isPrivate || !room.aiEnabled) return
        val buf = distributedAiContextBuffer.computeIfAbsent(room.id) {
            Collections.synchronizedList(mutableListOf())
        }
        synchronized(buf) {
            if (buf.none { it.id == dto.id }) {
                buf.add(dto)
                while (buf.size > 8) {
                    buf.removeAt(0)
                }
            }
        }
    }

    private suspend fun isMemberAdmin(member: MemberEntity): Boolean {
        if (member.isAdmin) return true
        val authorizedAdmin = db.configDao().getValue(KEY_AUTHORIZED_ADMIN) ?: ""
        val normalizedAdmin = HearthProtocol.normalizePhone(authorizedAdmin)
        return normalizedAdmin.isNotBlank() &&
            HearthProtocol.normalizePhone(member.phone).equals(normalizedAdmin, ignoreCase = true)
    }

    internal suspend fun canMemberAccessRoom(member: MemberEntity, room: RoomEntity): Boolean {
        HearthProtocol.parseDmMemberIds(room.id)?.let { (a, b) ->
            return member.id == a || member.id == b
        }
        if (room.isPrivate) {
            return if (room.visibleToAll) true else member.id in parseMemberIdsCsv(room.visibleMemberIdsCsv)
        }
        if (room.visibleToAll || isMemberAdmin(member)) return true
        return member.id in parseMemberIdsCsv(room.visibleMemberIdsCsv)
    }

    private suspend fun eligibleMemberIdsForRoom(room: RoomEntity): Set<String> {
        HearthProtocol.parseDmMemberIds(room.id)?.let { (a, b) ->
            return setOf(a, b)
        }
        val allMembers = db.memberDao().getAll()
        if (room.isPrivate) {
            if (room.visibleToAll) return allMembers.map { it.id }.toSet()
            return parseMemberIdsCsv(room.visibleMemberIdsCsv).toSet()
        }
        if (room.visibleToAll) return allMembers.map { it.id }.toSet()
        val allowedSet = parseMemberIdsCsv(room.visibleMemberIdsCsv).toSet()
        return allMembers.filter { isMemberAdmin(it) || it.id in allowedSet }.map { it.id }.toSet()
    }

    internal suspend fun enqueueDistributedMessage(
        room: RoomEntity,
        dto: MessageDto,
        excludeMemberId: String?
    ) {
        val eligibleIds = eligibleMemberIdsForRoom(room)
        eligibleIds.forEach { targetId ->
            if (excludeMemberId != null && targetId == excludeMemberId) return@forEach
            val list = pendingDistributedByMemberId.computeIfAbsent(targetId) {
                Collections.synchronizedList(mutableListOf())
            }
            synchronized(list) {
                if (list.none { it.id == dto.id }) {
                    list.add(dto)
                    while (list.size > 250) {
                        list.removeAt(0)
                    }
                }
            }
        }
    }

    internal fun popPendingDistributedMessages(
        memberId: String,
        roomId: String,
        tombstones: List<WipeTombstoneEntity>
    ): List<MessageDto> {
        val list = pendingDistributedByMemberId[memberId] ?: return emptyList()
        val matched = mutableListOf<MessageDto>()
        synchronized(list) {
            val it = list.iterator()
            while (it.hasNext()) {
                val msg = it.next()
                if (msg.roomId == roomId) {
                    if (!isMessageWipedByTombstones(msg.roomId, msg.senderId, msg.createdAt, tombstones)) {
                        matched.add(msg)
                    }
                    it.remove()
                }
            }
        }
        return matched
    }

    internal fun isMessageWipedByTombstones(
        roomId: String,
        senderId: String,
        createdAt: Long,
        tombstones: List<WipeTombstoneEntity>
    ): Boolean {
        return tombstones.any { t ->
            t.roomId == roomId &&
                createdAt <= t.cutoffTimestamp &&
                (t.wipeAllSenders || t.senderId == senderId)
        }
    }

    internal suspend fun recordAndBroadcastWipe(
        actor: MemberEntity,
        room: RoomEntity,
        wipeAllRequested: Boolean,
        cutoffTimestamp: Long
    ): WipeTombstoneDto {
        val isDm = HearthProtocol.isDmRoomId(room.id)
        val wipeAll = if (isDm) true else (wipeAllRequested && isMemberAdmin(actor))
        val targetSenderId = if (wipeAll) "" else actor.id
        val effectiveCutoff = if (cutoffTimestamp > 0L) cutoffTimestamp else System.currentTimeMillis()
        val entity = WipeTombstoneEntity(
            id = UUID.randomUUID().toString(),
            roomId = room.id,
            senderId = targetSenderId,
            wipeAllSenders = wipeAll,
            cutoffTimestamp = effectiveCutoff,
            createdAt = System.currentTimeMillis()
        )
        db.wipeTombstoneDao().upsert(entity)

        pendingDistributedByMemberId.values.forEach { list ->
            synchronized(list) {
                list.removeAll { msg ->
                    msg.roomId == room.id &&
                        msg.createdAt <= effectiveCutoff &&
                        (wipeAll || msg.senderId == targetSenderId)
                }
            }
        }
        distributedAiContextBuffer[room.id]?.let { buf ->
            synchronized(buf) {
                buf.removeAll { msg ->
                    msg.createdAt <= effectiveCutoff && (wipeAll || msg.senderId == targetSenderId)
                }
            }
        }

        ephemeralMediaRefs.entries.removeIf { (_, ref) ->
            val match = ref.roomId == room.id &&
                ref.createdAt <= effectiveCutoff &&
                (wipeAll || ref.senderId == targetSenderId)
            if (match) {
                resolveMediaFile(ref.mediaId)?.let { if (it.exists()) runCatching { it.delete() } }
            }
            match
        }

        if (room.isPrivate && wipeAll) {
            val toDelete = db.messageDao().getOlderThanByRoom(room.id, effectiveCutoff + 1L)
            cleanupMediaFilesForMessages(toDelete)
            db.messageDao().deleteOlderThanByRoom(room.id, effectiveCutoff + 1L)
        }

        val dto = entity.toDto()
        broadcastMessageToRoom(room, WsServerFrame.MessagesWiped(dto))
        return dto
    }

    internal suspend fun broadcastPresence() {
        val onlineIds = connections.keys.toSet()
        val members = db.memberDao().getAll().map { it.toDto(online = it.id in onlineIds) }
        broadcastFrame(WsServerFrame.Presence(members))
    }

    internal suspend fun broadcastMessageToRoom(room: RoomEntity, frame: WsServerFrame) {
        val dmPair = HearthProtocol.parseDmMemberIds(room.id)
        if (dmPair == null && !room.isPrivate && room.visibleToAll) {
            broadcastFrame(frame)
            return
        }
        val encoded = json.encodeToString<WsServerFrame>(frame)
        val eligibleIds = eligibleMemberIdsForRoom(room)
        val targets = connections.entries
            .filter { it.key in eligibleIds }
            .flatMap { it.value.toList() }
        dispatchRawFrameToSessions(targets, encoded)
    }

    internal suspend fun broadcastRoomUpdate(
        room: RoomEntity,
        visibleFrame: WsServerFrame,
        notifyInaccessibleRemoved: Boolean
    ) {
        val visibleEncoded = json.encodeToString<WsServerFrame>(visibleFrame)
        val removedEncoded = if (notifyInaccessibleRemoved) {
            json.encodeToString<WsServerFrame>(WsServerFrame.RoomRemoved(room.id))
        } else null
        val eligibleIds = eligibleMemberIdsForRoom(room)
        val visibleTargets = mutableListOf<DefaultWebSocketSession>()
        val removedTargets = mutableListOf<DefaultWebSocketSession>()
        connections.forEach { (memberId, sessions) ->
            val snapshot = sessions.toList()
            if (memberId in eligibleIds) {
                visibleTargets.addAll(snapshot)
            } else if (removedEncoded != null) {
                removedTargets.addAll(snapshot)
            }
        }
        dispatchRawFrameToSessions(visibleTargets, visibleEncoded)
        if (removedEncoded != null && removedTargets.isNotEmpty()) {
            dispatchRawFrameToSessions(removedTargets, removedEncoded)
        }
    }

    private suspend fun broadcastFrame(frame: WsServerFrame) {
        val encoded = json.encodeToString<WsServerFrame>(frame)
        val targets = connections.values.flatMap { it.toList() }
        dispatchRawFrameToSessions(targets, encoded)
    }

    private suspend fun dispatchRawFrameToSessions(
        targets: List<DefaultWebSocketSession>,
        encoded: String,
        timeoutMs: Long = 1800L
    ) {
        if (targets.isEmpty()) return
        targets.forEach { session ->
            val ch = sessionOutboundChannels[session]
            if (ch != null) {
                val res = ch.trySend(OutboundWsPayload(encoded, isEphemeralMedia = false))
                if (res.isClosed) {
                    removeStaleSession(session)
                } else if (!res.isSuccess) {
                    val sent = runCatching {
                        withTimeoutOrNull(timeoutMs) {
                            ch.send(OutboundWsPayload(encoded, isEphemeralMedia = false))
                            true
                        }
                    }.getOrNull()
                    if (sent != true) {
                        removeStaleSession(session)
                    }
                }
            } else {
                removeStaleSession(session)
            }
        }
    }

    private fun removeStaleSession(session: DefaultWebSocketSession) {
        busyMediaSessions.remove(session)
        sessionOutboundChannels.remove(session)?.close()
        connections.forEach { (_, list) -> list.remove(session) }
    }

    private suspend fun sendToSession(session: DefaultWebSocketSession, frame: WsServerFrame) {
        val encoded = json.encodeToString<WsServerFrame>(frame)
        val ch = sessionOutboundChannels[session]
        if (ch != null) {
            if (!ch.trySend(OutboundWsPayload(encoded, isEphemeralMedia = false)).isSuccess) {
                runCatching {
                    withTimeoutOrNull(2500L) {
                        ch.send(OutboundWsPayload(encoded, isEphemeralMedia = false))
                    }
                }
            }
        } else {
            runCatching { withTimeoutOrNull(2500L) { session.send(Frame.Text(encoded)) } }
        }
    }

    suspend fun exportMetadataSnapshot(): AdminMetadataSnapshot {
        val configDao = db.configDao()
        val familyId = configDao.getValue(KEY_FAMILY_ID).orEmpty()
        val familyName = configDao.getValue(KEY_FAMILY_NAME).orEmpty()
        val cipherKey = ensureFamilyCipherKey()
        val serverSecret = ensureServerSecret()
        val authorizedAdmin = configDao.getValue(KEY_AUTHORIZED_ADMIN).orEmpty()
        val adminPasscodeHash = configDao.getValue(KEY_ADMIN_PASSCODE_HASH).orEmpty()
        val adminPasscodeSalt = configDao.getValue(KEY_ADMIN_PASSCODE_SALT).orEmpty()
        val registrationLocked = configDao.getValue(KEY_REGISTRATION_LOCKED) == "true"
        val primaryDomain = configDao.getValue(KEY_TUNNEL_DOMAIN).orEmpty()
        val extraFallbacks = configDao.getValue(KEY_FALLBACK_DOMAINS).orEmpty()
            .split(",")
            .map { it.trim() }
            .filter { it.isNotBlank() }
        val allDomains = HearthProtocol.mergeDomains(primaryDomain, extraFallbacks)

        val members = db.memberDao().getAll().map { m ->
            AdminMemberSyncDto(
                id = m.id,
                displayName = m.displayName,
                roleLabel = m.roleLabel,
                pinHash = m.pinHash,
                salt = m.salt,
                createdAt = m.createdAt,
                isAdmin = m.isAdmin,
                tokenVersion = m.tokenVersion,
                phone = m.phone
            )
        }
        val phones = db.authorizedPhoneDao().getAll().map { p ->
            AdminAuthorizedPhoneSyncDto(
                phone = p.phone,
                note = p.note,
                plainPasscode = ServerKeystoreBox.unseal(p.passcode),
                passcodeHash = p.passcodeHash,
                passcodeSalt = p.passcodeSalt,
                createdAt = p.createdAt,
                usedByMemberId = p.usedByMemberId,
                usedByDisplayName = p.usedByDisplayName
            )
        }
        val rooms = db.roomDao().getAll()
            .filter { !HearthProtocol.isDmRoomId(it.id) }
            .map { r ->
                AdminRoomSyncDto(
                    id = r.id,
                    name = r.name,
                    description = r.description,
                    createdAt = r.createdAt,
                    isPublic = r.isPublic,
                    visibleToAll = r.visibleToAll,
                    visibleMemberIdsCsv = r.visibleMemberIdsCsv,
                    channelKey = r.channelKey,
                    aiEnabled = r.aiEnabled,
                    autoCleanDays = r.autoCleanDays,
                    isPrivate = r.isPrivate
                )
            }
        return AdminMetadataSnapshot(
            familyId = familyId,
            familyName = familyName,
            familyCipherKey = cipherKey,
            serverSecret = serverSecret,
            authorizedAdminAccount = authorizedAdmin,
            adminPasscodeHash = adminPasscodeHash,
            adminPasscodeSalt = adminPasscodeSalt,
            registrationLocked = registrationLocked,
            primaryDomain = primaryDomain,
            fallbackDomains = allDomains,
            members = members,
            authorizedPhones = phones,
            rooms = rooms,
            syncedAt = System.currentTimeMillis()
        )
    }

    suspend fun applyMetadataSnapshot(snapshot: AdminMetadataSnapshot) {
        val configDao = db.configDao()
        if (snapshot.familyId.isNotBlank()) {
            configDao.setValue(ServerConfigEntity(KEY_FAMILY_ID, snapshot.familyId))
        }
        if (snapshot.familyName.isNotBlank()) {
            configDao.setValue(ServerConfigEntity(KEY_FAMILY_NAME, snapshot.familyName))
        }
        if (snapshot.familyCipherKey.isNotBlank()) {
            configDao.setValue(ServerConfigEntity(KEY_FAMILY_CIPHER_KEY, ServerKeystoreBox.seal(snapshot.familyCipherKey)))
        }
        if (snapshot.serverSecret.isNotBlank()) {
            configDao.setValue(ServerConfigEntity(KEY_SERVER_SECRET, ServerKeystoreBox.seal(snapshot.serverSecret)))
        }
        if (snapshot.authorizedAdminAccount.isNotBlank()) {
            configDao.setValue(ServerConfigEntity(KEY_AUTHORIZED_ADMIN, snapshot.authorizedAdminAccount))
        }
        if (snapshot.adminPasscodeHash.isNotBlank() && snapshot.adminPasscodeSalt.isNotBlank()) {
            configDao.setValue(ServerConfigEntity(KEY_ADMIN_PASSCODE_HASH, snapshot.adminPasscodeHash))
            configDao.setValue(ServerConfigEntity(KEY_ADMIN_PASSCODE_SALT, snapshot.adminPasscodeSalt))
        }
        configDao.setValue(ServerConfigEntity(KEY_PAIRED, "true"))
        configDao.setValue(ServerConfigEntity(KEY_REGISTRATION_LOCKED, snapshot.registrationLocked.toString()))

        val mergedDomains = HearthProtocol.mergeDomains(snapshot.primaryDomain, snapshot.fallbackDomains)
        if (snapshot.primaryDomain.isNotBlank()) {
            configDao.setValue(ServerConfigEntity(KEY_TUNNEL_DOMAIN, snapshot.primaryDomain))
        }
        configDao.setValue(ServerConfigEntity(KEY_FALLBACK_DOMAINS, mergedDomains.joinToString(",")))

        if (snapshot.members.isNotEmpty()) {
            val remoteIds = snapshot.members.map { it.id }.toSet()
            db.memberDao().getAll().forEach { local ->
                if (local.id !in remoteIds) db.memberDao().deleteById(local.id)
            }
            snapshot.members.forEach { m ->
                db.memberDao().upsert(
                    MemberEntity(
                        id = m.id,
                        displayName = m.displayName,
                        roleLabel = m.roleLabel,
                        pinHash = m.pinHash,
                        salt = m.salt,
                        createdAt = m.createdAt,
                        isAdmin = m.isAdmin,
                        tokenVersion = m.tokenVersion,
                        phone = m.phone
                    )
                )
            }
        }

        if (snapshot.authorizedPhones.isNotEmpty()) {
            val remotePhones = snapshot.authorizedPhones.map { HearthProtocol.normalizePhone(it.phone).lowercase() }.toSet()
            db.authorizedPhoneDao().getAll().forEach { local ->
                if (HearthProtocol.normalizePhone(local.phone).lowercase() !in remotePhones) {
                    db.authorizedPhoneDao().deleteByPhone(local.phone)
                }
            }
            snapshot.authorizedPhones.forEach { p ->
                db.authorizedPhoneDao().insert(
                    AuthorizedPhoneEntity(
                        phone = p.phone,
                        note = p.note,
                        passcode = ServerKeystoreBox.seal(p.plainPasscode),
                        passcodeHash = p.passcodeHash,
                        passcodeSalt = p.passcodeSalt,
                        syncedToManager = true,
                        createdAt = p.createdAt,
                        usedByMemberId = p.usedByMemberId,
                        usedByDisplayName = p.usedByDisplayName
                    )
                )
            }
        }

        if (snapshot.rooms.isNotEmpty()) {
            val remoteRoomIds = snapshot.rooms.map { it.id }.toSet()
            db.roomDao().getAll().forEach { local ->
                if (local.id !in HearthProtocol.FIXED_ROOM_IDS &&
                    !HearthProtocol.isDmRoomId(local.id) &&
                    local.id !in remoteRoomIds
                ) {
                    db.roomDao().deleteById(local.id)
                }
            }
            snapshot.rooms.forEach { r ->
                db.roomDao().upsert(
                    RoomEntity(
                        id = r.id,
                        name = r.name,
                        description = r.description,
                        createdAt = r.createdAt,
                        isPublic = r.isPublic,
                        visibleToAll = r.visibleToAll,
                        visibleMemberIdsCsv = r.visibleMemberIdsCsv,
                        channelKey = r.channelKey,
                        aiEnabled = r.aiEnabled,
                        autoCleanDays = r.autoCleanDays,
                        isPrivate = r.isPrivate
                    )
                )
            }
        }

        val now = System.currentTimeMillis()
        configDao.setValue(ServerConfigEntity(KEY_HA_LAST_SYNC_AT, now.toString()))
        onRegistrationLockChanged(snapshot.registrationLocked)
        onFallbackDomainsChanged(snapshot.primaryDomain, mergedDomains)
        onMetadataSynced(now)
    }

    suspend fun syncMemberIdentityForP2p(familyId: String, cipherKey: String) {
        if (familyId.isBlank() || cipherKey.isBlank()) return
        val configDao = db.configDao()
        configDao.setValue(ServerConfigEntity(KEY_FAMILY_ID, familyId.trim()))
        configDao.setValue(ServerConfigEntity(KEY_FAMILY_CIPHER_KEY, ServerKeystoreBox.seal(cipherKey.trim())))
    }

    suspend fun exportAllMessagesForMigration(): List<MessageDto> =
        db.messageDao().getAllMessages().map { it.toDto() }

    suspend fun clearTemporaryFailoverMessages(): Int {
        val deleted = db.messageDao().deleteAll()
        clearMediaDirectory()
        return deleted
    }

    companion object {
        const val KEY_FAMILY_NAME = "family_name"
        const val KEY_SERVER_SECRET = "server_secret"
        const val KEY_FAMILY_ID = "bound_family_id"
        const val KEY_AUTHORIZED_ADMIN = "authorized_admin_account"
        const val KEY_ADMIN_PASSCODE_HASH = "admin_passcode_hash"
        const val KEY_ADMIN_PASSCODE_SALT = "admin_passcode_salt"
        const val KEY_FAMILY_CIPHER_KEY = "family_cipher_key"
        const val KEY_MANAGER_URL = "management_portal_url"
        const val KEY_TUNNEL_DOMAIN = "tunnel_domain"
        const val KEY_FALLBACK_DOMAINS = "fallback_domains_csv"
        const val KEY_TUNNEL_TOKEN = "tunnel_token"
        const val KEY_TSNET_HOSTNAME = "tsnet_hostname"
        const val KEY_TSNET_CONTROL_URL = "tsnet_control_url"
        const val KEY_PAIRED = "family_paired"
        const val KEY_REGISTRATION_LOCKED = "registration_locked"
        const val KEY_ADMIN_ROLE = "admin_role"
        const val KEY_STANDBY_FAILOVER_ACTIVE = "standby_failover_active"
        const val KEY_HA_LAST_SYNC_AT = "ha_last_sync_at"
    }
}
