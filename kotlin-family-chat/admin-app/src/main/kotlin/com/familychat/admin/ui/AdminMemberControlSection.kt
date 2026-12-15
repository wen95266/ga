package com.familychat.admin.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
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
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.familychat.core.service.MemberRuntimeState
import com.familychat.shared.HearthProtocol
import com.familychat.shared.MemberDto
import com.familychat.shared.RoomDto

@Composable
internal fun AdminMemberControlSection(
    state: AdminControlUiState,
    nodeRuntime: MemberRuntimeState,
    tailnetInput: String,
    onTailnetChange: (String) -> Unit,
    clientIdInput: String,
    onClientIdChange: (String) -> Unit,
    clientSecretInput: String,
    onClientSecretChange: (String) -> Unit,
    apiKeyInput: String,
    onApiKeyChange: (String) -> Unit,
    controlUrlInput: String,
    onControlUrlChange: (String) -> Unit,
    hostTsInput: String,
    onHostTsChange: (String) -> Unit,
    primaryDomainInput: String,
    hostAdminAccInput: String,
    onHostAdminAccChange: (String) -> Unit,
    hostAdminNameInput: String,
    onHostAdminNameChange: (String) -> Unit,
    hostAdminFamilyInput: String,
    onHostAdminFamilyChange: (String) -> Unit,
    hostAdminPwdInput: String,
    onHostAdminPwdChange: (String) -> Unit,
    memberPhoneInput: String,
    onMemberPhoneChange: (String) -> Unit,
    memberNoteInput: String,
    onMemberNoteChange: (String) -> Unit,
    adminViewModel: AdminViewModel,
    copyText: (String, String) -> Unit,
    onShowOAuthGuide: () -> Unit,
    onEditRoom: (RoomDto) -> Unit,
    onCreatePrivateRoom: () -> Unit,
    onDeletePrivateRoom: (RoomDto) -> Unit,
    onResetMemberPin: (MemberDto) -> Unit,
    onConfirmClearAllMessages: () -> Unit,
    isRemoteMemberSession: Boolean = false,
    isActiveInLocalHost: Boolean = false,
    localHostSavedAccountKey: String = "",
    onLocalAdminInitialized: (String, String) -> Unit = { _, _ -> },
    onSwitchToLocalHost: (String) -> Unit = {},
    onEnterLocalChat: () -> Unit = {}
) {
    var expiryHours by remember { mutableIntStateOf(24) }

    Card(
        colors = CardDefaults.cardColors(containerColor = Color.White),
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, AdminHairline)
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Key, contentDescription = null, tint = AdminTeal)
                Spacer(modifier = Modifier.width(8.dp))
                Text("签发一次性成员入网码 (HC2)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            }
            Text(
                "通过 Tailscale OAuth 自动签发单次成员入网授权码（tag:hearth-member，不含隧道域名）。家庭成员安装 HearthChat 后在「设置 → 加入家庭网络」粘贴此码即可直接加入，无需口令码或账号密码；后续配置域名后会自动经 tsnet 后台下发兜底。",
                style = MaterialTheme.typography.bodySmall,
                color = AdminMuted
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(1 to "1小时", 24 to "24小时", 168 to "7天").forEach { (h, label) ->
                    FilterChip(
                        selected = expiryHours == h,
                        onClick = { expiryHours = h },
                        label = { Text(label) }
                    )
                }
            }
            val hasInputCredentials = apiKeyInput.isNotBlank() ||
                (clientIdInput.isNotBlank() && clientSecretInput.isNotBlank())
            Button(
                onClick = {
                    if (hasInputCredentials && (
                            tailnetInput != state.tailnet ||
                                clientIdInput != state.clientId ||
                                clientSecretInput != state.clientSecret ||
                                apiKeyInput != state.apiKey ||
                                controlUrlInput != state.controlUrl ||
                                hostTsInput != state.hostTsTarget
                            )
                    ) {
                        adminViewModel.saveTailscaleCredentials(
                            tailnet = tailnetInput,
                            clientId = clientIdInput,
                            clientSecret = clientSecretInput,
                            apiKey = apiKeyInput,
                            controlUrl = controlUrlInput,
                            hostTsTarget = hostTsInput,
                            fallbackDomain = primaryDomainInput
                        )
                    }
                    adminViewModel.mintSingleUseEnrollCode(expiryHours)
                },
                enabled = !state.loading,
                modifier = Modifier.fillMaxWidth()
            ) {
                if (state.loading) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), color = Color.White, strokeWidth = 2.dp)
                    Spacer(modifier = Modifier.width(8.dp))
                }
                Text("签发单次 tsnet 入网码")
            }

            if (state.lastMintedEnrollCode.isNotBlank()) {
                HorizontalDivider(color = AdminHairline)
                Text(
                    text = "签发节点：${state.lastMintedIssuerRole} · ${state.lastMintedExpiresAt}",
                    style = MaterialTheme.typography.labelMedium,
                    color = AdminTeal,
                    fontWeight = FontWeight.SemiBold
                )
                Surface(
                    color = Color(0xFFF3F6F4),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = state.lastMintedEnrollCode,
                            fontFamily = FontFamily.Monospace,
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(onClick = { copyText("HC2 一次性授权码", state.lastMintedEnrollCode) }) {
                            Icon(Icons.Default.ContentCopy, contentDescription = "复制授权码")
                        }
                    }
                }
            }
        }
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = Color.White),
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, AdminHairline)
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Default.Security, contentDescription = null, tint = AdminTeal)
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    "Tailscale ACL 与授权 API 凭据",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = onShowOAuthGuide) {
                    Text("配置教程")
                }
            }
            OutlinedTextField(
                value = tailnetInput,
                onValueChange = onTailnetChange,
                label = { Text("Tailnet 名称（默认 -）") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = clientIdInput,
                onValueChange = onClientIdChange,
                label = { Text("OAuth Client ID") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = clientSecretInput,
                onValueChange = onClientSecretChange,
                label = { Text("OAuth Client Secret") },
                visualTransformation = PasswordVisualTransformation(),
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = apiKeyInput,
                onValueChange = onApiKeyChange,
                label = { Text("或直接填写 Tailscale API Key") },
                visualTransformation = PasswordVisualTransformation(),
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = hostTsInput,
                onValueChange = onHostTsChange,
                label = { Text("聊天主机 tsnet 地址（可选）") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = controlUrlInput,
                onValueChange = onControlUrlChange,
                label = { Text("自建 Headscale Control URL（官方留空）") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = {
                        adminViewModel.saveTailscaleCredentials(
                            tailnet = tailnetInput,
                            clientId = clientIdInput,
                            clientSecret = clientSecretInput,
                            apiKey = apiKeyInput,
                            controlUrl = controlUrlInput,
                            hostTsTarget = hostTsInput,
                            fallbackDomain = primaryDomainInput
                        )
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Text("保存凭据")
                }
                OutlinedButton(
                    onClick = {
                        if (apiKeyInput.isNotBlank() || (clientIdInput.isNotBlank() && clientSecretInput.isNotBlank())) {
                            adminViewModel.saveTailscaleCredentials(
                                tailnet = tailnetInput,
                                clientId = clientIdInput,
                                clientSecret = clientSecretInput,
                                apiKey = apiKeyInput,
                                controlUrl = controlUrlInput,
                                hostTsTarget = hostTsInput,
                                fallbackDomain = primaryDomainInput
                            )
                        }
                        adminViewModel.pushAclPolicy()
                    },
                    enabled = !state.loading,
                    modifier = Modifier.weight(1f)
                ) {
                    Text(if (state.aclPushed) "ACL 已下发" else "下发 ACL")
                }
            }
        }
    }

    // Sole Local Admin Host Account Card (locked once initialized to prevent a 2nd admin account)
    Card(
        colors = CardDefaults.cardColors(containerColor = Color.White),
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, AdminHairline)
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Default.Lock, contentDescription = null, tint = AdminTeal)
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    "本机唯一主管理员账号",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = { adminViewModel.refreshLocalGovernance() }) {
                    Icon(Icons.Default.Refresh, contentDescription = "刷新本机治理数据")
                }
            }
            if (nodeRuntime.authorizedAdminAccount.isNotBlank()) {
                Surface(
                    color = Color(0xFFECFDF5),
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, Color(0xFFA7F3D0)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = "已锁定本机自建网络唯一主账号：${nodeRuntime.authorizedAdminAccount}",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = AdminTeal
                        )
                        Text(
                            text = "自建网络空间：${nodeRuntime.familyName.ifBlank { "我的自建网络" }} · 若您同时加入了亲友的网络圈，可在设置「切换网络圈」随时切换。",
                            style = MaterialTheme.typography.labelSmall,
                            color = AdminMuted
                        )
                        if (!isActiveInLocalHost) {
                            if (localHostSavedAccountKey.isNotBlank()) {
                                Button(
                                    onClick = { onSwitchToLocalHost(localHostSavedAccountKey) },
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text("切换并进入我的自建网络聊天")
                                }
                            } else {
                                OutlinedButton(
                                    onClick = onEnterLocalChat,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text("返回聊天页并登录我的自建网络")
                                }
                            }
                        } else {
                            OutlinedButton(
                                onClick = onEnterLocalChat,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("返回我的自建网络聊天")
                            }
                        }
                    }
                }
            } else {
                if (isRemoteMemberSession) {
                    Surface(
                        color = Color(0xFFF0FDF4),
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, Color(0xFFBBF7D0)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "当前您正处于其他人的网络圈中。如果您自己也有 Tailscale 账号，仍可在此建立属于自己的独立自建网络圈，并可在设置中随时在各网络间一键切换。",
                            style = MaterialTheme.typography.bodySmall,
                            color = AdminTeal,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }
                Text(
                    text = "设置您的自建网络名称与唯一主管理员账号及密码；创建后将自动切换并进入您的自建网络聊天（各网络彼此独立、互不冲突）。",
                    style = MaterialTheme.typography.bodySmall,
                    color = AdminMuted
                )
                OutlinedTextField(
                    value = hostAdminFamilyInput,
                    onValueChange = onHostAdminFamilyChange,
                    label = { Text("家庭空间名称") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = hostAdminAccInput,
                    onValueChange = onHostAdminAccChange,
                    label = { Text("唯一主管理员账号 / 手机号（至少 3 位）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = hostAdminNameInput,
                    onValueChange = onHostAdminNameChange,
                    label = { Text("管理员聊天昵称") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = hostAdminPwdInput,
                    onValueChange = onHostAdminPwdChange,
                    label = { Text("管理员登录密码（至少 4 位）") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Button(
                    onClick = {
                        val acc = hostAdminAccInput
                        val pwd = hostAdminPwdInput
                        adminViewModel.initializeLocalHostAdmin(
                            adminAccount = acc,
                            displayName = hostAdminNameInput,
                            password = pwd,
                            familyName = hostAdminFamilyInput,
                            onSuccessLogin = onLocalAdminInitialized
                        )
                        if (HearthProtocol.normalizePhone(acc).length >= 3 && pwd.length >= 4) {
                            onHostAdminPwdChange("")
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("初始化唯一管理员账号并进入聊天")
                }
            }
        }
    }

    val overview = state.localOverview
    val normAdminAcc = HearthProtocol.normalizePhone(overview?.authorizedAdminAccount.orEmpty())
    Card(
        colors = CardDefaults.cardColors(containerColor = Color.White),
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, AdminHairline)
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        "iPhone Safari 访客 16 位口令与名额锁定",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        "供无法安装 APK 的 iPhone 浏览器访客通过公网隧道按「授权手机号 + 16 位口令码」登录（允许聊天昵称重名）；已占名额：${overview?.occupiedSlots ?: 0} / ${overview?.maxFamilySlots ?: HearthProtocol.MAX_FAMILY_SLOTS}",
                        style = MaterialTheme.typography.labelSmall,
                        color = AdminTeal
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (overview?.registrationLocked == true) "已锁新加入" else "开放加入",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (overview?.registrationLocked == true) Color(0xFFB91C1C) else AdminTeal
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Switch(
                        checked = overview?.registrationLocked == true,
                        onCheckedChange = { adminViewModel.toggleRegistrationLock(it) }
                    )
                }
            }
            OutlinedTextField(
                value = memberPhoneInput,
                onValueChange = onMemberPhoneChange,
                label = { Text("授权成员手机号（至少 3 位，作为唯一识别凭证）") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = memberNoteInput,
                onValueChange = onMemberNoteChange,
                label = { Text("成员备注（如：妈妈 / 爸爸）") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Button(
                onClick = {
                    val cleanPhone = HearthProtocol.normalizePhone(memberPhoneInput)
                    adminViewModel.authorizeMemberPhone(memberPhoneInput, memberNoteInput)
                    if (cleanPhone.length >= 3) {
                        onMemberPhoneChange("")
                        onMemberNoteChange("")
                    }
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("生成成员 16 位注册口令码")
            }

            state.lastAuthorizedPhoneDto?.takeIf { it.passcode.isNotBlank() }?.let { newest ->
                Surface(
                    color = Color(0xFFECFDF5),
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, Color(0xFFA7F3D0)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                "新口令 · ${newest.phone}",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = AdminTeal
                            )
                            Text(
                                newest.passcode,
                                fontFamily = FontFamily.Monospace,
                                style = MaterialTheme.typography.labelSmall
                            )
                        }
                        IconButton(onClick = { copyText("成员注册口令", newest.passcode) }) {
                            Icon(Icons.Default.ContentCopy, contentDescription = "复制口令")
                        }
                    }
                }
            }

            val whitelist = overview?.authorizedPhones.orEmpty()
            if (whitelist.isNotEmpty()) {
                HorizontalDivider(color = AdminHairline)
                Text("已授权成员白名单 (${whitelist.size})", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                whitelist.forEach { entry ->
                    val isAdminEntry = normAdminAcc.isNotBlank() &&
                        HearthProtocol.normalizePhone(entry.phone).equals(normAdminAcc, ignoreCase = true)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (isAdminEntry) "${entry.phone}（管理员）" else entry.phone,
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = buildString {
                                    if (entry.note.isNotBlank()) append("${entry.note} · ")
                                    append(entry.usedByDisplayName?.let { "已激活：$it" } ?: "待首次注册")
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = AdminMuted
                            )
                        }
                        if (!isAdminEntry) {
                            if (entry.passcode.isNotBlank()) {
                                IconButton(onClick = { copyText("口令 ${entry.phone}", entry.passcode) }) {
                                    Icon(Icons.Default.ContentCopy, contentDescription = "复制口令", modifier = Modifier.size(18.dp))
                                }
                            }
                            IconButton(onClick = { adminViewModel.revokeAuthorizedPhone(entry.phone) }) {
                                Icon(Icons.Default.Delete, contentDescription = "撤销授权", tint = Color(0xFFB91C1C), modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }
        }
    }

    if (state.localMembers.isNotEmpty()) {
        Card(
            colors = CardDefaults.cardColors(containerColor = Color.White),
            shape = RoundedCornerShape(12.dp),
            border = BorderStroke(1.dp, AdminHairline)
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("已注册家庭成员 (${state.localMembers.size})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                state.localMembers.forEach { m ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = m.displayName + if (m.isAdmin) " · 管理员" else "",
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "${m.roleLabel}${if (m.phone.isNotBlank()) " · ${m.phone}" else ""}${if (m.online) " · 在线" else ""}",
                                style = MaterialTheme.typography.labelSmall,
                                color = AdminMuted
                            )
                        }
                        TextButton(onClick = { onResetMemberPin(m) }) {
                            Text("重设密码")
                        }
                        if (!m.isAdmin) {
                            IconButton(onClick = { adminViewModel.removeMember(m.id) }) {
                                Icon(Icons.Default.Delete, contentDescription = "移除成员", tint = Color(0xFFB91C1C), modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }
        }
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = Color.White),
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, AdminHairline)
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "频道权限、私密频道与存储管理",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = onConfirmClearAllMessages) {
                    Text("清空管理端记录", color = Color(0xFFB91C1C))
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "普通频道由成员端分布式自存；私密频道由主管理端集中保存，仅授权成员可见标签。",
                    style = MaterialTheme.typography.labelSmall,
                    color = AdminMuted,
                    modifier = Modifier.weight(1f)
                )
                Spacer(modifier = Modifier.width(8.dp))
                OutlinedButton(onClick = onCreatePrivateRoom) {
                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("创建私密频道")
                }
            }
            state.localRooms.forEach { room ->
                val cleanDays = state.roomAutoCleanDays[room.id] ?: 0
                val isCustomPrivate = room.isPrivate && room.id !in HearthProtocol.FIXED_ROOM_IDS
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = buildString {
                                append(room.name)
                                append(if (room.isPrivate) " · 私密频道(主端存储)" else " · 分布式(成员自存)")
                                if (room.aiEnabled) append(" · AI 已开")
                            },
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold,
                            color = if (room.isPrivate) AdminNavy else Color(0xFF1F2A22)
                        )
                        Text(
                            text = buildString {
                                if (room.isPrivate) {
                                    append("指定 ${room.visibleMemberIds.size} 位授权成员可见（移出成员不删历史记录）")
                                } else if (room.visibleToAll) {
                                    append("全体成员可见")
                                } else {
                                    append("指定 ${room.visibleMemberIds.size} 位成员可见")
                                }
                                if (room.isPrivate) {
                                    append(if (cleanDays > 0) " · 每 ${cleanDays} 天自动清理" else " · 不自动清理")
                                }
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = AdminMuted
                        )
                    }
                    IconButton(onClick = { onEditRoom(room) }) {
                        Icon(Icons.Default.Settings, contentDescription = "配置频道", tint = AdminTeal)
                    }
                    if (room.isPrivate) {
                        IconButton(onClick = { adminViewModel.clearRoomMessages(room.id) }) {
                            Icon(Icons.Default.Delete, contentDescription = "清空频道记录", tint = Color(0xFFB91C1C), modifier = Modifier.size(18.dp))
                        }
                    }
                    if (isCustomPrivate) {
                        IconButton(onClick = { onDeletePrivateRoom(room) }) {
                            Icon(Icons.Default.DeleteForever, contentDescription = "删除私密频道", tint = Color(0xFF991B1B), modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
        }
    }
}
