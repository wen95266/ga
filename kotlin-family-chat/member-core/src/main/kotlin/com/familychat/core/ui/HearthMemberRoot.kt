package com.familychat.core.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import com.familychat.core.call.WebRtcCallOverlay
import kotlinx.coroutines.launch

@Composable
fun HearthMemberRoot(
    appTitle: String = "HearthChat",
    viewModel: MemberNodeViewModel = viewModel(),
    adminAuthorized: Boolean = false,
    adminUnlockLoading: Boolean = false,
    adminUnlockError: String? = null,
    onVerifyAdminOtp: (String) -> Unit = {},
    onClearAdminOtpError: () -> Unit = {},
    adminConsoleContent: (@Composable (SnackbarHostState, () -> Unit, () -> Unit) -> Unit)? = null
) {
    val uiState by viewModel.uiState.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }
    val adminSnackbarHostState = remember { SnackbarHostState() }
    var activeTab by remember { mutableStateOf(MemberTab.CHAT) }
    var showAdminConsole by remember { mutableStateOf(false) }
    var showAdminOtpDialog by remember { mutableStateOf(false) }
    var waitingOtpOpen by remember { mutableStateOf(false) }
    var otpPasscodeInput by remember { mutableStateOf("") }
    var showAdminPinDialog by remember { mutableStateOf(false) }
    var adminPinInput by remember { mutableStateOf("") }
    var showNetworkSwitcherDialog by remember { mutableStateOf(false) }

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var pendingCallMediaAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    val mediaPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val action = pendingCallMediaAction
        pendingCallMediaAction = null
        val micGranted = grants[Manifest.permission.RECORD_AUDIO] == true ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val camGranted = grants[Manifest.permission.CAMERA] == true ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        if (grants.values.all { it }) {
            action?.invoke()
        } else if (micGranted) {
            action?.invoke()
            if (!camGranted) {
                scope.launch {
                    snackbarHostState.showSnackbar("未授予摄像头权限，已切换为仅接收对方画面 + 语音模式")
                }
            }
        } else {
            action?.invoke()
            scope.launch {
                snackbarHostState.showSnackbar("未授予麦克风/摄像头权限，当前仅可观看对方画面（无本地采集）")
            }
        }
    }
    val requestCallMediaPermissions: (Boolean, () -> Unit) -> Unit = { needsCamera, onGranted ->
        val required = if (needsCamera) {
            arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.CAMERA)
        } else {
            arrayOf(Manifest.permission.RECORD_AUDIO)
        }
        val allGranted = required.all { perm ->
            ContextCompat.checkSelfPermission(context, perm) == PackageManager.PERMISSION_GRANTED
        }
        if (allGranted) {
            onGranted()
        } else {
            pendingCallMediaAction = onGranted
            mediaPermLauncher.launch(required)
        }
    }

    LaunchedEffect(uiState.error) {
        uiState.error?.let { msg ->
            if (showAdminConsole) {
                adminSnackbarHostState.showSnackbar(msg)
            } else {
                snackbarHostState.showSnackbar(msg)
            }
            viewModel.clearError()
        }
    }
    LaunchedEffect(uiState.notice) {
        uiState.notice?.let { msg ->
            if (showAdminConsole) {
                adminSnackbarHostState.showSnackbar(msg)
            } else {
                snackbarHostState.showSnackbar(msg)
            }
            viewModel.clearNotice()
        }
    }
    LaunchedEffect(adminAuthorized) {
        if (adminAuthorized && waitingOtpOpen) {
            waitingOtpOpen = false
            showAdminOtpDialog = false
            otpPasscodeInput = ""
            showAdminConsole = true
        }
    }

    val isLockedOut = uiState.currentUser != null && uiState.token.isNotBlank() && uiState.appLocked
    val openSelfHostedNetwork: () -> Unit = {
        when {
            adminConsoleContent == null -> Unit
            !adminAuthorized -> {
                onClearAdminOtpError()
                otpPasscodeInput = ""
                showAdminOtpDialog = true
            }
            uiState.hasAppLock -> {
                adminPinInput = ""
                showAdminPinDialog = true
            }
            else -> showAdminConsole = true
        }
    }

    MaterialTheme(colorScheme = HearthLightColors) {
        Box(modifier = Modifier.fillMaxSize()) {
            Scaffold(
                containerColor = PaperBg,
                snackbarHost = { SnackbarHost(snackbarHostState) },
                topBar = {
                    Surface(color = Color.White) {
                        Column {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(8.dp)
                                        .clip(CircleShape)
                                        .background(
                                            when {
                                                uiState.wsConnected -> BrandTeal
                                                uiState.p2pRelayActive || uiState.p2pPeerCount > 0 -> Color(0xFFD97706)
                                                else -> Color(0xFF94A3B8)
                                            }
                                        )
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = uiState.serverInfo?.familyName?.ifBlank { appTitle } ?: appTitle,
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = buildString {
                                            append(uiState.activeTransportLabel)
                                            if (uiState.p2pPendingCount > 0) {
                                                append(" · 待回传 ${uiState.p2pPendingCount} 条")
                                            }
                                            if (adminAuthorized && uiState.fallbackDomains.isNotEmpty()) {
                                                append(" · 已备 ${uiState.fallbackDomains.size} 域名")
                                            }
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MutedInk,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                if (uiState.currentUser != null) {
                                    Text(
                                        text = uiState.currentUser!!.displayName,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = BrandTeal,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1
                                    )
                                }
                                if (uiState.savedAccounts.size > 1 && !isLockedOut) {
                                    Spacer(modifier = Modifier.width(4.dp))
                                    TextButton(onClick = { showNetworkSwitcherDialog = true }) {
                                        Icon(
                                            Icons.Default.SwapHoriz,
                                            contentDescription = "切换网络",
                                            tint = BrandTeal,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Spacer(modifier = Modifier.width(3.dp))
                                        Text("切换网络", color = BrandTeal)
                                    }
                                }
                            }
                            HorizontalDivider(color = Hairline)
                        }
                    }
                },
                bottomBar = {
                    if (!isLockedOut) {
                        Surface(color = Color.White) {
                            Column {
                                HorizontalDivider(color = Hairline)
                                NavigationBar(containerColor = Color.White, tonalElevation = 0.dp) {
                                    MemberTab.entries.forEach { tab ->
                                        NavigationBarItem(
                                            selected = activeTab == tab,
                                            onClick = { activeTab = tab },
                                            icon = { Icon(tab.icon, contentDescription = tab.label) },
                                            label = { Text(tab.label, maxLines = 1) }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            ) { innerPadding ->
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                ) {
                    if (isLockedOut) {
                        AppLockUnlockPane(
                            uiState = uiState,
                            viewModel = viewModel
                        )
                    } else {
                        when (activeTab) {
                            MemberTab.CHAT -> ChatWorkspacePane(
                                uiState = uiState,
                                viewModel = viewModel,
                                adminAuthorized = adminAuthorized,
                                onOpenSettings = { activeTab = MemberTab.PROFILE }
                            )
                            MemberTab.CONTACTS -> ContactsAndVideoPane(
                                uiState = uiState,
                                viewModel = viewModel,
                                context = context,
                                onRequestCallPermissions = requestCallMediaPermissions,
                                onOpenChatTab = { activeTab = MemberTab.CHAT }
                            )
                            MemberTab.AI_STUDIO -> MultimodalAiStudioPane(
                                uiState = uiState,
                                viewModel = viewModel,
                                context = context
                            )
                            MemberTab.PROFILE -> ProfileAndDomainPane(
                                uiState = uiState,
                                viewModel = viewModel,
                                adminAuthorized = adminAuthorized,
                                hasAdminConsoleEntry = adminConsoleContent != null,
                                onOpenSelfHostedNetwork = openSelfHostedNetwork
                            )
                        }
                    }
                }
            }

            if (showAdminConsole && adminAuthorized && adminConsoleContent != null && !isLockedOut) {
                BackHandler { showAdminConsole = false }
                Scaffold(
                    containerColor = PaperBg,
                    snackbarHost = { SnackbarHost(adminSnackbarHostState) }
                ) { adminInnerPadding ->
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(adminInnerPadding)
                    ) {
                        adminConsoleContent(
                            adminSnackbarHostState,
                            { showAdminConsole = false },
                            {
                                showAdminConsole = false
                                activeTab = MemberTab.CHAT
                            }
                        )
                    }
                }
            }

            // Full-screen 1-to-1 WebRTC Video / Voice Call Overlay
            uiState.activeCall?.let { activeCall ->
                WebRtcCallOverlay(
                    call = activeCall,
                    signalEvents = viewModel.callSignals,
                    onAcceptIncoming = {
                        requestCallMediaPermissions(activeCall.mediaType == "video") {
                            viewModel.acceptIncomingCall()
                        }
                    },
                    onCallStageReady = { callId -> viewModel.flushPendingIncomingSignals(callId) },
                    onHangup = { viewModel.hangupCall() },
                    onSendAcceptReady = { callId, targetId -> viewModel.sendCallAcceptReady(callId, targetId) },
                    onSendOffer = { callId, targetId, sdp -> viewModel.sendCallOffer(callId, targetId, sdp) },
                    onSendAnswer = { callId, targetId, sdp -> viewModel.sendCallAnswer(callId, targetId, sdp) },
                    onSendIce = { callId, targetId, ice -> viewModel.sendCallIce(callId, targetId, ice) },
                    onSendMediaFrame = { callId, targetId, kind, payload -> viewModel.sendCallMediaFrame(callId, targetId, kind, payload) }
                )
            }
        }
    }

    if (showAdminOtpDialog) {
        AlertDialog(
            onDismissRequest = {
                if (!adminUnlockLoading) {
                    waitingOtpOpen = false
                    showAdminOtpDialog = false
                }
            },
            icon = { Icon(Icons.Default.Lock, contentDescription = null, tint = BrandTeal) },
            title = { Text("授权开启自建网络") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "请输入管理员一次性授权口令码以解锁本机家庭主节点与自建网络管理功能。普通成员加入他人家庭无需解锁此项。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MutedInk
                    )
                    OutlinedTextField(
                        value = otpPasscodeInput,
                        onValueChange = { otpPasscodeInput = it },
                        label = { Text("管理端一次性授权口令码") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (!adminUnlockError.isNullOrBlank()) {
                        Text(
                            text = adminUnlockError,
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFFB91C1C)
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        waitingOtpOpen = true
                        onVerifyAdminOtp(otpPasscodeInput)
                    },
                    enabled = !adminUnlockLoading && otpPasscodeInput.isNotBlank()
                ) {
                    if (adminUnlockLoading) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            color = Color.White,
                            strokeWidth = 2.dp
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                    }
                    Text("验证并进入")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        waitingOtpOpen = false
                        showAdminOtpDialog = false
                    },
                    enabled = !adminUnlockLoading
                ) {
                    Text("取消")
                }
            }
        )
    }

    if (showAdminPinDialog) {
        AlertDialog(
            onDismissRequest = { showAdminPinDialog = false },
            icon = { Icon(Icons.Default.Lock, contentDescription = null, tint = BrandTeal) },
            title = { Text("验证本机应用锁") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "已开启本机应用锁，进入「自建网络管理中心」前请验证应用锁密码。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MutedInk
                    )
                    OutlinedTextField(
                        value = adminPinInput,
                        onValueChange = { adminPinInput = it },
                        label = { Text("本机应用锁密码") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val pin = adminPinInput
                        adminPinInput = ""
                        viewModel.verifyAppLockPinForAction(pin) {
                            showAdminPinDialog = false
                            showAdminConsole = true
                        }
                    },
                    enabled = adminPinInput.length >= 4
                ) {
                    Text("确认进入")
                }
            },
            dismissButton = {
                TextButton(onClick = { showAdminPinDialog = false }) { Text("取消") }
            }
        )
    }

    if (showNetworkSwitcherDialog) {
        AlertDialog(
            onDismissRequest = { showNetworkSwitcherDialog = false },
            icon = { Icon(Icons.Default.SwapHoriz, contentDescription = null, tint = BrandTeal) },
            title = { Text("切换网络圈 / 账号") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "选择要进入的自建网络或已加入网络：",
                        style = MaterialTheme.typography.bodySmall,
                        color = MutedInk
                    )
                    uiState.savedAccounts.forEach { acc ->
                        val isCurrent = acc.accountKey == uiState.activeAccountKey && uiState.token.isNotBlank()
                        val isHostAcc = acc.isLocalHost || acc.isAdmin
                        Surface(
                            color = if (isCurrent) Color(0xFFECFDF5) else Color(0xFFF8FAF9),
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, if (isCurrent) Color(0xFFA7F3D0) else Hairline),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(enabled = !isCurrent && !uiState.loading) {
                                    showNetworkSwitcherDialog = false
                                    viewModel.switchAccount(acc.accountKey)
                                }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = acc.familyName.ifBlank { acc.expectedFamilyId.ifBlank { "HearthChat 网络" } },
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "${if (isHostAcc) "我自建 · 管理员" else "已加入 · 成员"} · ${acc.displayName.ifBlank { acc.authorizedAccount }}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MutedInk
                                    )
                                }
                                Text(
                                    text = if (isCurrent) "当前" else "切换",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = BrandTeal
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showNetworkSwitcherDialog = false }) { Text("关闭") }
            }
        )
    }
}
