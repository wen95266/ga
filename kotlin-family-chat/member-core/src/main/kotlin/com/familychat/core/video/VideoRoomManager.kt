package com.familychat.core.video

import com.familychat.shared.VideoRoomParticipantDto
import com.familychat.shared.VideoRoomStateDto
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.ConcurrentHashMap

/**
 * Thread-safe family multi-party video/voice room coordinator hosted on the family hub.
 * Tracks active participants, media states (mic/camera mute), and emits immutable room snapshots
 * broadcast over WebSocket (`video_room_state`) to Android and Safari Web Portal clients.
 */
class VideoRoomManager {
    private val participants = ConcurrentHashMap<String, VideoRoomParticipantDto>()
    private var startedAt: Long = 0L
    private var hostMemberId: String = ""
    private var hostDisplayName: String = ""
    private val invitedMemberIds = linkedSetOf<String>()

    private val _state = MutableStateFlow(VideoRoomStateDto())
    val state: StateFlow<VideoRoomStateDto> = _state.asStateFlow()

    @Synchronized
    fun join(
        memberId: String,
        displayName: String,
        roleLabel: String,
        mediaType: String = "video",
        micMuted: Boolean = false,
        camOff: Boolean = false,
        invitedMemberIds: List<String> = emptyList()
    ): Result<VideoRoomStateDto> {
        val now = System.currentTimeMillis()
        val cleanInvitees = invitedMemberIds.map { it.trim() }.filter { it.isNotBlank() }
        if (participants.isEmpty()) {
            startedAt = now
            hostMemberId = memberId
            hostDisplayName = displayName
            this.invitedMemberIds.clear()
            if (cleanInvitees.isNotEmpty()) {
                this.invitedMemberIds.add(memberId)
                this.invitedMemberIds.addAll(cleanInvitees)
            }
        } else {
            val restricted = this.invitedMemberIds.isNotEmpty()
            val allowed = !restricted || memberId == hostMemberId || memberId in this.invitedMemberIds || participants.containsKey(memberId)
            if (!allowed) {
                return Result.failure(IllegalStateException("当前多人视频仅限受邀联系人加入"))
            }
            if (restricted && cleanInvitees.isNotEmpty()) {
                this.invitedMemberIds.addAll(cleanInvitees)
            }
        }
        val cleanType = if (mediaType == "audio") "audio" else "video"
        val existing = participants[memberId]
        participants[memberId] = VideoRoomParticipantDto(
            memberId = memberId,
            displayName = displayName,
            roleLabel = roleLabel,
            mediaType = cleanType,
            micMuted = micMuted,
            camOff = if (cleanType == "audio") true else camOff,
            joinedAt = existing?.joinedAt ?: now
        )
        return Result.success(publishSnapshot())
    }

    @Synchronized
    fun inviteMembers(requesterId: String, memberIds: List<String>): Result<VideoRoomStateDto> {
        if (participants.isEmpty()) {
            return Result.failure(IllegalStateException("当前没有进行中的多人视频通话"))
        }
        if (!participants.containsKey(requesterId) && requesterId != hostMemberId) {
            return Result.failure(IllegalStateException("仅房间内成员可邀请其他联系人"))
        }
        val clean = memberIds.map { it.trim() }.filter { it.isNotBlank() }
        if (clean.isEmpty()) {
            return Result.failure(IllegalStateException("请先选择要邀请的联系人"))
        }
        if (invitedMemberIds.isEmpty()) {
            if (hostMemberId.isNotBlank()) invitedMemberIds.add(hostMemberId)
            invitedMemberIds.addAll(participants.keys)
        }
        invitedMemberIds.addAll(clean)
        return Result.success(publishSnapshot())
    }

    @Synchronized
    fun toggleMedia(
        memberId: String,
        micMuted: Boolean,
        camOff: Boolean
    ): VideoRoomStateDto {
        val existing = participants[memberId] ?: return _state.value
        participants[memberId] = existing.copy(
            micMuted = micMuted,
            camOff = camOff,
            mediaType = if (camOff) "audio" else "video"
        )
        return publishSnapshot()
    }

    @Synchronized
    fun leave(memberId: String): VideoRoomStateDto {
        participants.remove(memberId)
        if (participants.isEmpty()) {
            startedAt = 0L
            hostMemberId = ""
            hostDisplayName = ""
            invitedMemberIds.clear()
        }
        return publishSnapshot()
    }

    @Synchronized
    fun clear(): VideoRoomStateDto {
        participants.clear()
        startedAt = 0L
        hostMemberId = ""
        hostDisplayName = ""
        invitedMemberIds.clear()
        return publishSnapshot()
    }

    @Synchronized
    fun currentSnapshot(): VideoRoomStateDto = _state.value

    private fun publishSnapshot(): VideoRoomStateDto {
        val sorted = participants.values.sortedBy { it.joinedAt }
        val snap = VideoRoomStateDto(
            active = sorted.isNotEmpty(),
            roomTitle = "家庭多人视频聊天室",
            participants = sorted,
            startedAt = if (sorted.isNotEmpty()) startedAt else 0L,
            hostMemberId = if (sorted.isNotEmpty()) hostMemberId else "",
            hostDisplayName = if (sorted.isNotEmpty()) hostDisplayName else "",
            invitedMemberIds = if (sorted.isNotEmpty()) invitedMemberIds.toList() else emptyList()
        )
        _state.value = snap
        return snap
    }
}
