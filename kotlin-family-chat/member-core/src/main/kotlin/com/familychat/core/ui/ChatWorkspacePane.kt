package com.familychat.core.ui

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.view.Gravity
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.MediaController
import android.widget.VideoView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.content.ContextCompat
import com.familychat.shared.HearthProtocol
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@Composable
internal fun ChatWorkspacePane(
    uiState: MemberNodeUiState,
    viewModel: MemberNodeViewModel,
    adminAuthorized: Boolean,
    onOpenSettings: () -> Unit
) {
    val context = LocalContext.current
    if (uiState.currentUser == null || uiState.token.isBlank()) {
        if (!adminAuthorized) {
            var enrollCode by remember { mutableStateOf("") }
            var displayName by remember(uiState.preferredNickname) {
                mutableStateOf(uiState.preferredNickname)
            }

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Card(
                    colors = CardDefaults.cardColors(containerColor = Color.White),
                    border = BorderStroke(1.dp, Hairline),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            text = "加入家庭网络（一次性授权码）",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "可直接粘贴家人签发的一次性 HC2: 或 tskey-auth- 授权码入网；应用锁与自建网络主控均可在底部「设置」中随时开启。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MutedInk
                        )
                        OutlinedTextField(
                            value = enrollCode,
                            onValueChange = { enrollCode = it },
                            label = { Text("一次性 tsnet 授权码（HC2: 或 tskey-auth-）") },
                            placeholder = { Text("粘贴一次性 HC2: 或 tskey-auth- 授权码") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = displayName,
                            onValueChange = { displayName = it },
                            label = { Text("我的聊天昵称（可在设置中修改）") },
                            placeholder = { Text("如：妈妈 / 爸爸 / 小宝") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Button(
                            onClick = {
                                viewModel.enrollMemberWithTsnetCode(
                                    rawCode = enrollCode,
                                    displayName = displayName
                                )
                            },
                            enabled = !uiState.loading,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            if (uiState.loading) {
                                CircularProgressIndicator(modifier = Modifier.size(18.dp), color = Color.White, strokeWidth = 2.dp)
                                Spacer(modifier = Modifier.width(8.dp))
                            }
                            Text("加入家庭网络并进入聊天")
                        }
                        HorizontalDivider(color = Hairline)
                        if (uiState.savedAccounts.isNotEmpty()) {
                            Text(
                                text = "快速切换已保存的网络：",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = InkDark
                            )
                            uiState.savedAccounts.forEach { acc ->
                                val isHost = acc.isLocalHost || acc.isAdmin
                                OutlinedButton(
                                    onClick = { viewModel.switchAccount(acc.accountKey) },
                                    enabled = !uiState.loading,
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        "${acc.familyName.ifBlank { acc.expectedFamilyId.ifBlank { "HearthChat" } }}（${if (isHost) "自建·管理员" else "已加入·${acc.displayName}"}）",
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            HorizontalDivider(color = Hairline)
                        }
                        OutlinedButton(
                            onClick = onOpenSettings,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("自建家庭主节点？前往「设置 → 授权自建网络」")
                        }
                    }
                }
            }
            return
        }

        // Single-Account Admin UX: automatically switches between first-time initialization and sole-admin login.
        val boundAdminAccount = uiState.nodeRuntime.authorizedAdminAccount
            .ifBlank { uiState.serverInfo?.authorizedAdminAccount.orEmpty() }
            .trim()
        val adminAlreadyInitialized = boundAdminAccount.isNotBlank() || uiState.serverInfo?.adminRegistered == true

        var codeOrDomain by remember { mutableStateOf("") }
        var account by remember(boundAdminAccount) { mutableStateOf(boundAdminAccount) }
        var displayName by remember(uiState.preferredNickname) {
            mutableStateOf(uiState.preferredNickname.ifBlank { "家庭管理员" })
        }
        var password by remember { mutableStateOf("") }
        var familyName by remember(uiState.nodeRuntime.familyName) {
            mutableStateOf(uiState.nodeRuntime.familyName.ifBlank { "我的家庭空间" })
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Card(
                colors = CardDefaults.cardColors(containerColor = Color.White),
                border = BorderStroke(1.dp, Hairline),
                shape = RoundedCornerShape(12.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = if (adminAlreadyInitialized) "唯一主管理员账号登录" else "首次初始化家庭与主管理员账号",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = if (adminAlreadyInitialized) {
                            if (boundAdminAccount.isNotBlank()) {
                                "本设备已绑定唯一主管理员账号「$boundAdminAccount」（不可创建第二个账号），请输入密码进入聊天；如需管理组网与域名请前往「设置 → 授权自建网络」。"
                            } else {
                                "本机家庭节点已初始化，请使用主管理员账号密码登录。"
                            }
                        } else {
                            "已授权自建网络能力！首次部署可在此创建家庭空间与本机唯一主管理员账号，创建后将直接占 1 个管理员名额并自动进入聊天。"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MutedInk
                    )
                    if (adminAlreadyInitialized) {
                        OutlinedTextField(
                            value = codeOrDomain,
                            onValueChange = { codeOrDomain = it },
                            label = { Text("节点域名（本机主节点留空即可）") },
                            placeholder = { Text("留空直连本机，或输入 https://home.example.com") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        val lockAccountToLocal = boundAdminAccount.isNotBlank() && codeOrDomain.isBlank()
                        OutlinedTextField(
                            value = account,
                            onValueChange = { if (!lockAccountToLocal) account = it },
                            readOnly = lockAccountToLocal,
                            label = {
                                Text(
                                    if (lockAccountToLocal) "已绑定唯一管理员账号（已锁定）"
                                    else "管理员账号 / 手机号（至少 3 位）"
                                )
                            },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = password,
                            onValueChange = { password = it },
                            label = { Text("管理员密码（至少 4 位）") },
                            visualTransformation = PasswordVisualTransformation(),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Button(
                            onClick = { viewModel.loginExistingNode(codeOrDomain, account, password) },
                            enabled = !uiState.loading,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            if (uiState.loading) {
                                CircularProgressIndicator(modifier = Modifier.size(18.dp), color = Color.White, strokeWidth = 2.dp)
                                Spacer(modifier = Modifier.width(8.dp))
                            }
                            Text("登录进入家庭聊天")
                        }
                    } else {
                        OutlinedTextField(
                            value = familyName,
                            onValueChange = { familyName = it },
                            label = { Text("家庭空间名称") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = account,
                            onValueChange = { account = it },
                            label = { Text("设置唯一主管理员账号 / 手机号（至少 3 位）") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = displayName,
                            onValueChange = { displayName = it },
                            label = { Text("管理员聊天昵称") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = password,
                            onValueChange = { password = it },
                            label = { Text("设置管理员密码（至少 4 位）") },
                            visualTransformation = PasswordVisualTransformation(),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Button(
                            onClick = {
                                viewModel.initializeAndLoginLocalNode(account, displayName, password, familyName)
                            },
                            enabled = !uiState.loading,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            if (uiState.loading) {
                                CircularProgressIndicator(modifier = Modifier.size(18.dp), color = Color.White, strokeWidth = 2.dp)
                                Spacer(modifier = Modifier.width(8.dp))
                            }
                            Text("创建家庭并登录管理端")
                        }
                    }
                    OutlinedButton(
                        onClick = onOpenSettings,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("前往「设置 → 授权自建网络」管理主节点")
                    }
                }
            }
        }
        return
    }

    var inputText by remember { mutableStateOf("") }
    var isRecording by remember { mutableStateOf(false) }
    var recorder by remember { mutableStateOf<MediaRecorder?>(null) }
    var recordFile by remember { mutableStateOf<File?>(null) }
    var recordStartMs by remember { mutableStateOf(0L) }
    var showConfirmWipeDialog by remember { mutableStateOf(false) }

    DisposableEffect(Unit) {
        onDispose {
            runCatching { recorder?.stop() }
            runCatching { recorder?.release() }
            recorder = null
            runCatching { recordFile?.delete() }
            recordFile = null
        }
    }

    val mediaPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            runCatching {
                val (fileName, _) = queryDisplayNameAndSize(context, uri)
                val mimeType = context.contentResolver.getType(uri).orEmpty()
                viewModel.sendSharedMediaUri(uri, fileName, mimeType)
            }.onFailure { err ->
                viewModel.reportUiError(err.message ?: "读取分享文件失败")
            }
        }
    }

    val audioPermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}

    val activeRoom = uiState.activeRoom
    val isDmRoom = activeRoom?.let { HearthProtocol.isDmRoomId(it.id) } == true
    val isPrivateRoom = activeRoom?.isPrivate == true
    val allowMediaDownload = isPrivateRoom && !isDmRoom
    val canWipeRoom = activeRoom != null && (!isPrivateRoom || uiState.currentUser.isAdmin)

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color.White)
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            uiState.rooms.forEach { room ->
                val prefix = when {
                    HearthProtocol.isDmRoomId(room.id) -> "私聊 · "
                    room.isPrivate -> "私密 · "
                    else -> ""
                }
                val labelText = if (HearthProtocol.isDmRoomId(room.id)) {
                    room.name
                } else {
                    "$prefix${room.name}"
                }
                FilterChip(
                    selected = uiState.activeRoom?.id == room.id,
                    onClick = { viewModel.selectRoom(room) },
                    label = { Text(labelText) }
                )
            }
        }

        if (activeRoom != null) {
            HorizontalDivider(color = Hairline)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFFF9FAF8))
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    Icons.Default.Lock,
                    contentDescription = null,
                    tint = if (isPrivateRoom) Color(0xFF1E3A5F) else BrandTeal,
                    modifier = Modifier.size(14.dp)
                )
                val policySuffix = when {
                    isPrivateRoom -> ""
                    uiState.memoryOnlyChat -> " · 仅内存(下线即空)"
                    uiState.localAutoCleanMinutes > 0 -> " · ${formatMemberRetentionLabel(uiState.localAutoCleanMinutes)}清理"
                    else -> ""
                }
                Text(
                    text = when {
                        isDmRoom -> "防截屏 · 双方分布式$policySuffix · 禁止下载"
                        isPrivateRoom -> "防截屏已开启 · 私密频道(仅存主管理端)"
                        else -> "防截屏 · 分布式自存$policySuffix · 禁止下载"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MutedInk,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (canWipeRoom) {
                    TextButton(
                        onClick = { showConfirmWipeDialog = true },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                    ) {
                        Icon(
                            Icons.Default.Delete,
                            contentDescription = null,
                            tint = Color(0xFFB91C1C),
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = when {
                                isDmRoom -> "删除双方记录"
                                isPrivateRoom -> "清空频道"
                                else -> "清理我的记录"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = Color(0xFFB91C1C)
                        )
                    }
                }
            }
        }

        HorizontalDivider(color = Hairline)

        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            items(uiState.messages, key = { it.id }) { msg ->
                val isMine = msg.senderId == uiState.currentUser.id
                MessageBubbleRow(
                    msg = msg,
                    isMine = isMine,
                    roomId = uiState.activeRoom?.id.orEmpty(),
                    allowMediaDownload = allowMediaDownload,
                    viewModel = viewModel
                )
            }
        }

        Surface(color = Color.White) {
            Column {
                HorizontalDivider(color = Hairline)
                uiState.mediaTransferStatus?.let { statusMsg ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Color(0xFFE3F3F0))
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(14.dp),
                            strokeWidth = 2.dp,
                            color = BrandTeal
                        )
                        Text(
                            text = statusMsg,
                            style = MaterialTheme.typography.labelSmall,
                            color = BrandTeal,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    HorizontalDivider(color = Hairline)
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    IconButton(onClick = { mediaPicker.launch(arrayOf("*/*")) }) {
                        Icon(Icons.Default.Share, contentDescription = "分享媒体或文件", tint = MutedInk)
                    }
                    IconButton(onClick = {
                        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                            PackageManager.PERMISSION_GRANTED
                        if (!granted) {
                            audioPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                            return@IconButton
                        }
                        if (!isRecording) {
                            runCatching {
                                val outFile = File.createTempFile("voice_", ".m4a", context.cacheDir)
                                val rec = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                                    MediaRecorder(context)
                                } else {
                                    @Suppress("DEPRECATION")
                                    MediaRecorder()
                                }
                                rec.setAudioSource(MediaRecorder.AudioSource.MIC)
                                rec.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                                rec.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                                rec.setOutputFile(outFile.absolutePath)
                                rec.prepare()
                                rec.start()
                                recorder = rec
                                recordFile = outFile
                                recordStartMs = System.currentTimeMillis()
                                isRecording = true
                            }.onFailure { err ->
                                runCatching { recorder?.release() }
                                recorder = null
                                runCatching { recordFile?.delete() }
                                recordFile = null
                                isRecording = false
                                viewModel.reportUiError("无法启动录音：${err.message ?: "请检查麦克风权限"}")
                            }
                        } else {
                            val activeRec = recorder
                            val outFile = recordFile
                            recorder = null
                            recordFile = null
                            isRecording = false
                            runCatching {
                                activeRec?.stop()
                                val f = outFile
                                if (f != null && f.exists() && f.length() > 0L) {
                                    val sec = ((System.currentTimeMillis() - recordStartMs) / 1000L).toInt().coerceAtLeast(1)
                                    viewModel.sendVoiceMessage(sec, f.readBytes())
                                } else {
                                    viewModel.reportUiError("未检测到有效语音，请重新录制")
                                }
                            }.onFailure {
                                viewModel.reportUiError("录音时间太短或已中断，请重新录制")
                            }
                            runCatching { activeRec?.release() }
                            runCatching { outFile?.delete() }
                        }
                    }) {
                        Icon(
                            if (isRecording) Icons.Default.Stop else Icons.Default.Mic,
                            contentDescription = "语音",
                            tint = if (isRecording) Color.Red else MutedInk
                        )
                    }
                    OutlinedTextField(
                        value = inputText,
                        onValueChange = { inputText = it },
                        placeholder = { Text(if (isRecording) "正在录音，点停止发送..." else "端到端加密消息...") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = {
                        if (inputText.isNotBlank()) {
                            viewModel.sendMessage(inputText)
                            inputText = ""
                        }
                    }) {
                        Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "发送", tint = BrandTeal)
                    }
                }
            }
        }
    }

    if (showConfirmWipeDialog && activeRoom != null) {
        AlertDialog(
            onDismissRequest = { showConfirmWipeDialog = false },
            title = {
                Text(
                    when {
                        isDmRoom -> "删除双方聊天记录？"
                        isPrivateRoom -> "清空私密频道记录？"
                        else -> "清理我的聊天记录？"
                    }
                )
            },
            text = {
                Text(
                    when {
                        isDmRoom -> "确定清理「${activeRoom.name}」的聊天记录吗？两方任意一方删除后，双方都将无法再查看本次私聊的历史记录与媒体。"
                        isPrivateRoom -> "确定清空私密频道「${activeRoom.name}」在管理端服务器保存的全部消息吗？"
                        else -> "清理后，您在本频道发出的历史消息和媒体将从您自己及其他所有家庭成员设备中同步清除，其他人发出的消息保持不变。"
                    }
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.wipeCurrentRoomMessages()
                        showConfirmWipeDialog = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFB91C1C))
                ) {
                    Text("确认清理")
                }
            },
            dismissButton = {
                TextButton(onClick = { showConfirmWipeDialog = false }) { Text("取消") }
            }
        )
    }
}

