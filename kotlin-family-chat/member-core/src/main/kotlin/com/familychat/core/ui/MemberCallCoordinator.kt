package com.familychat.core.ui

import com.familychat.core.call.ActiveCallUiState
import com.familychat.core.call.CallSignalEvent
import com.familychat.core.network.ChatApiClient
import com.familychat.shared.MemberDto
import com.familychat.shared.WsClientFrame
import com.familychat.shared.WsServerFrame
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID

internal class MemberCallCoordinator(
    private val scope: CoroutineScope,
    private val apiClient: ChatApiClient,
    private val uiState: MutableStateFlow<MemberNodeUiState>,
    private val callSignals: MutableSharedFlow<CallSignalEvent>
) {
    private val callSignalLock = Any()
    private var readyOneToOneCallId: String? = null
    private var pendingIncomingAccept: WsServerFrame.CallAccept? = null
    private val pendingIncomingOffers = mutableListOf<WsServerFrame.CallOffer>()
    private var pendingIncomingAnswer: WsServerFrame.CallAnswer? = null
    private val pendingIncomingIce = mutableListOf<WsServerFrame.CallIce>()
    private var pendingIncomingMediaFrame: WsServerFrame.CallMediaFrame? = null
    private var videoRoomStageReady = false
    private val pendingVideoRoomSignals = mutableListOf<CallSignalEvent>()

    private suspend fun sendWsSignalWithRetry(frame: WsClientFrame) {
        repeat(6) { attempt ->
            if (apiClient.sendWsFrame(frame).isSuccess) return
            if (attempt < 5) delay(250L)
        }
    }

    suspend fun handleCallFrame(frame: WsServerFrame) {
        when (frame) {
            is WsServerFrame.VideoRoomState -> {
                val myId = uiState.value.currentUser?.id.orEmpty()
                val joinedNow = myId.isNotBlank() && frame.state.participants.any { it.memberId == myId }
                if (!joinedNow) {
                    synchronized(callSignalLock) {
                        videoRoomStageReady = false
                        pendingVideoRoomSignals.clear()
                    }
                }
                uiState.update {
                    it.copy(
                        videoRoomState = frame.state,
                        videoRoomJoined = joinedNow
                    )
                }
            }
            is WsServerFrame.CallInvite -> {
                synchronized(callSignalLock) {
                    readyOneToOneCallId = null
                    pendingIncomingAccept = null
                    pendingIncomingAnswer = null
                    pendingIncomingOffers.removeAll { it.callId != frame.callId }
                    pendingIncomingIce.removeAll { it.callId != frame.callId }
                    if (pendingIncomingMediaFrame?.callId != frame.callId) {
                        pendingIncomingMediaFrame = null
                    }
                }
                uiState.update {
                    it.copy(
                        activeCall = ActiveCallUiState(
                            callId = frame.callId,
                            peerMemberId = frame.fromMemberId,
                            peerName = frame.fromMemberName,
                            mediaType = frame.mediaType,
                            isIncoming = true,
                            accepted = false
                        )
                    )
                }
            }
            is WsServerFrame.CallAccept -> {
                val curCall = uiState.value.activeCall
                if (curCall != null && curCall.callId == frame.callId && !curCall.isIncoming) {
                    val stageReadyNow = synchronized(callSignalLock) {
                        if (readyOneToOneCallId == frame.callId) {
                            true
                        } else {
                            pendingIncomingAccept = frame
                            false
                        }
                    }
                    if (stageReadyNow) {
                        callSignals.emit(CallSignalEvent.RemoteAccept(frame.callId, frame.fromMemberId))
                    }
                }
            }
            is WsServerFrame.CallOffer -> {
                val curCall = uiState.value.activeCall
                val event = CallSignalEvent.RemoteOffer(frame.callId, frame.fromMemberId, frame.sdp, frame.mediaType)
                if (frame.callId == "family-video-room") {
                    val stageReadyNow = synchronized(callSignalLock) {
                        if (videoRoomStageReady) {
                            true
                        } else {
                            if (pendingVideoRoomSignals.size >= 256) pendingVideoRoomSignals.removeAt(0)
                            pendingVideoRoomSignals += event
                            false
                        }
                    }
                    if (stageReadyNow) {
                        callSignals.emit(event)
                    }
                } else {
                    val stageReadyNow = synchronized(callSignalLock) {
                        if (curCall != null && curCall.callId == frame.callId && readyOneToOneCallId == frame.callId) {
                            true
                        } else {
                            if (pendingIncomingOffers.size >= 16) pendingIncomingOffers.removeAt(0)
                            pendingIncomingOffers += frame
                            false
                        }
                    }
                    if (stageReadyNow) {
                        callSignals.emit(event)
                    }
                }
            }
            is WsServerFrame.CallAnswer -> {
                val event = CallSignalEvent.RemoteAnswer(frame.callId, frame.fromMemberId, frame.sdp)
                if (frame.callId == "family-video-room") {
                    val stageReadyNow = synchronized(callSignalLock) {
                        if (videoRoomStageReady) {
                            true
                        } else {
                            if (pendingVideoRoomSignals.size >= 256) pendingVideoRoomSignals.removeAt(0)
                            pendingVideoRoomSignals += event
                            false
                        }
                    }
                    if (stageReadyNow) {
                        callSignals.emit(event)
                    }
                } else {
                    val curCall = uiState.value.activeCall
                    val stageReadyNow = synchronized(callSignalLock) {
                        if (curCall != null && curCall.callId == frame.callId && readyOneToOneCallId == frame.callId) {
                            true
                        } else {
                            pendingIncomingAnswer = frame
                            false
                        }
                    }
                    if (stageReadyNow) {
                        callSignals.emit(event)
                    }
                }
            }
            is WsServerFrame.CallIce -> {
                val curCall = uiState.value.activeCall
                val event = CallSignalEvent.RemoteIce(frame.callId, frame.fromMemberId, frame.candidateJson)
                if (frame.callId == "family-video-room") {
                    val stageReadyNow = synchronized(callSignalLock) {
                        if (videoRoomStageReady) {
                            true
                        } else {
                            if (pendingVideoRoomSignals.size >= 256) pendingVideoRoomSignals.removeAt(0)
                            pendingVideoRoomSignals += event
                            false
                        }
                    }
                    if (stageReadyNow) {
                        callSignals.emit(event)
                    }
                } else {
                    val stageReadyNow = synchronized(callSignalLock) {
                        if (curCall != null && curCall.callId == frame.callId && readyOneToOneCallId == frame.callId) {
                            true
                        } else {
                            if (pendingIncomingIce.size >= 128) pendingIncomingIce.removeAt(0)
                            pendingIncomingIce += frame
                            false
                        }
                    }
                    if (stageReadyNow) {
                        callSignals.emit(event)
                    }
                }
            }
            is WsServerFrame.CallMediaFrame -> {
                val curCall = uiState.value.activeCall
                val event = CallSignalEvent.RemoteMediaFrame(frame.callId, frame.fromMemberId, frame.kind, frame.payload)
                if (frame.callId == "family-video-room") {
                    val stageReadyNow = synchronized(callSignalLock) {
                        videoRoomStageReady
                    }
                    if (stageReadyNow) {
                        callSignals.emit(event)
                    }
                } else {
                    val stageReadyNow = synchronized(callSignalLock) {
                        if (curCall != null && curCall.callId == frame.callId && readyOneToOneCallId == frame.callId) {
                            true
                        } else {
                            if (curCall != null && curCall.callId == frame.callId) {
                                pendingIncomingMediaFrame = frame
                            }
                            false
                        }
                    }
                    if (stageReadyNow) {
                        callSignals.emit(event)
                    }
                }
            }
            is WsServerFrame.CallHangup -> {
                callSignals.emit(CallSignalEvent.RemoteHangup(frame.callId, frame.fromMemberId))
                if (uiState.value.activeCall?.callId == frame.callId) {
                    synchronized(callSignalLock) {
                        readyOneToOneCallId = null
                        pendingIncomingAccept = null
                        pendingIncomingOffers.clear()
                        pendingIncomingAnswer = null
                        pendingIncomingIce.clear()
                        pendingIncomingMediaFrame = null
                    }
                    val reasonText = if (frame.reason == "offline") {
                        "对方当前不在线或尚未连入实时通道"
                    } else {
                        "对方已结束通话"
                    }
                    uiState.update { it.copy(activeCall = null, notice = reasonText) }
                }
            }
            else -> Unit
        }
    }

    fun startCall(peer: MemberDto, mediaType: String) {
        if (uiState.value.token.isBlank() || !uiState.value.wsConnected) {
            uiState.update { it.copy(error = "请先确保已连接家庭实时通道") }
            return
        }
        val callId = "call-${UUID.randomUUID().toString().take(8)}"
        synchronized(callSignalLock) {
            readyOneToOneCallId = null
            pendingIncomingAccept = null
            pendingIncomingOffers.clear()
            pendingIncomingAnswer = null
            pendingIncomingIce.clear()
            pendingIncomingMediaFrame = null
        }
        uiState.update {
            it.copy(
                activeCall = ActiveCallUiState(
                    callId = callId,
                    peerMemberId = peer.id,
                    peerName = peer.displayName,
                    mediaType = mediaType,
                    isIncoming = false,
                    accepted = true
                )
            )
        }
        scope.launch {
            sendWsSignalWithRetry(
                WsClientFrame.CallInvite(callId = callId, targetMemberId = peer.id, mediaType = mediaType)
            )
        }
    }

    fun acceptIncomingCall() {
        val cur = uiState.value.activeCall ?: return
        uiState.update { it.copy(activeCall = cur.copy(accepted = true)) }
    }

    fun flushPendingIncomingSignals(callId: String) {
        val cur = uiState.value.activeCall ?: return
        if (!cur.accepted || cur.callId != callId) return
        scope.launch {
            val acceptToEmit: WsServerFrame.CallAccept?
            val offersToEmit: List<WsServerFrame.CallOffer>
            val answerToEmit: WsServerFrame.CallAnswer?
            val iceToEmit: List<WsServerFrame.CallIce>
            val mediaToEmit: WsServerFrame.CallMediaFrame?
            synchronized(callSignalLock) {
                readyOneToOneCallId = callId
                acceptToEmit = pendingIncomingAccept?.takeIf { it.callId == callId }
                if (acceptToEmit != null) pendingIncomingAccept = null
                offersToEmit = pendingIncomingOffers.filter { it.callId == callId }
                pendingIncomingOffers.removeAll { it.callId == callId }
                answerToEmit = pendingIncomingAnswer?.takeIf { it.callId == callId }
                if (answerToEmit != null) pendingIncomingAnswer = null
                iceToEmit = pendingIncomingIce.filter { it.callId == callId }
                pendingIncomingIce.removeAll { it.callId == callId }
                mediaToEmit = pendingIncomingMediaFrame?.takeIf { it.callId == callId }
                if (mediaToEmit != null) pendingIncomingMediaFrame = null
            }
            acceptToEmit?.let { acc ->
                callSignals.emit(CallSignalEvent.RemoteAccept(acc.callId, acc.fromMemberId))
            }
            offersToEmit.forEach { offer ->
                callSignals.emit(
                    CallSignalEvent.RemoteOffer(offer.callId, offer.fromMemberId, offer.sdp, offer.mediaType)
                )
            }
            answerToEmit?.let { answer ->
                callSignals.emit(
                    CallSignalEvent.RemoteAnswer(answer.callId, answer.fromMemberId, answer.sdp)
                )
            }
            iceToEmit.forEach { ice ->
                callSignals.emit(
                    CallSignalEvent.RemoteIce(ice.callId, ice.fromMemberId, ice.candidateJson)
                )
            }
            mediaToEmit?.let { media ->
                callSignals.emit(
                    CallSignalEvent.RemoteMediaFrame(media.callId, media.fromMemberId, media.kind, media.payload)
                )
            }
        }
    }

    fun hangupCall() {
        val cur = uiState.value.activeCall
        uiState.update { it.copy(activeCall = null) }
        synchronized(callSignalLock) {
            readyOneToOneCallId = null
            pendingIncomingAccept = null
            pendingIncomingOffers.clear()
            pendingIncomingAnswer = null
            pendingIncomingIce.clear()
            pendingIncomingMediaFrame = null
        }
        if (cur != null) {
            scope.launch {
                sendWsSignalWithRetry(WsClientFrame.CallHangup(cur.callId, cur.peerMemberId))
            }
        }
    }

    fun sendCallAcceptReady(callId: String, targetMemberId: String) {
        scope.launch {
            sendWsSignalWithRetry(WsClientFrame.CallAccept(callId, targetMemberId))
        }
    }

    fun sendCallOffer(callId: String, targetMemberId: String, sdp: String) {
        val mediaType = uiState.value.activeCall?.mediaType ?: "video"
        scope.launch {
            sendWsSignalWithRetry(WsClientFrame.CallOffer(callId, targetMemberId, sdp, mediaType))
        }
    }

    fun sendCallAnswer(callId: String, targetMemberId: String, sdp: String) {
        scope.launch {
            sendWsSignalWithRetry(WsClientFrame.CallAnswer(callId, targetMemberId, sdp))
        }
    }

    fun sendCallIce(callId: String, targetMemberId: String, candidateJson: String) {
        scope.launch {
            sendWsSignalWithRetry(WsClientFrame.CallIce(callId, targetMemberId, candidateJson))
        }
    }

    fun sendCallMediaFrame(callId: String, targetMemberId: String, kind: String, payload: String) {
        if (!uiState.value.wsConnected) return
        scope.launch {
            runCatching {
                apiClient.sendWsFrame(WsClientFrame.CallMediaFrame(callId, targetMemberId, kind, payload))
            }
        }
    }

    fun onVideoRoomStageReady() {
        scope.launch {
            val buffered = synchronized(callSignalLock) {
                videoRoomStageReady = true
                val copy = pendingVideoRoomSignals.toList()
                pendingVideoRoomSignals.clear()
                copy
            }
            buffered.forEach { evt ->
                callSignals.emit(evt)
            }
        }
    }

    fun onVideoRoomStageDisposed() {
        synchronized(callSignalLock) {
            videoRoomStageReady = false
            pendingVideoRoomSignals.clear()
        }
    }

    fun joinVideoRoom(invitedMemberIds: List<String> = emptyList()) {
        if (uiState.value.token.isBlank() || !uiState.value.wsConnected) {
            uiState.update { it.copy(error = "请先登录并确保已连接家庭服务器") }
            return
        }
        synchronized(callSignalLock) {
            videoRoomStageReady = false
            pendingVideoRoomSignals.clear()
        }
        uiState.update {
            it.copy(
                videoRoomMicMuted = false,
                videoRoomCamOff = false
            )
        }
        val cleanInvitees = invitedMemberIds.distinct().filter { it.isNotBlank() }
        scope.launch {
            apiClient.sendWsFrame(
                WsClientFrame.VideoRoomJoin(
                    mediaType = "video",
                    micMuted = false,
                    camOff = false,
                    invitedMemberIds = cleanInvitees
                )
            )
        }
    }

    fun inviteToVideoRoom(memberIds: List<String>) {
        if (uiState.value.token.isBlank() || !uiState.value.wsConnected) {
            uiState.update { it.copy(error = "请先登录并确保已连接家庭服务器") }
            return
        }
        val clean = memberIds.distinct().filter { it.isNotBlank() }
        if (clean.isEmpty()) {
            uiState.update { it.copy(error = "请先选择要邀请的联系人") }
            return
        }
        scope.launch {
            apiClient.sendWsFrame(WsClientFrame.VideoRoomInvite(clean))
            uiState.update { it.copy(notice = "已向 ${clean.size} 位联系人发送多人视频邀请") }
        }
    }

    fun leaveVideoRoom() {
        synchronized(callSignalLock) {
            videoRoomStageReady = false
            pendingVideoRoomSignals.clear()
        }
        uiState.update {
            it.copy(
                videoRoomJoined = false,
                videoRoomMicMuted = false,
                videoRoomCamOff = false
            )
        }
        scope.launch {
            apiClient.sendWsFrame(WsClientFrame.VideoRoomLeave(System.currentTimeMillis()))
        }
    }

    fun toggleVideoRoomMic() {
        val next = !uiState.value.videoRoomMicMuted
        uiState.update { it.copy(videoRoomMicMuted = next) }
        if (uiState.value.videoRoomJoined) {
            scope.launch {
                apiClient.sendWsFrame(
                    WsClientFrame.VideoRoomToggle(micMuted = next, camOff = uiState.value.videoRoomCamOff)
                )
            }
        }
    }

    fun toggleVideoRoomCam() {
        val next = !uiState.value.videoRoomCamOff
        uiState.update { it.copy(videoRoomCamOff = next) }
        if (uiState.value.videoRoomJoined) {
            scope.launch {
                apiClient.sendWsFrame(
                    WsClientFrame.VideoRoomToggle(micMuted = uiState.value.videoRoomMicMuted, camOff = next)
                )
            }
        }
    }

    fun sendVideoRoomOffer(targetMemberId: String, sdp: String, mediaType: String) {
        scope.launch {
            sendWsSignalWithRetry(
                WsClientFrame.CallOffer(
                    callId = "family-video-room",
                    targetMemberId = targetMemberId,
                    sdp = sdp,
                    mediaType = mediaType
                )
            )
        }
    }

    fun sendVideoRoomAnswer(targetMemberId: String, sdp: String) {
        scope.launch {
            sendWsSignalWithRetry(
                WsClientFrame.CallAnswer(
                    callId = "family-video-room",
                    targetMemberId = targetMemberId,
                    sdp = sdp
                )
            )
        }
    }

    fun sendVideoRoomIce(targetMemberId: String, candidateJson: String) {
        scope.launch {
            sendWsSignalWithRetry(
                WsClientFrame.CallIce(
                    callId = "family-video-room",
                    targetMemberId = targetMemberId,
                    candidateJson = candidateJson
                )
            )
        }
    }

    fun sendVideoRoomMediaFrame(targetMemberId: String, kind: String, payload: String) {
        if (!uiState.value.wsConnected) return
        scope.launch {
            runCatching {
                apiClient.sendWsFrame(
                    WsClientFrame.CallMediaFrame(
                        callId = "family-video-room",
                        targetMemberId = targetMemberId,
                        kind = kind,
                        payload = payload
                    )
                )
            }
        }
    }

    fun clearAllSignals() {
        synchronized(callSignalLock) {
            readyOneToOneCallId = null
            pendingIncomingAccept = null
            pendingIncomingOffers.clear()
            pendingIncomingAnswer = null
            pendingIncomingIce.clear()
            pendingIncomingMediaFrame = null
            videoRoomStageReady = false
            pendingVideoRoomSignals.clear()
        }
    }
}
