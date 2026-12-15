package com.familychat.core.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.ChatBubble
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Contacts
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.VideocamOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.familychat.core.call.MultiPartyVideoRoomStage
import com.familychat.shared.MemberDto

@Composable
internal fun ContactsAndVideoPane(
    uiState: MemberNodeUiState,
    viewModel: MemberNodeViewModel,
    context: Context,
    onRequestCallPermissions: (Boolean, () -> Unit) -> Unit,
    onOpenChatTab: () -> Unit = {}
) {
    val roomState = uiState.videoRoomState
    val participants = roomState.participants
    var showShareDialog by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var selectingForGroupVideo by remember { mutableStateOf(false) }
    var selectedMemberIds by remember { mutableStateOf(emptySet<String>()) }
    var showInviteDialog by remember { mutableStateOf(false) }
    var inviteDialogSearch by remember { mutableStateOf("") }
    var inviteDialogSelection by remember { mutableStateOf(emptySet<String>()) }

    val webPortalUrl = uiState.fallbackDomains.firstOrNull { it.startsWith("https://") }
        ?: uiState.nodeRuntime.savedTunnelDomain.takeIf { it.startsWith("https://") }

    if (uiState.currentUser == null || uiState.token.isBlank()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp),
            verticalArrangement = Arrangement.Center
        ) {
            Card(
                colors = CardDefaults.cardColors(containerColor = Color.White),
                border = BorderStroke(1.dp, Hairline),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Default.Contacts, contentDescription = null, tint = MutedInk, modifier = Modifier.size(36.dp))
                    Text("请先在「聊天」页登录家庭账号", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Text(
                        "登录后可查看全部家庭联系人、搜索成员并发起一对一语音/视频或选择联系人发起多人视频。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MutedInk
                    )
                }
            }
        }
        return
    }

    val myId = uiState.currentUser.id
    val allPeers = remember(uiState.members, myId) {
        uiState.members
            .filter { it.id != myId }
            .sortedWith(compareByDescending<MemberDto> { it.online }.thenBy { it.displayName })
    }

    if (uiState.videoRoomJoined) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Card(
                colors = CardDefaults.cardColors(containerColor = Color.White),
                border = BorderStroke(1.dp, Hairline),
                shape = RoundedCornerShape(12.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Default.Groups, contentDescription = null, tint = BrandTeal)
                    Spacer(modifier = Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = roomState.roomTitle.ifBlank { "家庭多人视频聊天室" },
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = buildString {
                                append("当前 ${participants.size} 人在线")
                                if (roomState.hostDisplayName.isNotBlank()) {
                                    append(" · 发起人：${roomState.hostDisplayName}")
                                }
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MutedInk
                        )
                    }
                    IconButton(onClick = {
                        inviteDialogSearch = ""
                        inviteDialogSelection = emptySet()
                        showInviteDialog = true
                    }) {
                        Icon(Icons.Default.PersonAdd, contentDescription = "邀请联系人", tint = BrandTeal)
                    }
                    if (webPortalUrl != null) {
                        IconButton(onClick = { showShareDialog = true }) {
                            Icon(Icons.Default.ContentCopy, contentDescription = "Safari 浏览器接入", tint = BrandTeal)
                        }
                    }
                }
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .background(Color(0xFF0B111E))
                    .border(1.dp, Hairline)
            ) {
                MultiPartyVideoRoomStage(
                    myMemberId = myId,
                    myDisplayName = uiState.currentUser.displayName,
                    participants = participants,
                    micMuted = uiState.videoRoomMicMuted,
                    camOff = uiState.videoRoomCamOff,
                    signalEvents = viewModel.callSignals,
                    onRoomStageReady = { viewModel.onVideoRoomStageReady() },
                    onRoomStageDisposed = { viewModel.onVideoRoomStageDisposed() },
                    onSendRoomOffer = { targetId, sdp, media -> viewModel.sendVideoRoomOffer(targetId, sdp, media) },
                    onSendRoomAnswer = { targetId, sdp -> viewModel.sendVideoRoomAnswer(targetId, sdp) },
                    onSendRoomIce = { targetId, ice -> viewModel.sendVideoRoomIce(targetId, ice) },
                    onSendRoomMediaFrame = { targetId, kind, payload -> viewModel.sendVideoRoomMediaFrame(targetId, kind, payload) },
                    modifier = Modifier.fillMaxSize()
                )
            }

            Surface(
                color = Color.White,
                border = BorderStroke(1.dp, Hairline),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedButton(
                        onClick = { viewModel.toggleVideoRoomMic() },
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = if (uiState.videoRoomMicMuted) Color(0xFFB91C1C) else InkDark
                        ),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            if (uiState.videoRoomMicMuted) Icons.Default.MicOff else Icons.Default.Mic,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(if (uiState.videoRoomMicMuted) "已静音" else "麦克风开", maxLines = 1)
                    }

                    OutlinedButton(
                        onClick = { viewModel.toggleVideoRoomCam() },
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = if (uiState.videoRoomCamOff) Color(0xFFB91C1C) else InkDark
                        ),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            if (uiState.videoRoomCamOff) Icons.Default.VideocamOff else Icons.Default.Videocam,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(if (uiState.videoRoomCamOff) "画面已关" else "摄像头开", maxLines = 1)
                    }

                    Button(
                        onClick = { viewModel.leaveVideoRoom() },
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFB91C1C)),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.CallEnd, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("离开房间", maxLines = 1)
                    }
                }
            }
        }
    } else {
        val trimmedQuery = searchQuery.trim()
        val filteredPeers = remember(allPeers, trimmedQuery) {
            if (trimmedQuery.isBlank()) {
                allPeers
            } else {
                allPeers.filter { peer ->
                    peer.displayName.contains(trimmedQuery, ignoreCase = true) ||
                        peer.roleLabel.contains(trimmedQuery, ignoreCase = true) ||
                        peer.phone.contains(trimmedQuery, ignoreCase = true)
                }
            }
        }
        val canJoinActiveRoom = roomState.active && (
            roomState.invitedMemberIds.isEmpty() ||
                myId in roomState.invitedMemberIds ||
                roomState.hostMemberId == myId
            )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = if (selectingForGroupVideo) BrandTealSoft else Color.White
                ),
                border = BorderStroke(1.dp, if (selectingForGroupVideo) BrandTeal else Hairline),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Default.Groups, contentDescription = null, tint = BrandTeal)
                        Spacer(modifier = Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (selectingForGroupVideo) {
                                    "选择多人视频联系人 (${selectedMemberIds.size})"
                                } else {
                                    "家庭联系人 (${allPeers.size})"
                                },
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = if (selectingForGroupVideo) {
                                    "勾选下方需要加入的联系人后点击开始视频"
                                } else {
                                    "先选择联系人再发起多人视频，避免误入通话"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MutedInk
                            )
                        }
                        if (!selectingForGroupVideo) {
                            Button(
                                onClick = {
                                    selectedMemberIds = emptySet()
                                    selectingForGroupVideo = true
                                },
                                enabled = allPeers.isNotEmpty(),
                                shape = RoundedCornerShape(10.dp)
                            ) {
                                Icon(Icons.Default.Videocam, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("多人视频")
                            }
                        }
                    }

                    if (selectingForGroupVideo) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OutlinedButton(
                                onClick = {
                                    selectingForGroupVideo = false
                                    selectedMemberIds = emptySet()
                                }
                            ) {
                                Text("取消")
                            }
                            TextButton(
                                onClick = {
                                    val visibleIds = filteredPeers.map { it.id }.toSet()
                                    selectedMemberIds = if (visibleIds.isNotEmpty() && selectedMemberIds.containsAll(visibleIds)) {
                                        selectedMemberIds - visibleIds
                                    } else {
                                        selectedMemberIds + visibleIds
                                    }
                                }
                            ) {
                                Text("全选/反选")
                            }
                            Spacer(modifier = Modifier.weight(1f))
                            Button(
                                onClick = {
                                    val targets = selectedMemberIds.toList()
                                    onRequestCallPermissions(true) {
                                        viewModel.joinVideoRoom(targets)
                                        selectingForGroupVideo = false
                                        selectedMemberIds = emptySet()
                                    }
                                },
                                enabled = selectedMemberIds.isNotEmpty(),
                                shape = RoundedCornerShape(10.dp)
                            ) {
                                Icon(Icons.Default.Videocam, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("开始视频 (${selectedMemberIds.size})")
                            }
                        }
                    }
                }
            }

            if (roomState.active) {
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = if (canJoinActiveRoom) BrandTealSoft else Color.White
                    ),
                    border = BorderStroke(1.dp, if (canJoinActiveRoom) BrandTeal else Hairline),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (canJoinActiveRoom) {
                                    val hostPrefix = roomState.hostDisplayName.takeIf { it.isNotBlank() }?.let { "${it}邀请你加入多人视频" } ?: "当前多人视频进行中"
                                    "$hostPrefix（${participants.size} 人在线）"
                                } else {
                                    "${roomState.hostDisplayName.ifBlank { "其他成员" }}正在进行私密多人视频（需受邀加入）"
                                },
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = if (canJoinActiveRoom) BrandTeal else MutedInk
                            )
                            if (participants.isNotEmpty()) {
                                Text(
                                    text = "正在通话：" + participants.joinToString("、") { it.displayName },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MutedInk,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        if (canJoinActiveRoom) {
                            Button(
                                onClick = {
                                    onRequestCallPermissions(true) { viewModel.joinVideoRoom() }
                                },
                                shape = RoundedCornerShape(10.dp)
                            ) {
                                Text("加入通话")
                            }
                        }
                    }
                }
            }

            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = { Text("搜索联系人昵称、身份或账号") },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                trailingIcon = {
                    if (searchQuery.isNotEmpty()) {
                        IconButton(onClick = { searchQuery = "" }) {
                            Icon(Icons.Default.Close, contentDescription = "清空搜索")
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            )

            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(bottom = 8.dp)
            ) {
                if (filteredPeers.isEmpty()) {
                    item {
                        Card(
                            colors = CardDefaults.cardColors(containerColor = Color.White),
                            border = BorderStroke(1.dp, Hairline),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(24.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = if (allPeers.isEmpty()) "暂无其他家庭成员" else "未找到匹配的联系人",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = if (allPeers.isEmpty()) "管理员授权并邀请家人入网后，联系人会显示在这里。" else "请换个关键词试试。",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MutedInk
                                )
                            }
                        }
                    }
                } else {
                    items(filteredPeers, key = { it.id }) { peer ->
                        val isSelected = peer.id in selectedMemberIds
                        Card(
                            colors = CardDefaults.cardColors(
                                containerColor = if (selectingForGroupVideo && isSelected) BrandTealSoft else Color.White
                            ),
                            border = BorderStroke(1.dp, if (selectingForGroupVideo && isSelected) BrandTeal else Hairline),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(enabled = selectingForGroupVideo) {
                                    selectedMemberIds = if (isSelected) {
                                        selectedMemberIds - peer.id
                                    } else {
                                        selectedMemberIds + peer.id
                                    }
                                }
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Box(contentAlignment = Alignment.BottomEnd) {
                                    Box(
                                        modifier = Modifier
                                            .size(40.dp)
                                            .clip(CircleShape)
                                            .background(BrandTealSoft),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = peer.displayName.take(1).ifBlank { "家" },
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = BrandTeal
                                        )
                                    }
                                    Box(
                                        modifier = Modifier
                                            .size(10.dp)
                                            .clip(CircleShape)
                                            .background(if (peer.online) BrandTeal else Color(0xFFCBD5E1))
                                    )
                                }

                                Column(modifier = Modifier.weight(1f)) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Text(
                                            text = peer.displayName,
                                            style = MaterialTheme.typography.bodyLarge,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        if (peer.isAdmin) {
                                            Surface(
                                                color = BrandTealSoft,
                                                shape = RoundedCornerShape(6.dp)
                                            ) {
                                                Text(
                                                    text = "管理员",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = BrandTeal,
                                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                                )
                                            }
                                        }
                                    }
                                    Text(
                                        text = buildString {
                                            append(peer.roleLabel.ifBlank { "家庭成员" })
                                            if (peer.phone.isNotBlank()) {
                                                append(" · ${peer.phone}")
                                            }
                                            append(if (peer.online) " · 在线" else " · 离线")
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MutedInk,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }

                                if (selectingForGroupVideo) {
                                    Checkbox(
                                        checked = isSelected,
                                        onCheckedChange = { checked ->
                                            selectedMemberIds = if (checked) {
                                                selectedMemberIds + peer.id
                                            } else {
                                                selectedMemberIds - peer.id
                                            }
                                        }
                                    )
                                } else {
                                    Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                        IconButton(
                                            onClick = {
                                                viewModel.openDirectMessage(peer) { onOpenChatTab() }
                                            }
                                        ) {
                                            Icon(
                                                Icons.Default.ChatBubble,
                                                contentDescription = "私聊",
                                                tint = Color(0xFF0F6E63)
                                            )
                                        }
                                        IconButton(
                                            onClick = {
                                                onRequestCallPermissions(false) { viewModel.startCall(peer, "audio") }
                                            }
                                        ) {
                                            Icon(
                                                Icons.Default.Call,
                                                contentDescription = "语音通话",
                                                tint = BrandTeal
                                            )
                                        }
                                        IconButton(
                                            onClick = {
                                                onRequestCallPermissions(true) { viewModel.startCall(peer, "video") }
                                            }
                                        ) {
                                            Icon(
                                                Icons.Default.Videocam,
                                                contentDescription = "视频通话",
                                                tint = Color(0xFF1D4ED8)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showInviteDialog) {
        val alreadyAllowed = roomState.participants.map { it.memberId }.toSet() + roomState.invitedMemberIds.toSet()
        val inviteCandidates = allPeers.filter { it.id !in alreadyAllowed }
        val q = inviteDialogSearch.trim()
        val filteredCandidates = if (q.isBlank()) {
            inviteCandidates
        } else {
            inviteCandidates.filter {
                it.displayName.contains(q, ignoreCase = true) ||
                    it.roleLabel.contains(q, ignoreCase = true) ||
                    it.phone.contains(q, ignoreCase = true)
            }
        }
        AlertDialog(
            onDismissRequest = { showInviteDialog = false },
            title = { Text("邀请联系人加入多人视频") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = inviteDialogSearch,
                        onValueChange = { inviteDialogSearch = it },
                        placeholder = { Text("搜索要邀请的联系人") },
                        leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (filteredCandidates.isEmpty()) {
                        Text(
                            text = if (inviteCandidates.isEmpty()) "所有家庭联系人已在通话中或已被邀请" else "未找到匹配的联系人",
                            style = MaterialTheme.typography.bodySmall,
                            color = MutedInk
                        )
                    } else {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(240.dp)
                                .verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            filteredCandidates.forEach { candidate ->
                                val checked = candidate.id in inviteDialogSelection
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            inviteDialogSelection = if (checked) {
                                                inviteDialogSelection - candidate.id
                                            } else {
                                                inviteDialogSelection + candidate.id
                                            }
                                        }
                                        .padding(vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Checkbox(
                                        checked = checked,
                                        onCheckedChange = { c ->
                                            inviteDialogSelection = if (c) {
                                                inviteDialogSelection + candidate.id
                                            } else {
                                                inviteDialogSelection - candidate.id
                                            }
                                        }
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(candidate.displayName, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                                        Text(
                                            "${candidate.roleLabel.ifBlank { "成员" }} · ${if (candidate.online) "在线" else "离线"}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MutedInk
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.inviteToVideoRoom(inviteDialogSelection.toList())
                        showInviteDialog = false
                    },
                    enabled = inviteDialogSelection.isNotEmpty()
                ) {
                    Text("发送邀请 (${inviteDialogSelection.size})")
                }
            },
            dismissButton = {
                TextButton(onClick = { showInviteDialog = false }) { Text("取消") }
            }
        )
    }

    if (showShareDialog && webPortalUrl != null) {
        AlertDialog(
            onDismissRequest = { showShareDialog = false },
            title = { Text("苹果 Safari 免安装加入视频房") },
            text = {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        "复制下方网址发送给受邀使用 iPhone / iPad 的家人，在 Safari 中打开并登录即可加入本次多人视频聊天。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MutedInk
                    )
                    Text(webPortalUrl, style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace, color = BrandTeal)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("SafariUrl", webPortalUrl))
                    viewModel.reportUiNotice("已复制 Safari 网址")
                    showShareDialog = false
                }) {
                    Text("复制网址")
                }
            },
            dismissButton = {
                TextButton(onClick = { showShareDialog = false }) { Text("关闭") }
            }
        )
    }
}
