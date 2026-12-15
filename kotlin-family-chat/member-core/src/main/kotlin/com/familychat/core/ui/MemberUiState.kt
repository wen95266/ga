package com.familychat.core.ui

import com.familychat.core.ai.ModelDownloadState
import com.familychat.core.call.ActiveCallUiState
import com.familychat.core.data.AiCreativeAssetEntity
import com.familychat.core.data.SavedFamilyAccount
import com.familychat.core.service.MemberRuntimeState
import com.familychat.shared.MemberDto
import com.familychat.shared.RoomDto
import com.familychat.shared.ServerInfoDto
import com.familychat.shared.VideoRoomStateDto
import java.io.File

data class DecryptedMessage(
    val id: String,
    val roomId: String,
    val senderId: String,
    val senderName: String,
    val senderRole: String,
    val text: String,
    val decryptFailed: Boolean,
    val createdAt: Long
)

data class PersonalAiTurn(
    val id: String,
    val isUser: Boolean,
    val text: String,
    val timestamp: Long
)

data class MemberNodeUiState(
    val serverUrl: String = "",
    val fallbackDomains: List<String> = emptyList(),
    val tsnetTarget: String = "",
    val tsnetProfileId: String = "",
    val tsnetHostname: String = "",
    val tsnetControlUrl: String = "",
    val isLocalHost: Boolean = false,
    val expectedFamilyId: String = "",
    val familyPassphrase: String = "",
    val serverInfo: ServerInfoDto? = null,
    val currentUser: MemberDto? = null,
    val token: String = "",
    val rooms: List<RoomDto> = emptyList(),
    val members: List<MemberDto> = emptyList(),
    val activeRoom: RoomDto? = null,
    val messages: List<DecryptedMessage> = emptyList(),
    val wsConnected: Boolean = false,
    val activeTransportLabel: String = "未连接",
    val p2pRelayActive: Boolean = false,
    val p2pPeerCount: Int = 0,
    val p2pPendingCount: Int = 0,
    val loading: Boolean = false,
    val mediaTransferStatus: String? = null,
    val error: String? = null,
    val notice: String? = null,
    val activeAccountKey: String = "",
    val savedAccounts: List<SavedFamilyAccount> = emptyList(),
    val hasAppLock: Boolean = false,
    val appLocked: Boolean = false,
    val memoryOnlyChat: Boolean = false,
    val localAutoCleanMinutes: Int = 0,
    val preferredNickname: String = "",

    // Local Node Runtime
    val nodeRuntime: MemberRuntimeState = MemberRuntimeState(),

    // Multi-Party Family Video Chat Room
    val videoRoomState: VideoRoomStateDto = VideoRoomStateDto(),
    val videoRoomJoined: Boolean = false,
    val videoRoomMicMuted: Boolean = false,
    val videoRoomCamOff: Boolean = false,

    // Active 1-to-1 WebRTC Call
    val activeCall: ActiveCallUiState? = null,

    // Personal Standalone Multimodal AI Studio
    val personalTurns: List<PersonalAiTurn> = listOf(
        PersonalAiTurn(
            id = "welcome",
            isUser = false,
            text = "你好！这里是 HearthChat 本地 AI 工坊。私人对话、文生图与 AI 作曲均在本机离线运行，无需联网或上传家庭服务器。",
            timestamp = System.currentTimeMillis()
        )
    ),
    val askingPersonalAi: Boolean = false,
    val generatingArtwork: Boolean = false,
    val generatingMusic: Boolean = false,
    val creativeAssets: List<AiCreativeAssetEntity> = emptyList(),
    val activeTextModelId: String? = null,
    val downloadedModels: Map<String, File> = emptyMap(),
    val modelDownloadState: ModelDownloadState = ModelDownloadState(),
    val deviceTotalRamGb: Int = 8,
    val recommendedTierLabel: String = "均衡级 (6GB - 8GB)"
)
