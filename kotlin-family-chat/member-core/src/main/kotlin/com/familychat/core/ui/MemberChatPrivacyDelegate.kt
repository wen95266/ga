package com.familychat.core.ui

import android.content.Context
import com.familychat.core.data.ClientLocalMessageEntity
import com.familychat.core.data.HearthNodeDatabase
import com.familychat.core.data.SessionStore
import com.familychat.core.data.WipeTombstoneEntity
import com.familychat.core.network.ChatApiClient
import com.familychat.core.service.HearthMemberService
import com.familychat.shared.CryptoBox
import com.familychat.shared.HaMigrateMessagesRequest
import com.familychat.shared.HearthProtocol
import com.familychat.shared.MemberDto
import com.familychat.shared.MessageDto
import com.familychat.shared.P2pRelayPacket
import com.familychat.shared.RoomDto
import com.familychat.shared.WipeMessagesRequest
import com.familychat.shared.WipeTombstoneDto
import com.familychat.shared.WsClientFrame
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import javax.crypto.SecretKey

internal class MemberChatPrivacyDelegate(
    private val appContext: Context,
    private val scope: CoroutineScope,
    private val apiClient: ChatApiClient,
    private val db: HearthNodeDatabase,
    private val sessionStore: SessionStore,
    private val uiState: MutableStateFlow<MemberNodeUiState>,
    private val derivedKeyProvider: () -> SecretKey?,
    private val legacyDerivedKeyProvider: () -> SecretKey?,
    private val clearMediaCachesCallback: () -> Unit
) {
    private val p2pOutboxMutex = Mutex()
    private val pendingP2pOutbox = mutableListOf<MessageDto>()
    private val ramMessagesByRoom = ConcurrentHashMap<String, CopyOnWriteArrayList<MessageDto>>()
    private var autoCleanJob: Job? = null

    fun currentOwnerKey(state: MemberNodeUiState = uiState.value): String =
        state.activeAccountKey
            .ifBlank { "${state.expectedFamilyId}:${state.currentUser?.id.orEmpty()}" }
            .ifBlank { "default" }

    fun decryptDto(dto: MessageDto): DecryptedMessage {
        val key = derivedKeyProvider() ?: return DecryptedMessage(
            dto.id, dto.roomId, dto.senderId, dto.senderName, dto.senderRole,
            "[缺少家庭密钥，无法解密]", true, dto.createdAt
        )
        val legacyKey = legacyDerivedKeyProvider()
        val plain = CryptoBox.decrypt(dto.ciphertext, dto.iv, key).let { res ->
            if (res.isSuccess || legacyKey == null) res
            else CryptoBox.decrypt(dto.ciphertext, dto.iv, legacyKey)
        }
        return DecryptedMessage(
            id = dto.id,
            roomId = dto.roomId,
            senderId = dto.senderId,
            senderName = dto.senderName,
            senderRole = dto.senderRole,
            text = plain.getOrElse { "[密钥不匹配，解密失败]" },
            decryptFailed = plain.isFailure,
            createdAt = dto.createdAt
        )
    }

    suspend fun isWipedLocally(dto: MessageDto): Boolean {
        val tombstones = db.wipeTombstoneDao().getByRoom(dto.roomId)
        return tombstones.any { t ->
            dto.createdAt <= t.cutoffTimestamp && (t.wipeAllSenders || t.senderId == dto.senderId)
        }
    }

    fun cutoffForAutoClean(minutes: Int = uiState.value.localAutoCleanMinutes): Long? =
        if (minutes > 0) System.currentTimeMillis() - minutes.toLong() * 60_000L else null

    fun startAutoCleanScheduler() {
        autoCleanJob?.cancel()
        autoCleanJob = scope.launch {
            while (isActive) {
                delay(60_000L)
                pruneExpiredLocalMessages(updateUi = true)
            }
        }
    }

    fun stopAutoCleanScheduler() {
        autoCleanJob?.cancel()
        autoCleanJob = null
    }

    suspend fun pruneExpiredLocalMessages(updateUi: Boolean = true) {
        val minutes = uiState.value.localAutoCleanMinutes
        if (minutes <= 0) return
        val cutoff = System.currentTimeMillis() - minutes.toLong() * 60_000L
        val ownerKey = currentOwnerKey()
        db.clientLocalMessageDao().deleteOlderThanByOwner(ownerKey, cutoff)
        ramMessagesByRoom.values.forEach { list ->
            list.removeIf { it.createdAt < cutoff }
        }
        val remainingOutbox = p2pOutboxMutex.withLock {
            pendingP2pOutbox.removeAll { it.createdAt < cutoff }
            pendingP2pOutbox.size
        }
        if (updateUi) {
            uiState.update { cur ->
                val isPrivate = cur.activeRoom?.isPrivate == true
                val nextMessages = if (isPrivate) cur.messages else cur.messages.filter { it.createdAt >= cutoff }
                cur.copy(messages = nextMessages, p2pPendingCount = remainingOutbox)
            }
        }
    }

    suspend fun saveDistributedMessageLocally(dto: MessageDto) {
        if (cutoffForAutoClean()?.let { dto.createdAt < it } == true) return
        val ownerKey = currentOwnerKey()
        if (uiState.value.memoryOnlyChat) {
            val ramKey = "$ownerKey::${dto.roomId}"
            val list = ramMessagesByRoom.getOrPut(ramKey) { CopyOnWriteArrayList() }
            if (list.none { it.id == dto.id }) {
                list.add(dto)
                if (list.size > 400) {
                    val excess = list.size - 400
                    repeat(excess) { if (list.isNotEmpty()) list.removeAt(0) }
                }
            }
            return
        }
        db.clientLocalMessageDao().upsert(
            ClientLocalMessageEntity(
                localKey = "${ownerKey}:${dto.id}",
                ownerAccountKey = ownerKey,
                messageId = dto.id,
                roomId = dto.roomId,
                senderId = dto.senderId,
                senderName = dto.senderName,
                senderRole = dto.senderRole,
                ciphertext = dto.ciphertext,
                iv = dto.iv,
                createdAt = dto.createdAt
            )
        )
    }

    suspend fun applyWipeTombstoneLocally(tombstone: WipeTombstoneDto, updateUi: Boolean) {
        val ownerKey = currentOwnerKey()
        db.wipeTombstoneDao().upsert(
            WipeTombstoneEntity(
                id = tombstone.id,
                roomId = tombstone.roomId,
                senderId = tombstone.senderId,
                wipeAllSenders = tombstone.wipeAllSenders,
                cutoffTimestamp = tombstone.cutoffTimestamp,
                createdAt = tombstone.createdAt
            )
        )
        if (tombstone.wipeAllSenders) {
            db.clientLocalMessageDao().deleteRoomBefore(ownerKey, tombstone.roomId, tombstone.cutoffTimestamp)
        } else {
            db.clientLocalMessageDao().deleteSenderBefore(ownerKey, tombstone.roomId, tombstone.senderId, tombstone.cutoffTimestamp)
        }
        ramMessagesByRoom["$ownerKey::${tombstone.roomId}"]?.removeIf { m ->
            m.createdAt <= tombstone.cutoffTimestamp && (tombstone.wipeAllSenders || m.senderId == tombstone.senderId)
        }
        val remainingOutbox = p2pOutboxMutex.withLock {
            pendingP2pOutbox.removeAll { m ->
                m.roomId == tombstone.roomId &&
                    m.createdAt <= tombstone.cutoffTimestamp &&
                    (tombstone.wipeAllSenders || m.senderId == tombstone.senderId)
            }
            pendingP2pOutbox.size
        }
        if (updateUi) {
            uiState.update { cur ->
                val filtered = if (cur.activeRoom?.id == tombstone.roomId) {
                    cur.messages.filterNot { msg ->
                        msg.createdAt <= tombstone.cutoffTimestamp &&
                            (tombstone.wipeAllSenders || msg.senderId == tombstone.senderId)
                    }
                } else {
                    cur.messages
                }
                cur.copy(messages = filtered, p2pPendingCount = remainingOutbox)
            }
        }
    }

    suspend fun handleRoomCleared(roomId: String, rawCutoff: Long) {
        val ownerKey = currentOwnerKey()
        val cutoff = if (rawCutoff > 0L) rawCutoff else System.currentTimeMillis()
        db.clientLocalMessageDao().deleteRoomBefore(ownerKey, roomId, cutoff)
        ramMessagesByRoom["$ownerKey::$roomId"]?.removeIf { it.createdAt <= cutoff }
        val remainingOutbox = p2pOutboxMutex.withLock {
            pendingP2pOutbox.removeAll { it.roomId == roomId && it.createdAt <= cutoff }
            pendingP2pOutbox.size
        }
        uiState.update { cur ->
            val nextMsgs = if (cur.activeRoom?.id == roomId) {
                cur.messages.filterNot { it.createdAt <= cutoff }
            } else {
                cur.messages
            }
            cur.copy(messages = nextMsgs, p2pPendingCount = remainingOutbox)
        }
    }

    suspend fun loadMessagesForRoom(baseUrl: String, token: String, room: RoomDto) {
        if (room.isPrivate) {
            apiClient.fetchMessages(baseUrl, token, room.id).onSuccess { list ->
                uiState.update { cur ->
                    if (cur.activeRoom?.id == room.id) cur.copy(loading = false, messages = list.map { decryptDto(it) })
                    else cur
                }
            }.onFailure { err ->
                uiState.update { it.copy(loading = false, error = err.message) }
            }
            return
        }

        pruneExpiredLocalMessages(updateUi = false)
        apiClient.fetchWipeTombstones(baseUrl, token, room.id).onSuccess { tombstones ->
            tombstones.forEach { applyWipeTombstoneLocally(it, updateUi = false) }
        }
        val relayList = apiClient.fetchMessages(baseUrl, token, room.id).getOrDefault(emptyList())
        relayList.forEach { dto ->
            if (!isWipedLocally(dto)) {
                saveDistributedMessageLocally(dto)
            }
        }
        val ownerKey = currentOwnerKey()
        val tombstones = db.wipeTombstoneDao().getByRoom(room.id)
        val cutoff = cutoffForAutoClean()
        val rawDtos: List<MessageDto> = if (uiState.value.memoryOnlyChat) {
            ramMessagesByRoom["$ownerKey::${room.id}"]?.toList().orEmpty()
        } else {
            db.clientLocalMessageDao().getByOwnerAndRoom(ownerKey, room.id)
                .map { row ->
                    MessageDto(
                        id = row.messageId,
                        roomId = row.roomId,
                        senderId = row.senderId,
                        senderName = row.senderName,
                        senderRole = row.senderRole,
                        ciphertext = row.ciphertext,
                        iv = row.iv,
                        createdAt = row.createdAt
                    )
                }
        }
        val localDtos = rawDtos
            .filterNot { row ->
                (cutoff != null && row.createdAt < cutoff) ||
                    tombstones.any { t ->
                        row.createdAt <= t.cutoffTimestamp && (t.wipeAllSenders || t.senderId == row.senderId)
                    }
            }
            .sortedBy { it.createdAt }
        uiState.update { cur ->
            if (cur.activeRoom?.id == room.id) {
                cur.copy(loading = false, messages = localDtos.map { decryptDto(it) })
            } else {
                cur
            }
        }
    }

    fun selectRoom(room: RoomDto) {
        val state = uiState.value
        val baseUrl = state.serverUrl.ifBlank { "http://127.0.0.1:${HearthProtocol.DEFAULT_PORT}" }
        scope.launch {
            uiState.update { it.copy(activeRoom = room, messages = emptyList(), loading = true) }
            loadMessagesForRoom(baseUrl, state.token, room)
        }
    }

    fun openDirectMessage(peer: MemberDto, onOpened: () -> Unit = {}) {
        val state = uiState.value
        val me = state.currentUser ?: return
        if (peer.id == me.id) return
        val baseUrl = state.serverUrl.ifBlank { "http://127.0.0.1:${HearthProtocol.DEFAULT_PORT}" }
        scope.launch {
            val dmRoomId = HearthProtocol.buildDmRoomId(me.id, peer.id)
            val resolved = apiClient.openDmRoom(baseUrl, state.token, peer.id).getOrNull()
                ?: state.rooms.firstOrNull { it.id == dmRoomId }
                ?: RoomDto(
                    id = dmRoomId,
                    name = "私聊 · ${peer.displayName}",
                    description = "一对一端到端分布式私聊（禁止下载 · 任意一方删除即双向销毁）",
                    createdAt = System.currentTimeMillis(),
                    isPublic = false,
                    visibleToAll = false,
                    visibleMemberIds = listOf(me.id, peer.id),
                    channelKey = HearthProtocol.CHANNEL_KEY_DM,
                    aiEnabled = false,
                    isPrivate = false
                )
            uiState.update { cur ->
                val nextRooms = if (cur.rooms.any { it.id == resolved.id }) {
                    cur.rooms.map { if (it.id == resolved.id) resolved else it }
                } else {
                    cur.rooms + resolved
                }
                cur.copy(rooms = nextRooms)
            }
            selectRoom(resolved)
            onOpened()
        }
    }

    fun wipeCurrentRoomMessages() {
        val state = uiState.value
        val room = state.activeRoom ?: return
        val me = state.currentUser ?: return
        if (room.isPrivate && !me.isAdmin) {
            uiState.update { it.copy(error = "私密频道记录归管理端保存，成员无法删除服务器记录") }
            return
        }
        val isDm = HearthProtocol.isDmRoomId(room.id)
        val wipeAll = isDm || room.isPrivate
        val cutoff = System.currentTimeMillis()
        val baseUrl = state.serverUrl.ifBlank { "http://127.0.0.1:${HearthProtocol.DEFAULT_PORT}" }
        scope.launch {
            val req = WipeMessagesRequest(
                roomId = room.id,
                wipeAllSenders = wipeAll,
                cutoffTimestamp = cutoff
            )
            val tombstone = apiClient.wipeMessages(baseUrl, state.token, req).getOrElse {
                if (state.wsConnected) {
                    apiClient.sendWsFrame(
                        WsClientFrame.WipeMessages(
                            roomId = room.id,
                            wipeAllSenders = wipeAll,
                            cutoffTimestamp = cutoff
                        )
                    )
                }
                WipeTombstoneDto(
                    id = UUID.randomUUID().toString(),
                    roomId = room.id,
                    senderId = if (wipeAll) "" else me.id,
                    wipeAllSenders = wipeAll,
                    cutoffTimestamp = cutoff,
                    createdAt = cutoff
                )
            }
            applyWipeTombstoneLocally(tombstone, updateUi = true)
            uiState.update {
                it.copy(
                    notice = when {
                        isDm -> "已双向销毁本次私聊记录，双方均不可再查看"
                        room.isPrivate -> "已清空私密频道服务器记录"
                        else -> "已清理我发出的聊天记录，其他成员也将不再看到"
                    }
                )
            }
        }
    }

    suspend fun flushPendingP2pOutbox(baseUrl: String, familyId: String, cipherKey: String) {
        if (familyId.isBlank() || cipherKey.isBlank()) return
        val rawSnapshot = p2pOutboxMutex.withLock { pendingP2pOutbox.toList() }
        if (rawSnapshot.isEmpty()) return
        val snapshot = rawSnapshot.filter { !isWipedLocally(it) }
        if (snapshot.isEmpty()) {
            p2pOutboxMutex.withLock { pendingP2pOutbox.clear() }
            uiState.update { it.copy(p2pPendingCount = 0) }
            return
        }
        val proof = CryptoBox.hmacSha256Hex(cipherKey, "ha-migrate:$familyId:${snapshot.size}")
        apiClient.migrateMessagesToHost(
            baseUrl = baseUrl,
            request = HaMigrateMessagesRequest(
                familyId = familyId,
                authProof = proof,
                messages = snapshot
            )
        ).onSuccess { resp ->
            val sentIds = snapshot.map { it.id }.toSet()
            val remaining = p2pOutboxMutex.withLock {
                pendingP2pOutbox.removeAll { it.id in sentIds }
                pendingP2pOutbox.size
            }
            uiState.update {
                it.copy(
                    p2pPendingCount = remaining,
                    p2pRelayActive = remaining > 0 && !it.wsConnected,
                    notice = if (resp.acceptedCount > 0) "已将 ${resp.acceptedCount} 条 P2P 离线消息同步至家庭服务器" else it.notice
                )
            }
        }
    }

    suspend fun trySendViaP2pMesh(room: RoomDto, ciphertext: String, iv: String): Boolean {
        val state = uiState.value
        val user = state.currentUser ?: return false
        val svc = HearthMemberService.serviceInstance ?: return false
        val familyId = state.expectedFamilyId
        val cipherKey = state.familyPassphrase
        if (familyId.isBlank() || cipherKey.isBlank()) return false

        val dto = MessageDto(
            id = UUID.randomUUID().toString(),
            roomId = room.id,
            senderId = user.id,
            senderName = user.displayName,
            senderRole = user.roleLabel,
            ciphertext = ciphertext,
            iv = iv,
            createdAt = System.currentTimeMillis()
        )
        val proof = CryptoBox.hmacSha256Hex(cipherKey, "$familyId:${dto.id}:${dto.roomId}:${dto.createdAt}")
        val reached = svc.broadcastP2pPacketToPeers(
            P2pRelayPacket(
                familyId = familyId,
                senderTsnetIp = svc.accessTsnetManager().state.value.tailscaleIp,
                authProof = proof,
                message = dto
            )
        )
        if (reached <= 0) return false

        if (!room.isPrivate) {
            saveDistributedMessageLocally(dto)
        }
        val outboxSize = p2pOutboxMutex.withLock {
            pendingP2pOutbox += dto
            pendingP2pOutbox.size
        }
        val decrypted = decryptDto(dto)
        uiState.update { cur ->
            val updatedMsgs = if (cur.activeRoom?.id == room.id && cur.messages.none { it.id == decrypted.id }) {
                (cur.messages + decrypted).sortedBy { it.createdAt }
            } else {
                cur.messages
            }
            cur.copy(
                messages = updatedMsgs,
                p2pRelayActive = true,
                p2pPendingCount = outboxSize,
                activeTransportLabel = "tsnet 无中心 P2P (${reached}节点)",
                error = null
            )
        }
        return true
    }

    fun setMemoryOnlyChat(enabled: Boolean) {
        scope.launch {
            val ownerKey = currentOwnerKey()
            sessionStore.setMemoryOnlyChat(enabled)
            if (enabled) {
                val activeRoom = uiState.value.activeRoom
                if (activeRoom != null && !activeRoom.isPrivate) {
                    val existing = db.clientLocalMessageDao().getByOwnerAndRoom(ownerKey, activeRoom.id)
                    if (existing.isNotEmpty()) {
                        val ramKey = "$ownerKey::${activeRoom.id}"
                        val ramList = ramMessagesByRoom.getOrPut(ramKey) { CopyOnWriteArrayList() }
                        existing.forEach { row ->
                            if (ramList.none { it.id == row.messageId }) {
                                ramList.add(
                                    MessageDto(
                                        id = row.messageId,
                                        roomId = row.roomId,
                                        senderId = row.senderId,
                                        senderName = row.senderName,
                                        senderRole = row.senderRole,
                                        ciphertext = row.ciphertext,
                                        iv = row.iv,
                                        createdAt = row.createdAt
                                    )
                                )
                            }
                        }
                    }
                }
                db.clientLocalMessageDao().deleteByOwner(ownerKey)
                uiState.update {
                    it.copy(
                        memoryOnlyChat = true,
                        notice = "已开启仅内存聊天：本机硬盘缓存已清空，下线或退出后将不保留任何聊天记录"
                    )
                }
            } else {
                uiState.update {
                    it.copy(
                        memoryOnlyChat = false,
                        notice = "已关闭仅内存聊天：后续分布式聊天将恢复本机加密落盘保存"
                    )
                }
            }
        }
    }

    fun setLocalAutoCleanMinutes(minutes: Int) {
        val clean = minutes.coerceAtLeast(0)
        scope.launch {
            sessionStore.setLocalAutoCleanMinutes(clean)
            uiState.update { it.copy(localAutoCleanMinutes = clean) }
            if (clean > 0) {
                pruneExpiredLocalMessages(updateUi = true)
            }
            val label = formatLocalRetentionLabel(clean)
            uiState.update {
                it.copy(
                    notice = if (clean == 0) {
                        "已关闭本机分布式记录定时自动清理"
                    } else {
                        "已设置定时清理：自动清除超过 $label 的本机聊天记录"
                    }
                )
            }
        }
    }

    fun clearAllLocalChatHistory() {
        scope.launch {
            val ownerKey = currentOwnerKey()
            db.clientLocalMessageDao().deleteByOwner(ownerKey)
            ramMessagesByRoom.clear()
            p2pOutboxMutex.withLock { pendingP2pOutbox.clear() }
            clearMediaCachesCallback()
            cleanupTempMediaFiles()
            uiState.update { cur ->
                val activeIsPrivate = cur.activeRoom?.isPrivate == true
                cur.copy(
                    messages = if (activeIsPrivate) cur.messages else emptyList(),
                    p2pPendingCount = 0,
                    notice = "已彻底清空本机分布式聊天记录与媒体缓存"
                )
            }
        }
    }

    suspend fun clearVolatileState(purgeDiskForOwnerKey: String? = null) {
        ramMessagesByRoom.clear()
        p2pOutboxMutex.withLock { pendingP2pOutbox.clear() }
        if (!purgeDiskForOwnerKey.isNullOrBlank()) {
            db.clientLocalMessageDao().deleteByOwner(purgeDiskForOwnerKey)
        }
    }

    fun clearRamCachesSync() {
        ramMessagesByRoom.clear()
    }

    fun cleanupTempMediaFiles() {
        runCatching {
            appContext.cacheDir.listFiles()?.forEach { file ->
                if (file.name.startsWith("voice_") || file.name.startsWith("play_")) {
                    runCatching { file.delete() }
                } else if (file.isDirectory && (file.name == "hearth_play" || file.name == "hearth_tmp")) {
                    runCatching { file.deleteRecursively() }
                }
            }
        }
    }

    private fun formatLocalRetentionLabel(minutes: Int): String = when {
        minutes <= 0 -> "关闭"
        minutes < 60 -> "${minutes}分钟"
        minutes < 24 * 60 -> "${minutes / 60}小时"
        else -> "${minutes / (24 * 60)}天"
    }
}
