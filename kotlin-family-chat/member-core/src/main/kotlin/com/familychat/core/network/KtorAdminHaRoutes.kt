package com.familychat.core.network

import com.familychat.core.data.AuthorizedPhoneEntity
import com.familychat.core.data.MessageEntity
import com.familychat.core.data.ServerConfigEntity
import com.familychat.core.data.WipeTombstoneEntity
import com.familychat.core.security.AuthSecurity
import com.familychat.core.security.ServerKeystoreBox
import com.familychat.shared.AdminAuthorizePhoneRequest
import com.familychat.shared.AdminAuthorizePhoneResponse
import com.familychat.shared.AdminMetadataSnapshot
import com.familychat.shared.AdminResetPinRequest
import com.familychat.shared.AdminToggleLockRequest
import com.familychat.shared.CreateRoomRequest
import com.familychat.shared.CryptoBox
import com.familychat.shared.ErrorResponse
import com.familychat.shared.HaMigrateMessagesRequest
import com.familychat.shared.HaMigrateMessagesResponse
import com.familychat.shared.HearthProtocol
import com.familychat.shared.P2pRelayPacket
import com.familychat.shared.P2pRelayResponse
import com.familychat.shared.UpdateFallbackDomainsRequest
import com.familychat.shared.UpdateRoomConfigRequest
import com.familychat.shared.UpdateRoomVisibilityRequest
import com.familychat.shared.WsServerFrame
import io.ktor.http.HttpStatusCode
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import kotlinx.coroutines.launch