@Composable
private fun MessageBubbleRow(
    msg: DecryptedMessage,
    isMine: Boolean,
    roomId: String,
    allowMediaDownload: Boolean,
    viewModel: MemberNodeViewModel
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var decodedBmp by remember(msg.id) { mutableStateOf<Bitmap?>(null) }
    var imageLoadFailed by remember(msg.id) { mutableStateOf(false) }
    var retryImageTick by remember(msg.id) { mutableStateOf(0) }
    var videoThumb by remember(msg.id) { mutableStateOf<Bitmap?>(null) }
    var videoLoading by remember(msg.id) { mutableStateOf(false) }
    var playingVideoFile by remember(msg.id) { mutableStateOf<File?>(null) }
    var voicePlaying by remember { mutableStateOf(false) }

    val isImageRef = msg.text.startsWith(HearthProtocol.MEDIA_IMAGE_REF_PREFIX)
    val isVoiceRef = msg.text.startsWith(HearthProtocol.MEDIA_VOICE_REF_PREFIX)
    val fileRef = remember(msg.id, msg.text) { HearthProtocol.parseMediaFileRef(msg.text) }
    val isVideoFile = fileRef != null && HearthProtocol.isVideoMedia(fileRef.mimeType, fileRef.fileName)
    val isAudioFile = fileRef != null && HearthProtocol.isAudioMedia(fileRef.mimeType, fileRef.fileName)
    var fileSaving by remember(msg.id) { mutableStateOf(false) }

    LaunchedEffect(msg.id, msg.text, retryImageTick) {
        if (isImageRef) {
            imageLoadFailed = false
            val mediaId = msg.text.removePrefix(HearthProtocol.MEDIA_IMAGE_REF_PREFIX).substringBefore(';').substringBefore('|').trim()
            val bmp = viewModel.loadDecryptedImageBitmap(roomId, mediaId)
            decodedBmp = bmp
            if (bmp == null) imageLoadFailed = true
        } else if (isVideoFile && fileRef != null && fileRef.sizeBytes <= 16L * 1024L * 1024L) {
            videoThumb = viewModel.loadDecryptedVideoThumbnail(roomId, fileRef.mediaId, fileRef.fileName)
        }
    }

    val openVideoPlayer: () -> Unit = {
        if (fileRef != null && !videoLoading) {
            videoLoading = true
            scope.launch {
                val f = viewModel.loadDecryptedMediaFile(roomId, fileRef.mediaId, fileRef.fileName)
                videoLoading = false
                if (f != null && f.exists() && f.length() > 0L) {
                    playingVideoFile = f
                } else {
                    viewModel.reportUiError("视频解密加载失败或已被清理")
                }
            }
        }
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (isMine) Arrangement.End else Arrangement.Start
    ) {
        Surface(
            color = if (isMine) Color(0xFFDCF2F1) else Color.White,
            border = BorderStroke(1.dp, if (isMine) Color(0xFF99E2DC) else Hairline),
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.widthIn(max = 290.dp)
        ) {
            Column(modifier = Modifier.padding(10.dp)) {
                Text(
                    text = "${msg.senderName} (${msg.senderRole})",
                    style = MaterialTheme.typography.labelSmall,
                    color = MutedInk
                )
                Spacer(modifier = Modifier.height(4.dp))
                when {
                    isImageRef -> {
                        val caption = msg.text.substringAfter('|', "")
                        if (decodedBmp != null) {
                            Image(
                                bitmap = decodedBmp!!.asImageBitmap(),
                                contentDescription = "加密图片",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(170.dp)
                                    .clip(RoundedCornerShape(8.dp))
                            )
                        } else if (imageLoadFailed) {
                            Text(
                                text = "图片加载失败，点击重试",
                                style = MaterialTheme.typography.bodySmall,
                                color = BrandTeal,
                                modifier = Modifier.clickable { retryImageTick++ }
                            )
                        } else {
                            Text("图片解密加载中...", style = MaterialTheme.typography.bodySmall, color = MutedInk)
                        }
                        if (caption.isNotBlank()) {
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(caption, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                    isVoiceRef -> {
                        val rest = msg.text.removePrefix(HearthProtocol.MEDIA_VOICE_REF_PREFIX)
                        val mediaId = rest.substringBefore(':').trim()
                        val secs = rest.substringAfter(':', "3").toIntOrNull() ?: 3
                        OutlinedButton(
                            onClick = {
                                voicePlaying = true
                                scope.launch {
                                    val bytes = viewModel.loadDecryptedVoiceBytes(roomId, mediaId)
                                    if (bytes != null) {
                                        playAudioBytes(context, bytes) { voicePlaying = false }
                                    } else {
                                        voicePlaying = false
                                    }
                                }
                            }
                        ) {
                            Icon(Icons.Default.PlayArrow, contentDescription = "播放")
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(if (voicePlaying) "正在播放语音..." else "语音消息 ${secs}s")
                        }
                    }
                    fileRef != null -> {
                        if (isVideoFile) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(165.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(Color(0xFF0F172A))
                                    .clickable { openVideoPlayer() },
                                contentAlignment = Alignment.Center
                            ) {
                                if (videoThumb != null) {
                                    Image(
                                        bitmap = videoThumb!!.asImageBitmap(),
                                        contentDescription = "视频预览",
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .background(Color.Black.copy(alpha = 0.28f))
                                    )
                                }
                                Surface(
                                    shape = CircleShape,
                                    color = Color.Black.copy(alpha = 0.65f),
                                    modifier = Modifier.size(48.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        if (videoLoading) {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(22.dp),
                                                color = Color.White,
                                                strokeWidth = 2.dp
                                            )
                                        } else {
                                            Icon(
                                                Icons.Default.PlayArrow,
                                                contentDescription = "播放视频",
                                                tint = Color.White,
                                                modifier = Modifier.size(30.dp)
                                            )
                                        }
                                    }
                                }
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = Color.Black.copy(alpha = 0.62f),
                                    modifier = Modifier
                                        .align(Alignment.BottomStart)
                                        .padding(6.dp)
                                ) {
                                    Text(
                                        text = if (videoLoading) "正在解密视频..." else "点击播放 · ${formatFileSizeLabel(fileRef.sizeBytes)}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = Color.White,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.height(6.dp))
                        }

                        val fileIcon = when {
                            isVideoFile -> Icons.Default.Videocam
                            isAudioFile -> Icons.Default.MusicNote
                            else -> Icons.Default.InsertDriveFile
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(Color(0xFFF6F7F5))
                                .padding(8.dp)
                        ) {
                            Icon(fileIcon, contentDescription = null, tint = BrandTeal, modifier = Modifier.size(22.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = fileRef.fileName,
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "${formatFileSizeLabel(fileRef.sizeBytes)} · ${fileRef.mimeType}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MutedInk,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        if (fileRef.caption.isNotBlank()) {
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(fileRef.caption, style = MaterialTheme.typography.bodyMedium)
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            if (isVideoFile) {
                                OutlinedButton(
                                    enabled = !videoLoading,
                                    onClick = openVideoPlayer
                                ) {
                                    Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(if (videoLoading) "加载中..." else "播放视频")
                                }
                            } else if (isAudioFile) {
                                OutlinedButton(
                                    onClick = {
                                        voicePlaying = true
                                        scope.launch {
                                            val audioFile = viewModel.loadDecryptedMediaFile(roomId, fileRef.mediaId, fileRef.fileName)
                                            if (audioFile != null) {
                                                playAudioFile(context, audioFile) { voicePlaying = false }
                                            } else {
                                                voicePlaying = false
                                                viewModel.reportUiError("音频解密下载失败")
                                            }
                                        }
                                    }
                                ) {
                                    Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(if (voicePlaying) "播放中..." else "试听")
                                }
                            }
                            if (allowMediaDownload) {
                                OutlinedButton(
                                    enabled = !fileSaving,
                                    onClick = {
                                        fileSaving = true
                                        scope.launch {
                                            val decFile = viewModel.loadDecryptedMediaFile(roomId, fileRef.mediaId, fileRef.fileName)
                                            if (decFile == null) {
                                                fileSaving = false
                                                viewModel.reportUiError("文件解密下载失败")
                                                return@launch
                                            }
                                            val saved = withContext(Dispatchers.IO) {
                                                saveDecryptedFileToDownloads(
                                                    context = context,
                                                    fileName = fileRef.fileName,
                                                    mimeType = fileRef.mimeType,
                                                    sourceFile = decFile
                                                )
                                            }
                                            fileSaving = false
                                            saved.onSuccess { dest ->
                                                viewModel.reportUiNotice("已保存到下载：$dest")
                                            }.onFailure { err ->
                                                viewModel.reportUiError(err.message ?: "保存文件失败")
                                            }
                                        }
                                    }
                                ) {
                                    Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(if (fileSaving) "保存中..." else "保存")
                                }
                            } else {
                                Text(
                                    text = "分布式防泄密：禁止下载",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MutedInk
                                )
                            }
                        }
                    }
                    else -> {
                        Text(text = msg.text, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
    }

    val activeVideoFile = playingVideoFile
    if (activeVideoFile != null && fileRef != null) {
        VideoPlayerDialog(
            file = activeVideoFile,
            title = fileRef.fileName,
            preventScreenshots = !allowMediaDownload,
            onDismiss = { playingVideoFile = null },
            onError = { errText ->
                playingVideoFile = null
                viewModel.reportUiError(errText)
            }
        )
    }
}

@Composable
private fun VideoPlayerDialog(
    file: File,
    title: String,
    preventScreenshots: Boolean,
    onDismiss: () -> Unit,
    onError: (String) -> Unit
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        val dialogView = LocalView.current
        DisposableEffect(preventScreenshots) {
            val window = (dialogView.parent as? DialogWindowProvider)?.window
            if (window != null && preventScreenshots) {
                window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            }
            onDispose { }
        }
        Surface(
            color = Color.Black,
            modifier = Modifier.fillMaxSize()
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color(0xFF0F172A))
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Default.Videocam, contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp))
                    Text(
                        text = title,
                        color = Color.White,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Default.Close, contentDescription = "关闭视频播放", tint = Color.White)
                    }
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .background(Color.Black),
                    contentAlignment = Alignment.Center
                ) {
                    AndroidView(
                        modifier = Modifier.fillMaxSize(),
                        factory = { ctx ->
                            val container = FrameLayout(ctx)
                            val videoView = VideoView(ctx).apply {
                                layoutParams = FrameLayout.LayoutParams(
                                    FrameLayout.LayoutParams.MATCH_PARENT,
                                    FrameLayout.LayoutParams.MATCH_PARENT,
                                    Gravity.CENTER
                                )
                                val controller = MediaController(ctx)
                                controller.setAnchorView(this)
                                setMediaController(controller)
                                setOnPreparedListener { mp ->
                                    mp.isLooping = false
                                    start()
                                }
                                setOnErrorListener { _, what, extra ->
                                    onError("视频无法解码播放 (code=$what/$extra)，建议使用常见 MP4/H.264 格式")
                                    true
                                }
                                setVideoPath(file.absolutePath)
                            }
                            container.addView(videoView)
                            container
                        },
                        onRelease = { container ->
                            val vv = container.getChildAt(0) as? VideoView
                            runCatching { vv?.stopPlayback() }
                        }
                    )
                }
            }
        }
    }
}

private fun queryDisplayNameAndSize(context: Context, uri: Uri): Pair<String, Long> {
    var displayName = "shared_file"
    var sizeBytes = -1L
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { cursor ->
        if (cursor.moveToFirst()) {
            val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (nameIdx >= 0) {
                cursor.getString(nameIdx)?.takeIf { it.isNotBlank() }?.let { displayName = it }
            }
            val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
            if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                sizeBytes = cursor.getLong(sizeIdx)
            }
        }
    }
    return displayName to sizeBytes
}

private fun formatFileSizeLabel(bytes: Long): String = when {
    bytes <= 0L -> "未知大小"
    bytes < 1024L -> "${bytes} B"
    bytes < 1024L * 1024L -> "${(bytes / 1024.0).let { "%.1f".format(it) }} KB"
    else -> "${(bytes / (1024.0 * 1024.0)).let { "%.2f".format(it) }} MB"
}

private fun saveDecryptedFileToDownloads(
    context: Context,
    fileName: String,
    mimeType: String,
    sourceFile: File
): Result<String> = runCatching {
    val cleanName = fileName.ifBlank { "hearth_shared_${System.currentTimeMillis()}" }
        .replace(Regex("[\\\\/:*?\"<>|]"), "_")
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, cleanName)
            put(MediaStore.Downloads.MIME_TYPE, HearthProtocol.inferMediaMimeType(cleanName, mimeType))
            put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/HearthChat")
        }
        val resolver = context.contentResolver
        val outUri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: error("无法创建下载目录文件")
        resolver.openOutputStream(outUri)?.use { out ->
            sourceFile.inputStream().use { inp -> inp.copyTo(out, 64 * 1024) }
        } ?: error("写入下载目录失败")
        "Downloads/HearthChat/$cleanName"
    } else {
        val dir = File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "HearthChat").apply {
            mkdirs()
        }
        val target = File(dir, cleanName)
        sourceFile.copyTo(target, overwrite = true)
        target.absolutePath
    }
}

