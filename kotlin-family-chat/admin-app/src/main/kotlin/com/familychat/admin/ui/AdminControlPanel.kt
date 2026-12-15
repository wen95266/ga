package com.familychat.admin.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.familychat.admin.network.TailscaleDevice
import com.familychat.core.service.HearthMemberService
import com.familychat.shared.MemberDto
import com.familychat.shared.RoomDto
import kotlinx.coroutines.launch

internal val AdminNavy = Color(0xFF1E3A5F)
internal val AdminTeal = Color(0xFF0F6E63)
internal val AdminHairline = Color(0xFFE1E5E0)
internal val AdminMuted = Color(0xFF5D6660)

/**
 * Extensible Admin Settings Registry.
 * Add future Admin features directly as entries here and render inside the corresponding section branch.
 */
enum class AdminSettingCategory(val label: String, val icon: ImageVector) {
    DOMAINS_FALLBACK("域名与兜底", Icons.Default.Dns),
    MEMBER_ENROLL_ACL("成员与授权", Icons.Default.Key),
    OVERVIEW_ROLE("主备与同步", Icons.Default.AdminPanelSettings),
    MESH_DEVICES("组网与设备", Icons.Default.Hub)
}

@Composable
fun AdminControlPanel(
    adminViewModel: AdminViewModel,
    snackbarHostState: SnackbarHostState,
    isRemoteMemberSession: Boolean = false,
    isActiveInLocalHost: Boolean = false,
    localHostSavedAccountKey: String = "",
    onLocalAdminInitialized: (String, String) -> Unit = { _, _ -> },
    onSwitchToLocalHost: (String) -> Unit = {},
    onEnterLocalChat: () -> Unit = {},
    onBack: (() -> Unit)? = null
) {
    val state by adminViewModel.uiState.collectAsState()
    val nodeRuntime by HearthMemberService.runtimeState.collectAsState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var activeCategory by remember { mutableStateOf(AdminSettingCategory.DOMAINS_FALLBACK) }

    var tailnetInput by remember(state.tailnet) { mutableStateOf(state.tailnet) }
    var clientIdInput by remember(state.clientId) { mutableStateOf(state.clientId) }
    var clientSecretInput by remember(state.clientSecret) { mutableStateOf(state.clientSecret) }
    var apiKeyInput by remember(state.apiKey) { mutableStateOf(state.apiKey) }
    var controlUrlInput by remember(state.controlUrl) { mutableStateOf(state.controlUrl) }
    var hostTsInput by remember(state.hostTsTarget) { mutableStateOf(state.hostTsTarget) }
    var primaryDomainInput by remember(state.fallbackDomain) { mutableStateOf(state.fallbackDomain) }
    var backupDomainsInput by remember(state.fallbackDomainsList) {
        mutableStateOf(
            state.fallbackDomainsList
                .filterNot { it.equals(state.fallbackDomain, ignoreCase = true) }
                .joinToString("\n")
        )
    }
    var tunnelTokenInput by remember(nodeRuntime.savedTunnelToken) { mutableStateOf(nodeRuntime.savedTunnelToken) }
    var tsJoinKeyInput by remember { mutableStateOf("") }
    var tsHostnameInput by remember { mutableStateOf("hearth-${Build.MODEL.take(6).lowercase().replace(" ", "-")}") }

    var hostAdminAccInput by remember(nodeRuntime.authorizedAdminAccount) {
        mutableStateOf(nodeRuntime.authorizedAdminAccount)
    }
    var hostAdminNameInput by remember { mutableStateOf("家庭管理员") }
    var hostAdminFamilyInput by remember(nodeRuntime.familyName) {
        mutableStateOf(nodeRuntime.familyName)
    }
    var hostAdminPwdInput by remember { mutableStateOf("") }
    var memberPhoneInput by remember { mutableStateOf("") }
    var memberNoteInput by remember { mutableStateOf("") }

    var editingRoom by remember { mutableStateOf<RoomDto?>(null) }
    var editVisibleToAll by remember { mutableStateOf(true) }
    var editVisibleMemberIds by remember { mutableStateOf<List<String>>(emptyList()) }
    var editAiEnabled by remember { mutableStateOf(false) }
    var editAutoCleanDays by remember { mutableIntStateOf(0) }
    var resetPinTarget by remember { mutableStateOf<MemberDto?>(null) }
    var resetPinValue by remember { mutableStateOf("") }
    var confirmClearAllMessages by remember { mutableStateOf(false) }

    var showCreatePrivateRoomDialog by remember { mutableStateOf(false) }
    var newPrivateRoomName by remember { mutableStateOf("") }
    var newPrivateRoomDesc by remember { mutableStateOf("") }
    var newPrivateRoomMemberIds by remember { mutableStateOf<List<String>>(emptyList()) }
    var newPrivateRoomAiEnabled by remember { mutableStateOf(false) }
    var pendingDeletePrivateRoom by remember { mutableStateOf<RoomDto?>(null) }

    var showSyncExportDialog by remember { mutableStateOf(false) }
    var showSyncPasteDialog by remember { mutableStateOf(false) }
    var syncPasteInput by remember { mutableStateOf("") }
    var showOAuthGuideDialog by remember { mutableStateOf(false) }
    var pendingKickDevice by remember { mutableStateOf<TailscaleDevice?>(null) }

    LaunchedEffect(state.error) {
        state.error?.let {
            snackbarHostState.showSnackbar(it)
            adminViewModel.clearError()
        }
    }
    LaunchedEffect(state.notice) {
        state.notice?.let {
            snackbarHostState.showSnackbar(it)
            adminViewModel.clearNotice()
        }
    }
    LaunchedEffect(nodeRuntime.error) {
        nodeRuntime.error?.let {
            snackbarHostState.showSnackbar(it)
            HearthMemberService.serviceInstance?.clearRuntimeError()
        }
    }

    val copyText: (String, String) -> Unit = { label, text ->
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(label, text))
        scope.launch { snackbarHostState.showSnackbar("已复制$label") }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        if (onBack != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color.White)
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回设置", tint = AdminNavy)
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "授权自建网络 · 管理中心",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = AdminNavy
                    )
                    Text(
                        text = if (state.adminRole == "standby") "当前身份：备用主控端" else "当前身份：主用主控端",
                        style = MaterialTheme.typography.labelSmall,
                        color = AdminMuted
                    )
                }
                TextButton(onClick = onBack) {
                    Text("返回设置")
                }
            }
            HorizontalDivider(color = AdminHairline)
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color.White)
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            AdminSettingCategory.entries.forEach { category ->
                FilterChip(
                    selected = activeCategory == category,
                    onClick = { activeCategory = category },
                    leadingIcon = {
                        Icon(category.icon, contentDescription = null, modifier = Modifier.size(16.dp))
                    },
                    label = { Text(category.label, maxLines = 1) }
                )
            }
        }
        HorizontalDivider(color = AdminHairline)

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            state.newJoinedAlert?.let { alert ->
                Surface(
                    color = Color(0xFFECFDF5),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, Color(0xFFA7F3D0)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Default.NotificationsActive, contentDescription = null, tint = AdminTeal)
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = alert,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = Color(0xFF065F46),
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = { adminViewModel.acknowledgeNewMemberAlert() }) {
                            Text("知道了")
                        }
                    }
                }
            }

            when (activeCategory) {
                AdminSettingCategory.DOMAINS_FALLBACK -> AdminDomainSettingsSection(
                    state = state,
                    nodeRuntime = nodeRuntime,
                    primaryDomainInput = primaryDomainInput,
                    onPrimaryDomainChange = { primaryDomainInput = it },
                    backupDomainsInput = backupDomainsInput,
                    onBackupDomainsChange = { backupDomainsInput = it },
                    tunnelTokenInput = tunnelTokenInput,
                    onTunnelTokenChange = { tunnelTokenInput = it },
                    adminViewModel = adminViewModel,
                    copyText = copyText
                )

                AdminSettingCategory.MEMBER_ENROLL_ACL -> AdminMemberControlSection(
                    state = state,
                    nodeRuntime = nodeRuntime,
                    tailnetInput = tailnetInput,
                    onTailnetChange = { tailnetInput = it },
                    clientIdInput = clientIdInput,
                    onClientIdChange = { clientIdInput = it },
                    clientSecretInput = clientSecretInput,
                    onClientSecretChange = { clientSecretInput = it },
                    apiKeyInput = apiKeyInput,
                    onApiKeyChange = { apiKeyInput = it },
                    controlUrlInput = controlUrlInput,
                    onControlUrlChange = { controlUrlInput = it },
                    hostTsInput = hostTsInput,
                    onHostTsChange = { hostTsInput = it },
                    primaryDomainInput = primaryDomainInput,
                    hostAdminAccInput = hostAdminAccInput,
                    onHostAdminAccChange = { hostAdminAccInput = it },
                    hostAdminNameInput = hostAdminNameInput,
                    onHostAdminNameChange = { hostAdminNameInput = it },
                    hostAdminFamilyInput = hostAdminFamilyInput,
                    onHostAdminFamilyChange = { hostAdminFamilyInput = it },
                    hostAdminPwdInput = hostAdminPwdInput,
                    onHostAdminPwdChange = { hostAdminPwdInput = it },
                    memberPhoneInput = memberPhoneInput,
                    onMemberPhoneChange = { memberPhoneInput = it },
                    memberNoteInput = memberNoteInput,
                    onMemberNoteChange = { memberNoteInput = it },
                    adminViewModel = adminViewModel,
                    copyText = copyText,
                    onShowOAuthGuide = { showOAuthGuideDialog = true },
                    onEditRoom = { room ->
                        editingRoom = room
                        editVisibleToAll = if (room.isPrivate) false else room.visibleToAll
                        editVisibleMemberIds = room.visibleMemberIds
                        editAiEnabled = room.aiEnabled
                        editAutoCleanDays = state.roomAutoCleanDays[room.id] ?: 0
                    },
                    onCreatePrivateRoom = {
                        newPrivateRoomName = ""
                        newPrivateRoomDesc = ""
                        newPrivateRoomMemberIds = state.localMembers.filter { it.isAdmin }.map { it.id }
                        newPrivateRoomAiEnabled = false
                        showCreatePrivateRoomDialog = true
                    },
                    onDeletePrivateRoom = { pendingDeletePrivateRoom = it },
                    onResetMemberPin = {
                        resetPinTarget = it
                        resetPinValue = ""
                    },
                    onConfirmClearAllMessages = { confirmClearAllMessages = true },
                    isRemoteMemberSession = isRemoteMemberSession,
                    isActiveInLocalHost = isActiveInLocalHost,
                    localHostSavedAccountKey = localHostSavedAccountKey,
                    onLocalAdminInitialized = onLocalAdminInitialized,
                    onSwitchToLocalHost = onSwitchToLocalHost,
                    onEnterLocalChat = onEnterLocalChat
                )

                AdminSettingCategory.OVERVIEW_ROLE -> AdminHaRoleSection(
                    state = state,
                    nodeRuntime = nodeRuntime,
                    adminViewModel = adminViewModel,
                    onShowSyncExport = { showSyncExportDialog = true },
                    onShowSyncPaste = { showSyncPasteDialog = true }
                )

                AdminSettingCategory.MESH_DEVICES -> AdminMeshDevicesSection(
                    state = state,
                    nodeRuntime = nodeRuntime,
                    tsJoinKeyInput = tsJoinKeyInput,
                    onTsJoinKeyChange = { tsJoinKeyInput = it },
                    tsHostnameInput = tsHostnameInput,
                    onTsHostnameChange = { tsHostnameInput = it },
                    tailnetInput = tailnetInput,
                    clientIdInput = clientIdInput,
                    clientSecretInput = clientSecretInput,
                    apiKeyInput = apiKeyInput,
                    controlUrlInput = controlUrlInput,
                    hostTsInput = hostTsInput,
                    primaryDomainInput = primaryDomainInput,
                    adminViewModel = adminViewModel,
                    onRequestKickDevice = { pendingKickDevice = it }
                )
            }
        }
    }

    if (showSyncExportDialog) {
        val payload = remember(
            state.tailnet,
            state.clientId,
            state.clientSecret,
            state.apiKey,
            state.controlUrl,
            state.hostTsTarget,
            state.fallbackDomain,
            state.fallbackDomainsList,
            state.haSyncSecret,
            nodeRuntime.boundFamilyId,
            nodeRuntime.familyName,
            nodeRuntime.savedTunnelToken
        ) {
            adminViewModel.buildAdminSyncPayload()
        }
        AlertDialog(
            onDismissRequest = { showSyncExportDialog = false },
            title = { Text("主备管理端同步凭据 (HCA1)") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        "在另一台手机的「HearthChat 管理端」粘贴下方 HCA1 同步码即可同步所有管理设置与多域名兜底配置。",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Surface(
                        color = Color(0xFFF3F6F4),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = payload,
                            fontFamily = FontFamily.Monospace,
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 4,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                    OutlinedButton(onClick = { copyText("HCA1 主备同步码", payload) }) {
                        Icon(Icons.Default.Sync, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("复制 HCA1 同步码")
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showSyncExportDialog = false }) { Text("关闭") }
            }
        )
    }

    pendingKickDevice?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingKickDevice = null },
            title = { Text("确认强制踢出该节点？") },
            text = {
                Text("确定永久移除「${target.hostname.ifBlank { target.name }} (${target.primaryIp})」吗？移除后该设备即刻断开家庭网络。")
            },
            confirmButton = {
                Button(
                    onClick = {
                        adminViewModel.kickDevice(target)
                        pendingKickDevice = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFB91C1C))
                ) {
                    Text("确认踢出")
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingKickDevice = null }) { Text("取消") }
            }
        )
    }

    if (showSyncPasteDialog) {
        AlertDialog(
            onDismissRequest = { showSyncPasteDialog = false },
            title = { Text("粘贴主备管理端同步码 (HCA1)") },
            text = {
                OutlinedTextField(
                    value = syncPasteInput,
                    onValueChange = { syncPasteInput = it },
                    label = { Text("粘贴 HCA1:... 同步码") },
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        adminViewModel.importAdminSyncPayload(syncPasteInput, switchToStandby = true)
                        syncPasteInput = ""
                        showSyncPasteDialog = false
                    },
                    enabled = syncPasteInput.isNotBlank()
                ) {
                    Text("导入并设为备用端")
                }
            },
            dismissButton = {
                TextButton(onClick = { showSyncPasteDialog = false }) { Text("取消") }
            }
        )
    }

    if (showOAuthGuideDialog) {
        AlertDialog(
            onDismissRequest = { showOAuthGuideDialog = false },
            title = { Text("Tailscale OAuth Client 配置教程") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        "1. 先配 ACL 底座（Access controls）\n在 Tailscale 控制台提前定义 tag:hearth-admin 和 tag:hearth-member 的 tagOwners（或先用 API Key 点「下发 ACL」自动写入）。",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Text(
                        "2. 创建 OAuth Client（Settings → OAuth clients）\n• Scopes 勾选：auth_keys (Write)、devices (Read/Write)、policy_file (Read/Write)\n• Tags 必填：绑定 tag:hearth-admin\n• 保存后立刻复制 Client ID 和 Client Secret 填入管理端。",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Text(
                        "3. 接入管理端并签发 HC2:\n• 到「组网与设备」直接点「OAuth 一键接入」或填入带 tag:hearth-admin 的 AuthKey；\n• 入网后即可签发纯 tsnet 的 HC2: 码（无需先配置域名），日后配好隧道域名会自动经 tsnet 推给成员。",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { showOAuthGuideDialog = false }) { Text("知道了") }
            }
        )
    }

    editingRoom?.let { targetRoom ->
        val selectableMembers = if (targetRoom.isPrivate) {
            state.localMembers
        } else {
            state.localMembers.filter { !it.isAdmin }
        }
        AlertDialog(
            onDismissRequest = { editingRoom = null },
            title = { Text("配置「${targetRoom.name}」频道") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (targetRoom.isPrivate) {
                        Surface(
                            color = Color(0xFFEEF2FF),
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "私密频道聊天记录仅保存在主管理端。取消勾选成员仅将其移出频道并隐藏标签，不会清理该成员在私密频道中的历史消息。",
                                style = MaterialTheme.typography.labelSmall,
                                color = AdminNavy,
                                modifier = Modifier.padding(8.dp)
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("允许该频道调用 AI 模型", modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                        Switch(checked = editAiEnabled, onCheckedChange = { editAiEnabled = it })
                    }
                    Text("可见成员权限", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                    if (!targetRoom.isPrivate) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(
                                selected = editVisibleToAll,
                                onClick = { editVisibleToAll = true },
                                label = { Text("全体可见") }
                            )
                            FilterChip(
                                selected = !editVisibleToAll,
                                onClick = { editVisibleToAll = false },
                                label = { Text("指定成员") }
                            )
                        }
                    }
                    if (!editVisibleToAll || targetRoom.isPrivate) {
                        if (selectableMembers.isEmpty()) {
                            Text("暂无可选成员。", style = MaterialTheme.typography.labelSmall, color = AdminMuted)
                        } else {
                            selectableMembers.forEach { member ->
                                val checked = member.id in editVisibleMemberIds
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Checkbox(
                                        checked = checked,
                                        onCheckedChange = { isChecked ->
                                            editVisibleMemberIds = if (isChecked) {
                                                editVisibleMemberIds + member.id
                                            } else {
                                                editVisibleMemberIds.filterNot { it == member.id }
                                            }
                                        }
                                    )
                                    Text(
                                        text = member.displayName + if (member.isAdmin) "（管理员）" else "",
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                }
                            }
                        }
                    }
                    if (targetRoom.isPrivate) {
                        Text("自动清理历史消息周期", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            listOf(0 to "永久", 1 to "1天", 3 to "3天", 7 to "7天", 30 to "30天").forEach { (d, label) ->
                                FilterChip(
                                    selected = editAutoCleanDays == d,
                                    onClick = { editAutoCleanDays = d },
                                    label = { Text(label) }
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val effectiveVisibleToAll = if (targetRoom.isPrivate) false else editVisibleToAll
                        adminViewModel.updateRoomConfig(
                            roomId = targetRoom.id,
                            visibleToAll = effectiveVisibleToAll,
                            visibleMemberIds = if (effectiveVisibleToAll) emptyList() else editVisibleMemberIds,
                            aiEnabled = editAiEnabled
                        )
                        if (targetRoom.isPrivate) {
                            adminViewModel.setRoomAutoCleanDays(targetRoom.id, editAutoCleanDays)
                        }
                        editingRoom = null
                    }
                ) {
                    Text("保存配置")
                }
            },
            dismissButton = {
                TextButton(onClick = { editingRoom = null }) { Text("取消") }
            }
        )
    }

    if (showCreatePrivateRoomDialog) {
        AlertDialog(
            onDismissRequest = { showCreatePrivateRoomDialog = false },
            title = { Text("创建私密频道") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        "仅勾选成员可看到该频道标签，消息仅存储于主管理端（禁止成员下载，且移出成员不删历史）。",
                        style = MaterialTheme.typography.labelSmall,
                        color = AdminMuted
                    )
                    OutlinedTextField(
                        value = newPrivateRoomName,
                        onValueChange = { newPrivateRoomName = it },
                        label = { Text("私密频道名称") },
                        placeholder = { Text("例如：家庭财务 / 长辈私聊") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = newPrivateRoomDesc,
                        onValueChange = { newPrivateRoomDesc = it },
                        label = { Text("频道说明（可选）") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("允许该频道调用 AI 模型", modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                        Switch(checked = newPrivateRoomAiEnabled, onCheckedChange = { newPrivateRoomAiEnabled = it })
                    }
                    Text("授权进入的成员", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                    if (state.localMembers.isEmpty()) {
                        Text("当前暂无已注册成员，可创建后在配置中添加。", style = MaterialTheme.typography.labelSmall, color = AdminMuted)
                    } else {
                        state.localMembers.forEach { member ->
                            val checked = member.id in newPrivateRoomMemberIds
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(
                                    checked = checked,
                                    onCheckedChange = { isChecked ->
                                        newPrivateRoomMemberIds = if (isChecked) {
                                            newPrivateRoomMemberIds + member.id
                                        } else {
                                            newPrivateRoomMemberIds.filterNot { it == member.id }
                                        }
                                    }
                                )
                                Text(
                                    text = member.displayName + if (member.isAdmin) "（管理员）" else "",
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        adminViewModel.createPrivateRoom(
                            name = newPrivateRoomName,
                            description = newPrivateRoomDesc,
                            visibleMemberIds = newPrivateRoomMemberIds,
                            aiEnabled = newPrivateRoomAiEnabled
                        )
                        showCreatePrivateRoomDialog = false
                    },
                    enabled = newPrivateRoomName.trim().isNotEmpty()
                ) {
                    Text("立即创建")
                }
            },
            dismissButton = {
                TextButton(onClick = { showCreatePrivateRoomDialog = false }) { Text("取消") }
            }
        )
    }

    pendingDeletePrivateRoom?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingDeletePrivateRoom = null },
            title = { Text("删除私密频道「${target.name}」？") },
            text = { Text("删除后将关闭该私密频道，并清理管理端保存的该频道聊天记录。") },
            confirmButton = {
                Button(
                    onClick = {
                        adminViewModel.deletePrivateRoom(target.id)
                        pendingDeletePrivateRoom = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFB91C1C))
                ) {
                    Text("确认删除")
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeletePrivateRoom = null }) { Text("取消") }
            }
        )
    }

    resetPinTarget?.let { member ->
        AlertDialog(
            onDismissRequest = { resetPinTarget = null },
            title = { Text("重置「${member.displayName}」的登录密码") },
            text = {
                OutlinedTextField(
                    value = resetPinValue,
                    onValueChange = { resetPinValue = it },
                    label = { Text("新密码（至少 4 位）") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        adminViewModel.resetMemberPin(member.id, resetPinValue)
                        resetPinTarget = null
                    },
                    enabled = resetPinValue.length >= 4
                ) {
                    Text("确认重置")
                }
            },
            dismissButton = {
                TextButton(onClick = { resetPinTarget = null }) { Text("取消") }
            }
        )
    }

    if (confirmClearAllMessages) {
        AlertDialog(
            onDismissRequest = { confirmClearAllMessages = false },
            title = { Text("清空全部频道聊天记录？") },
            text = { Text("将清除本节点下所有频道的消息与媒体缓存（账号与成员口令保留）。") },
            confirmButton = {
                Button(
                    onClick = {
                        adminViewModel.clearAllMessages()
                        confirmClearAllMessages = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFB91C1C))
                ) {
                    Text("全部清空")
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmClearAllMessages = false }) { Text("取消") }
            }
        )
    }
}