internal fun Route.registerHearthAdminAndHaRoutes(engine: KtorChatEngine) {
    val db = engine.db

    // --- Multi-party Family Video Room & Fallback Domain endpoints ---
    get("/api/v1/video-room/status") {
        engine.authenticate(call) ?: return@get
        call.respond(engine.videoRoomManager.currentSnapshot())
    }

    post("/api/v1/admin/fallback-domains") {
        engine.authenticateAdmin(call) ?: return@post
        val req = call.receive<UpdateFallbackDomainsRequest>()
        val rawPrimary = req.primaryDomain.trim()
        if (rawPrimary.startsWith("http://", ignoreCase = true) ||
            req.fallbackDomains.any { it.trim().startsWith("http://", ignoreCase = true) }
        ) {
            call.respond(HttpStatusCode.BadRequest, ErrorResponse("仅支持 HTTPS 域名，禁止明文 HTTP"))
            return@post
        }
        val configDao = db.configDao()
        val resolvedPrimary = if (rawPrimary.isNotBlank()) {
            HearthProtocol.resolveHttpsUrl(rawPrimary)
        } else {
            configDao.getValue(KtorChatEngine.KEY_TUNNEL_DOMAIN).orEmpty()
        }
        if (resolvedPrimary.isNotBlank() && !HearthProtocol.isValidDomainUrl(resolvedPrimary)) {
            call.respond(HttpStatusCode.BadRequest, ErrorResponse("主域名格式无效"))
            return@post
        }
        val merged = HearthProtocol.mergeDomains(resolvedPrimary, req.fallbackDomains)
        if (resolvedPrimary.isNotBlank()) {
            configDao.setValue(ServerConfigEntity(KtorChatEngine.KEY_TUNNEL_DOMAIN, resolvedPrimary))
        }
        configDao.setValue(ServerConfigEntity(KtorChatEngine.KEY_FALLBACK_DOMAINS, merged.joinToString(",")))
        engine.onFallbackDomainsChanged(resolvedPrimary, merged)
        engine.broadcastFallbackDomains(resolvedPrimary, merged)
        call.respond(engine.buildServerInfoDto())
    }

    // --- Admin Room Management APIs ---
    post("/api/v1/admin/rooms") {
        val admin = engine.authenticateAdmin(call) ?: return@post
        val req = call.receive<CreateRoomRequest>()
        engine.createPrivateRoomLocal(
            name = req.name,
            description = req.description,
            visibleMemberIds = req.visibleMemberIds,
            aiEnabled = req.aiEnabled,
            creatorId = admin.id
        ).onSuccess { created ->
            call.respond(HttpStatusCode.Created, created)
        }.onFailure { err ->
            call.respond(HttpStatusCode.BadRequest, ErrorResponse(err.message ?: "创建私密频道失败"))
        }
    }

    post("/api/v1/admin/rooms/{roomId}/config") {
        engine.authenticateAdmin(call) ?: return@post
        val roomId = call.parameters["roomId"] ?: ""
        val req = call.receive<UpdateRoomConfigRequest>()
        engine.updateRoomConfigLocal(
            roomId = roomId,
            visibleToAll = req.visibleToAll,
            visibleMemberIds = req.visibleMemberIds,
            aiEnabled = req.aiEnabled
        ).onSuccess { dto ->
            call.respond(dto)
        }.onFailure { err ->
            call.respond(HttpStatusCode.NotFound, ErrorResponse(err.message ?: "频道不存在"))
        }
    }

    post("/api/v1/admin/rooms/{roomId}/visibility") {
        engine.authenticateAdmin(call) ?: return@post
        val roomId = call.parameters["roomId"] ?: ""
        val existing = db.roomDao().findById(roomId)
        if (existing == null) {
            call.respond(HttpStatusCode.NotFound, ErrorResponse("频道不存在"))
            return@post
        }
        val req = call.receive<UpdateRoomVisibilityRequest>()
        val effectiveVisibleToAll = if (existing.isPrivate) false else req.visibleToAll
        val allowedIds = req.visibleMemberIds.map { it.trim() }.filter { it.isNotBlank() }.distinct()
        val csv = if (effectiveVisibleToAll) "" else allowedIds.joinToString(",")
        db.roomDao().updateVisibility(roomId, effectiveVisibleToAll, csv)
        val updated = db.roomDao().findById(roomId) ?: existing.copy(
            visibleToAll = effectiveVisibleToAll,
            visibleMemberIdsCsv = csv
        )
        val dto = updated.toDto(if (updated.isPrivate) db.messageDao().getLastByRoom(roomId) else null)
        engine.broadcastRoomUpdate(updated, WsServerFrame.RoomUpdated(dto), notifyInaccessibleRemoved = true)
        call.respond(dto)
    }

    delete("/api/v1/admin/rooms/{roomId}") {
        engine.authenticateAdmin(call) ?: return@delete
        val roomId = call.parameters["roomId"] ?: ""
        engine.deletePrivateRoomLocal(roomId)
            .onSuccess { call.respond(mapOf("ok" to "true")) }
            .onFailure { err ->
                val status = if (roomId in HearthProtocol.FIXED_ROOM_IDS) {
                    HttpStatusCode.Forbidden
                } else {
                    HttpStatusCode.BadRequest
                }
                call.respond(status, ErrorResponse(err.message ?: "删除频道失败"))
            }
    }

    // --- Serverless Member-to-Member P2P Relay over tsnet ---
    post("/api/v1/p2p/relay") {
        if (!isDirectTsnetBridge(call)) {
            call.respond(HttpStatusCode.Forbidden, ErrorResponse("P2P 中继仅限 tsnet 专线内部调用"))
            return@post
        }
        val req = call.receive<P2pRelayPacket>()
        val configDao = db.configDao()
        val boundFamilyId = configDao.getValue(KtorChatEngine.KEY_FAMILY_ID).orEmpty()
        val cipherKey = ServerKeystoreBox.unseal(configDao.getValue(KtorChatEngine.KEY_FAMILY_CIPHER_KEY))
        if (req.familyId.isBlank() || boundFamilyId.isBlank() ||
            !req.familyId.equals(boundFamilyId, ignoreCase = true) ||
            cipherKey.isBlank()
        ) {
            call.respond(HttpStatusCode.Forbidden, ErrorResponse("家庭编号未匹配，拒绝 P2P 转发"))
            return@post
        }
        val expectedProof = CryptoBox.hmacSha256Hex(
            cipherKey,
            "${req.familyId}:${req.message.id}:${req.message.roomId}:${req.message.createdAt}"
        )
        if (!verifyProof(expectedProof, req.authProof)) {
            call.respond(HttpStatusCode.Unauthorized, ErrorResponse("P2P 消息签名校验失败"))
            return@post
        }
        val isNew = engine.p2pSeenIds.add(req.message.id)
        if (!isNew) {
            call.respond(P2pRelayResponse(accepted = true, duplicate = true))
            return@post
        }

        engine._p2pIncomingMessages.emit(req.message)

        val adminRole = configDao.getValue(KtorChatEngine.KEY_ADMIN_ROLE).orEmpty()
        val failoverActive = configDao.getValue(KtorChatEngine.KEY_STANDBY_FAILOVER_ACTIVE) == "true"
        val isActiveAdminHost = adminRole != "standby" || failoverActive
        if (isActiveAdminHost) {
            val room = db.roomDao().findById(req.message.roomId)
            if (room != null) {
                if (room.isPrivate) {
                    db.messageDao().insert(
                        MessageEntity(
                            id = req.message.id,
                            roomId = req.message.roomId,
                            senderId = req.message.senderId,
                            senderName = req.message.senderName,
                            senderRole = req.message.senderRole,
                            ciphertext = req.message.ciphertext,
                            iv = req.message.iv,
                            createdAt = req.message.createdAt
                        )
                    )
                } else {
                    engine.enqueueDistributedMessage(room, req.message, excludeMemberId = req.message.senderId)
                    engine.recordDistributedAiContext(room, req.message)
                }
                engine.broadcastMessageToRoom(room, WsServerFrame.NewMessage(req.message))
            }
        }

        if (req.ttl > 1) {
            engine.aiScope?.launch {
                runCatching { engine.onP2pForwardNeeded(req.copy(ttl = req.ttl - 1)) }
            }
        }
        call.respond(P2pRelayResponse(accepted = true, duplicate = false))
    }

    // --- Dual-Admin HA Metadata Sync (NO chat messages synced) ---
    get("/api/v1/ha/metadata") {
        val configDao = db.configDao()
        val boundFamilyId = configDao.getValue(KtorChatEngine.KEY_FAMILY_ID).orEmpty()
        val cipherKey = engine.ensureFamilyCipherKey()
        val proof = call.request.queryParameters["proof"].orEmpty()
        if (proof.isNotBlank()) {
            val expectedProof = CryptoBox.hmacSha256Hex(cipherKey, "ha-sync:$boundFamilyId")
            if (!isDirectTsnetBridge(call) || boundFamilyId.isBlank() || !verifyProof(expectedProof, proof)) {
                call.respond(HttpStatusCode.Unauthorized, ErrorResponse("主备元数据拉取校验失败"))
                return@get
            }
        } else {
            engine.authenticateAdmin(call) ?: return@get
        }
        call.respond(engine.exportMetadataSnapshot())
    }

    post("/api/v1/ha/metadata-sync") {
        if (!isDirectTsnetBridge(call)) {
            call.respond(HttpStatusCode.Forbidden, ErrorResponse("主备元数据同步仅限 tsnet 专线直连"))
            return@post
        }
        val snapshot = call.receive<AdminMetadataSnapshot>()
        val configDao = db.configDao()
        val boundFamilyId = configDao.getValue(KtorChatEngine.KEY_FAMILY_ID).orEmpty()
        val localCipherKey = ServerKeystoreBox.unseal(configDao.getValue(KtorChatEngine.KEY_FAMILY_CIPHER_KEY))
        val proof = call.request.queryParameters["proof"].orEmpty()
        if (boundFamilyId.isBlank() ||
            localCipherKey.isBlank() ||
            !boundFamilyId.equals(snapshot.familyId, ignoreCase = true)
        ) {
            call.respond(HttpStatusCode.Unauthorized, ErrorResponse("主备未完成同家庭初始化或家庭编号不匹配"))
            return@post
        }
        val expectedProof = CryptoBox.hmacSha256Hex(localCipherKey, "ha-sync:${snapshot.familyId}")
        if (!verifyProof(expectedProof, proof)) {
            call.respond(HttpStatusCode.Unauthorized, ErrorResponse("主备元数据同步校验失败"))
            return@post
        }
        engine.applyMetadataSnapshot(snapshot)
        call.respond(mapOf("ok" to "true"))
    }

    // --- HA Failback & Offline P2P Message Migration ---
    post("/api/v1/ha/migrate-messages") {
        if (!isDirectTsnetBridge(call)) {
            call.respond(HttpStatusCode.Forbidden, ErrorResponse("离线消息迁移仅限 tsnet 专线直连"))
            return@post
        }
        val req = call.receive<HaMigrateMessagesRequest>()
        val configDao = db.configDao()
        val boundFamilyId = configDao.getValue(KtorChatEngine.KEY_FAMILY_ID).orEmpty()
        val cipherKey = engine.ensureFamilyCipherKey()
        if (req.familyId.isBlank() || !req.familyId.equals(boundFamilyId, ignoreCase = true)) {
            call.respond(HttpStatusCode.Forbidden, ErrorResponse("家庭编号不匹配，拒绝回传消息"))
            return@post
        }
        val expectedProof = CryptoBox.hmacSha256Hex(
            cipherKey,
            "ha-migrate:${req.familyId}:${req.messages.size}"
        )
        if (!verifyProof(expectedProof, req.authProof)) {
            call.respond(HttpStatusCode.Unauthorized, ErrorResponse("迁移校验失败"))
            return@post
        }
        var migratedCount = 0
        val roomsById = db.roomDao().getAll().associateBy { it.id }
        val tombstonesByRoom = mutableMapOf<String, List<WipeTombstoneEntity>>()
        req.messages.sortedBy { it.createdAt }.forEach { msg ->
            val room = roomsById[msg.roomId] ?: return@forEach
            if (room.isPrivate) {
                val existing = db.messageDao().findById(msg.id)
                if (existing == null) {
                    db.messageDao().insert(
                        MessageEntity(
                            id = msg.id,
                            roomId = msg.roomId,
                            senderId = msg.senderId,
                            senderName = msg.senderName,
                            senderRole = msg.senderRole,
                            ciphertext = msg.ciphertext,
                            iv = msg.iv,
                            createdAt = msg.createdAt
                        )
                    )
                    migratedCount++
                    engine.broadcastMessageToRoom(room, WsServerFrame.NewMessage(msg))
                }
            } else {
                val tombstones = tombstonesByRoom.getOrPut(room.id) {
                    db.wipeTombstoneDao().getByRoom(room.id)
                }
                if (!engine.isMessageWipedByTombstones(msg.roomId, msg.senderId, msg.createdAt, tombstones) &&
                    engine.p2pSeenIds.add(msg.id)
                ) {
                    engine.enqueueDistributedMessage(room, msg, excludeMemberId = msg.senderId)
                    engine.recordDistributedAiContext(room, msg)
                    engine.broadcastMessageToRoom(room, WsServerFrame.NewMessage(msg))
                    migratedCount++
                }
            }
        }
        call.respond(
            HaMigrateMessagesResponse(
                acceptedCount = migratedCount,
                totalMessagesOnPrimary = db.messageDao().count()
            )
        )
    }

    // --- Admin Governance APIs ---
    get("/api/v1/admin/overview") {
        engine.authenticateAdmin(call) ?: return@get
        call.respond(engine.buildAdminOverview())
    }

    post("/api/v1/admin/registration-lock") {
        engine.authenticateAdmin(call) ?: return@post
        val req = call.receive<AdminToggleLockRequest>()
        db.configDao().setValue(ServerConfigEntity(KtorChatEngine.KEY_REGISTRATION_LOCKED, req.locked.toString()))
        engine.onRegistrationLockChanged(req.locked)
        call.respond(engine.buildAdminOverview())
    }

    post("/api/v1/admin/authorized-phones") {
        val admin = engine.authenticateAdmin(call) ?: return@post
        val req = call.receive<AdminAuthorizePhoneRequest>()
        val cleanPhone = HearthProtocol.normalizePhone(req.phone)
        if (cleanPhone.length < 3) {
            call.respond(HttpStatusCode.BadRequest, ErrorResponse("请输入有效的成员账号或手机号（至少 3 位）"))
            return@post
        }
        val authorizedAdmin = HearthProtocol.normalizePhone(
            db.configDao().getValue(KtorChatEngine.KEY_AUTHORIZED_ADMIN) ?: ""
        )
        if (cleanPhone.equals(authorizedAdmin, ignoreCase = true) ||
            cleanPhone.equals(HearthProtocol.normalizePhone(admin.phone), ignoreCase = true)
        ) {
            call.respond(HttpStatusCode.BadRequest, ErrorResponse("无需为管理员本人额外生成成员口令"))
            return@post
        }

        val existingAuthorized = db.authorizedPhoneDao().findByPhone(cleanPhone)
        val existingMember = db.memberDao().findByPhone(cleanPhone)
        if (existingAuthorized == null && existingMember == null) {
            val occupiedSlots = engine.computeOccupiedFamilySlots(authorizedAdmin)
            if (occupiedSlots >= HearthProtocol.MAX_FAMILY_SLOTS) {
                call.respond(
                    HttpStatusCode.BadRequest,
                    ErrorResponse("最多仅支持 ${HearthProtocol.MAX_FAMILY_SLOTS} 个家庭成员名额")
                )
                return@post
            }
        }
        val passcode16 = AuthSecurity.generatePasscode16()
        val salt = AuthSecurity.generateSalt()
        val hash = AuthSecurity.hashPin(passcode16, salt)

        val entity = AuthorizedPhoneEntity(
            phone = cleanPhone,
            note = req.note.trim(),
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
        call.respond(AdminAuthorizePhoneResponse(overview = engine.buildAdminOverview(), authorizedPhone = savedDto))
    }

    delete("/api/v1/admin/authorized-phones/{phone}") {
        val admin = engine.authenticateAdmin(call) ?: return@delete
        val cleanPhone = HearthProtocol.normalizePhone(call.parameters["phone"] ?: "")
        val authorizedAdmin = HearthProtocol.normalizePhone(
            db.configDao().getValue(KtorChatEngine.KEY_AUTHORIZED_ADMIN) ?: ""
        )
        if (cleanPhone.isNotBlank() && (
                cleanPhone.equals(authorizedAdmin, ignoreCase = true) ||
                    cleanPhone.equals(HearthProtocol.normalizePhone(admin.phone), ignoreCase = true)
                )
        ) {
            call.respond(HttpStatusCode.BadRequest, ErrorResponse("不能撤销管理员本人账号"))
            return@delete
        }
        if (cleanPhone.isNotBlank()) {
            db.authorizedPhoneDao().deleteByPhone(cleanPhone)
            val boundMember = db.memberDao().findByPhone(cleanPhone)
            if (boundMember != null && !boundMember.isAdmin && boundMember.id != admin.id) {
                db.memberDao().bumpTokenVersion(boundMember.id)
                db.memberDao().deleteById(boundMember.id)
                engine.kickMember(boundMember.id)
            }
        }
        call.respond(engine.buildAdminOverview())
    }

    post("/api/v1/admin/members/{memberId}/reset-pin") {
        engine.authenticateAdmin(call) ?: return@post
        val memberId = call.parameters["memberId"] ?: ""
        val target = db.memberDao().findById(memberId)
        if (target == null) {
            call.respond(HttpStatusCode.NotFound, ErrorResponse("成员不存在"))
            return@post
        }
        val req = call.receive<AdminResetPinRequest>()
        if (req.newPin.length < 4) {
            call.respond(HttpStatusCode.BadRequest, ErrorResponse("新密码至少 4 位"))
            return@post
        }
        val salt = AuthSecurity.generateSalt()
        val pinHash = AuthSecurity.hashPin(req.newPin, salt)
        db.memberDao().updatePinAndBumpVersion(target.id, pinHash, salt)
        engine.kickMember(target.id)
        call.respond(mapOf("ok" to "true"))
    }

    delete("/api/v1/admin/members/{memberId}") {
        val admin = engine.authenticateAdmin(call) ?: return@delete
        val memberId = call.parameters["memberId"] ?: ""
        if (memberId == admin.id) {
            call.respond(HttpStatusCode.BadRequest, ErrorResponse("不能移除管理员本人账号"))
            return@delete
        }
        val target = db.memberDao().findById(memberId)
        if (target == null) {
            call.respond(HttpStatusCode.NotFound, ErrorResponse("成员不存在"))
            return@delete
        }
        if (target.isAdmin) {
            call.respond(HttpStatusCode.BadRequest, ErrorResponse("不能移除管理员账号"))
            return@delete
        }
        db.memberDao().bumpTokenVersion(target.id)
        db.memberDao().deleteById(target.id)
        if (target.phone.isNotBlank()) {
            db.authorizedPhoneDao().deleteByPhone(target.phone)
        }
        engine.kickMember(target.id)
        call.respond(mapOf("ok" to "true"))
    }
}