internal fun playAudioFile(context: Context, file: File, onDone: () -> Unit) {
    val finished = java.util.concurrent.atomic.AtomicBoolean(false)
    var player: MediaPlayer? = null
    val cleanupAndNotify: () -> Unit = {
        runCatching { player?.release() }
        player = null
        if (finished.compareAndSet(false, true)) {
            onDone()
        }
    }
    runCatching {
        val mp = MediaPlayer()
        player = mp
        mp.setDataSource(file.absolutePath)
        mp.setOnCompletionListener { cleanupAndNotify() }
        mp.setOnErrorListener { _, _, _ ->
            cleanupAndNotify()
            true
        }
        mp.prepare()
        mp.start()
    }.onFailure {
        cleanupAndNotify()
    }
}

internal fun playAudioBytes(context: Context, bytes: ByteArray, onDone: () -> Unit) {
    val finished = java.util.concurrent.atomic.AtomicBoolean(false)
    var tempFile: File? = null
    var player: MediaPlayer? = null
    val cleanupAndNotify: () -> Unit = {
        runCatching { player?.release() }
        player = null
        runCatching { tempFile?.delete() }
        tempFile = null
        if (finished.compareAndSet(false, true)) {
            onDone()
        }
    }
    runCatching {
        val temp = File.createTempFile("play_", ".audio", context.cacheDir)
        tempFile = temp
        temp.writeBytes(bytes)
        val mp = MediaPlayer()
        player = mp
        mp.setDataSource(temp.absolutePath)
        mp.setOnCompletionListener { cleanupAndNotify() }
        mp.setOnErrorListener { _, _, _ ->
            cleanupAndNotify()
            true
        }
        mp.prepare()
        mp.start()
    }.onFailure {
        cleanupAndNotify()
    }
}
