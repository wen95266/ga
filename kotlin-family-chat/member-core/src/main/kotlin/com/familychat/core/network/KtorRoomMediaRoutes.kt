package com.familychat.core.network

import com.familychat.shared.CreateRoomRequest
import com.familychat.shared.ErrorResponse
import com.familychat.shared.HearthProtocol
import com.familychat.shared.MediaUploadResponse
import com.familychat.shared.OpenDmRoomRequest
import com.familychat.shared.WipeMessagesRequest
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.request.header
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.response.respondBytes
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import java.util.UUID

internal fun Route.registerHearthRoomMediaRoutes(engine: KtorChatEngine) {
    val db = engine.db

    get("/api/v1/members") {
        engine.authenticate(call) ?: return@get
        val online = engine.onlineMemberIds.value
        val list = db.memberDao().getAll().map { it.toDto(online = it.id in online) }
        call.respond(list)
    }

    get("/api/v1/rooms") {
        val member = engine.authenticate(call) ?: return@get
        engine.ensureDefaults()
        val rooms = db.roomDao().getAll()
            .filter { engine.canMemberAccessRoom(member, it) }
            .map { room ->
                val last = if (room.isPrivate) db.messageDao().getLastByRoom(room.id) else null
                room.toDto(last)
            }
        call.respond(rooms)
    }

    post("/api/v1/rooms") {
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

    post("/api/v1/rooms/dm") {
        val member = engine.authenticate(call) ?: return@post
        val req = call.receive<OpenDmRoomRequest>()
        engine.openDmRoomForMember(member, req.peerMemberId)
            .onSuccess { dto -> call.respond(dto) }
            .onFailure { err ->
                call.respond(HttpStatusCode.BadRequest, ErrorResponse(err.message ?: "无法创建一对一私聊"))
            }
    }

    get("/api/v1/wipes") {
        val member = engine.authenticate(call) ?: return@get
        val roomId = call.request.queryParameters["roomId"]?.trim().orEmpty()
        val accessibleIds = db.roomDao().getAll()
            .filter { engine.canMemberAccessRoom(member, it) }
            .map { it.id }
            .toSet()
        val raw = if (roomId.isNotBlank()) {
            if (roomId !in accessibleIds) emptyList() else db.wipeTombstoneDao().getByRoom(roomId)
        } else {
            db.wipeTombstoneDao().getAll().filter { it.roomId in accessibleIds }
        }
        call.respond(raw.map { it.toDto() })
    }

    post("/api/v1/wipes") {
        val member = engine.authenticate(call) ?: return@post
        val req = call.receive<WipeMessagesRequest>()
        val room = db.roomDao().findById(req.roomId)
        if (room == null) {
            call.respond(HttpStatusCode.NotFound, ErrorResponse("频道不存在"))
            return@post
        }
        if (!engine.canMemberAccessRoom(member, room)) {
            call.respond(HttpStatusCode.Forbidden, ErrorResponse("您无权清理该会话记录"))
            return@post
        }
        val tombstone = engine.recordAndBroadcastWipe(
            actor = member,
            room = room,
            wipeAllRequested = req.wipeAllSenders,
            cutoffTimestamp = req.cutoffTimestamp
        )
        call.respond(tombstone)
    }

    get("/api/v1/rooms/{roomId}/messages") {
        val member = engine.authenticate(call) ?: return@get
        val roomId = call.parameters["roomId"] ?: ""
        val room = db.roomDao().findById(roomId)
        if (room == null) {
            call.respond(HttpStatusCode.NotFound, ErrorResponse("频道不存在"))
            return@get
        }
        if (!engine.canMemberAccessRoom(member, room)) {
            call.respond(HttpStatusCode.Forbidden, ErrorResponse("您未被授权查看该频道"))
            return@get
        }
        if (room.isPrivate) {
            val limit = call.request.queryParameters["limit"]?.toIntOrNull()?.coerceIn(1, 300) ?: 150
            val before = call.request.queryParameters["before"]?.toLongOrNull()
            val raw = if (before != null) {
                db.messageDao().getMessagesBeforeByRoom(roomId, before, limit)
            } else {
                db.messageDao().getRecentByRoom(roomId, limit)
            }
            call.respond(raw.asReversed().map { it.toDto() })
        } else {
            val tombstones = db.wipeTombstoneDao().getByRoom(roomId)
            val popped = engine.popPendingDistributedMessages(member.id, roomId, tombstones)
            call.respond(popped.sortedBy { it.createdAt })
        }
    }

    post("/api/v1/rooms/{roomId}/media") {
        val member = engine.authenticate(call) ?: return@post
        val roomId = call.parameters["roomId"] ?: ""
        val room = db.roomDao().findById(roomId)
        if (room == null) {
            call.respond(HttpStatusCode.NotFound, ErrorResponse("频道不存在"))
            return@post
        }
        if (!engine.canMemberAccessRoom(member, room)) {
            call.respond(HttpStatusCode.Forbidden, ErrorResponse("您未被授权向该频道上传媒体"))
            return@post
        }
        val contentLen = call.request.header(HttpHeaders.ContentLength)?.toLongOrNull()
        if (contentLen != null && contentLen > HearthProtocol.MEDIA_MAX_ENCRYPTED_BYTES) {
            call.respond(HttpStatusCode.PayloadTooLarge, ErrorResponse("加密媒体文件过大"))
            return@post
        }
        val encryptedBytes = call.receive<ByteArray>()
        if (encryptedBytes.isEmpty()) {
            call.respond(HttpStatusCode.BadRequest, ErrorResponse("媒体内容不能为空"))
            return@post
        }
        if (encryptedBytes.size > HearthProtocol.MEDIA_MAX_ENCRYPTED_BYTES) {
            call.respond(HttpStatusCode.PayloadTooLarge, ErrorResponse("加密媒体文件过大"))
            return@post
        }
        val mediaId = UUID.randomUUID().toString()
        val target = engine.resolveMediaFile(mediaId) ?: run {
            call.respond(HttpStatusCode.InternalServerError, ErrorResponse("媒体路径创建失败"))
            return@post
        }
        engine.mediaDir.mkdirs()
        target.writeBytes(encryptedBytes)
        if (!room.isPrivate) {
            engine.ephemeralMediaRefs[mediaId] = EphemeralMediaRef(
                mediaId = mediaId,
                roomId = room.id,
                senderId = member.id,
                createdAt = System.currentTimeMillis()
            )
        }
        call.respond(MediaUploadResponse(mediaId = mediaId, sizeBytes = encryptedBytes.size.toLong()))
    }

    get("/api/v1/rooms/{roomId}/media/{mediaId}") {
        val member = engine.authenticate(call) ?: return@get
        val roomId = call.parameters["roomId"] ?: ""
        val mediaId = call.parameters["mediaId"] ?: ""
        val room = db.roomDao().findById(roomId)
        if (room == null) {
            call.respond(HttpStatusCode.NotFound, ErrorResponse("频道不存在"))
            return@get
        }
        if (!engine.canMemberAccessRoom(member, room)) {
            call.respond(HttpStatusCode.Forbidden, ErrorResponse("您未被授权查看该频道媒体"))
            return@get
        }
        val file = engine.resolveMediaFile(mediaId)
        if (file == null || !file.exists() || !file.isFile) {
            call.respond(HttpStatusCode.NotFound, ErrorResponse("媒体文件不存在或已被清理"))
            return@get
        }
        call.respondBytes(file.readBytes(), ContentType.Application.OctetStream)
    }
}
