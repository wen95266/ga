package com.familychat.core.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.SwapHoriz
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
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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

@Composable
internal fun ProfileAndDomainPane(
    uiState: MemberNodeUiState,
    viewModel: MemberNodeViewModel,
    adminAuthorized: Boolean,
    hasAdminConsoleEntry: Boolean,
    onOpenSelfHostedNetwork: () -> Unit
) {
    val activeNickname = uiState.currentUser?.displayName?.ifBlank { uiState.preferredNickname }
        ?: uiState.preferredNickname
    var nicknameInput by remember(activeNickname) { mutableStateOf(activeNickname) }
    var enrollCodeInput by remember { mutableStateOf("") }
    var currentLockPinInput by remember { mutableStateOf("") }
    var newLockPinInput by remember { mutableStateOf("") }
    var confirmLockPinInput by remember { mutableStateOf("") }
    var showDisableAppLockDialog by remember { mutableStateOf(false) }
    var disableAppLockPin by remember { mutableStateOf("") }

    var manualDomainInput by remember { mutableStateOf("") }
    var showClearLocalConfirm by remember { mutableStateOf(false) }
    var showClearServerConfirm by remember { mutableStateOf(false) }

    val boundAdminAcc = uiState.nodeRuntime.authorizedAdminAccount
    val boundFamilyId = uiState.nodeRuntime.boundFamilyId
    val isRemoteMember = uiState.currentUser != null && !uiState.currentUser.isAdmin
    val canViewAdminSettings = adminAuthorized || uiState.currentUser?.isAdmin == true
    val hasLocalSavedEntry = uiState.savedAccounts.any {
        it.isLocalHost || (boundFamilyId.isNotBlank() && it.expectedFamilyId.equals(boundFamilyId, ignoreCase = true))
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 0. 切换网络圈（已加入的网络与我自建的网络）
        if (uiState.savedAccounts.isNotEmpty() || boundAdminAcc.isNotBlank()) {
            Card(
                colors = CardDefaults.cardColors(containerColor = Color.White),
                border = BorderStroke(1.dp, Hairline),
                shape = RoundedCornerShape(12.dp)
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.SwapHoriz, contentDescription = null, tint = BrandTeal, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "切换网络圈 / 账号 (${uiState.savedAccounts.size + if (boundAdminAcc.isNotBlank() && !hasLocalSavedEntry) 1 else 0})",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Text(
                        text = "可同时保有已加入的亲友网络与自己授权的自建网络圈；点击即可一键切换（各网络 tsnet 通道相互隔离）。",
                        style = MaterialTheme.typography.labelSmall,
                        color = MutedInk
                    )
                    uiState.savedAccounts.forEach { acc ->
                        val isCurrent = acc.accountKey == uiState.activeAccountKey && uiState.token.isNotBlank()
                        val isHostAcc = acc.isLocalHost || acc.isAdmin
                        val networkTitle = acc.familyName.ifBlank {
                            acc.expectedFamilyId.ifBlank { "HearthChat 网络" }
                        }
                        val roleBadge = if (isHostAcc) "我自建的网络 · 管理员" else "已加入的网络 · 成员"
                        val channelHint = when {
                            acc.isLocalHost -> "本机自建节点"
                            acc.tsnetTarget.isNotBlank() -> "tsnet 家庭专线"
                            acc.fallbackDomains.isNotEmpty() -> "加密隧道 (${acc.fallbackDomains.size} 线路)"
                            else -> "已保存网络"
                        }
                        Surface(
                            color = if (isCurrent) Color(0xFFECFDF5) else Color(0xFFF8FAF9),
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, if (isCurrent) Color(0xFFA7F3D0) else Hairline),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(enabled = !isCurrent && !uiState.loading) {
                                    viewModel.switchAccount(acc.accountKey)
                                }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Text(
                                            text = networkTitle,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.Bold,
                                            color = InkDark,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = roleBadge,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (isHostAcc) Color(0xFF1E3A5F) else BrandTeal,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                    Text(
                                        text = "我的身份：${acc.displayName.ifBlank { acc.authorizedAccount.ifBlank { "待登录" } }} · $channelHint",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MutedInk,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                if (isCurrent) {
                                    Text(
                                        text = "当前网络",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = BrandTeal
                                    )
                                } else {
                                    OutlinedButton(
                                        onClick = { viewModel.switchAccount(acc.accountKey) },
                                        enabled = !uiState.loading,
                                        shape = RoundedCornerShape(8.dp)
                                    ) {
                                        Text(if (acc.token.isBlank()) "进入登录" else "切换")
                                    }
                                }
                            }
                        }
                    }
                    if (boundAdminAcc.isNotBlank() && !hasLocalSavedEntry) {
                        Surface(
                            color = Color(0xFFF8FAF9),
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, Hairline),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        text = uiState.nodeRuntime.familyName.ifBlank { "我的自建网络" },
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = InkDark
                                    )
                                    Text(
                                        text = "我自建的网络 · 主管理员账号：$boundAdminAcc（未保存登录会话）",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MutedInk
                                    )
                                }
                                OutlinedButton(
                                    onClick = onOpenSelfHostedNetwork,
                                    shape = RoundedCornerShape(8.dp)
                                ) {
                                    Text("去管理/登录")
                                }
                            }
                        }
                    }
                }
            }
        }

        // 1. 我的昵称与连接状态
        Card(
            colors = CardDefaults.cardColors(containerColor = Color.White),
            border = BorderStroke(1.dp, Hairline),
            shape = RoundedCornerShape(12.dp)
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Person, contentDescription = null, tint = BrandTeal, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("我的昵称与身份", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = nicknameInput,
                        onValueChange = { nicknameInput = it },
                        label = { Text("我的聊天昵称（支持与家人重名）") },
                        placeholder = { Text("如：妈妈 / 爸爸 / 小宝") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    Button(
                        onClick = { viewModel.updatePreferredNickname(nicknameInput) },
                        enabled = !uiState.loading && nicknameInput.trim().length >= 2,
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text("保存")
                    }
                }
                Text("当前传输通道：${uiState.activeTransportLabel}", style = MaterialTheme.typography.bodySmall, color = BrandTeal)
                if (canViewAdminSettings && uiState.serverUrl.isNotBlank()) {
                    Text(
                        "当前主用地址：${uiState.serverUrl}",
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        color = MutedInk
                    )
                } else if (uiState.currentUser != null) {
                    Text(
                        text = if (uiState.fallbackDomains.isNotEmpty()) {
                            "兜底域名：已后台自动接收并加密存储（失联自动切换）"
                        } else {
                            "兜底域名：主端配置隧道后将经 tsnet 自动推送存储"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MutedInk
                    )
                }
                val boundAdminAcc = uiState.nodeRuntime.authorizedAdminAccount
                if (boundAdminAcc.isNotBlank()) {
                    Text("已绑定本机唯一主管理员：$boundAdminAcc", style = MaterialTheme.typography.bodySmall, color = InkDark)
                }
                if (uiState.currentUser != null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (uiState.hasAppLock) {
                            Button(
                                onClick = { viewModel.lockAppLocally() },
                                shape = RoundedCornerShape(8.dp)
                            ) {
                                Text("锁定应用")
                            }
                        }
                        OutlinedButton(onClick = { viewModel.logout() }) {
                            Text(if (uiState.currentUser.isAdmin) "退出管理员登录" else "退出当前登录")
                        }
                    }
                }
            }
        }

        // 2. 加入他人网络圈（一次性 tsnet 授权码）
        Card(
            colors = CardDefaults.cardColors(containerColor = Color.White),
            border = BorderStroke(1.dp, Hairline),
            shape = RoundedCornerShape(12.dp)
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Hub, contentDescription = null, tint = BrandTeal, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("加入他人网络圈（一次性授权码）", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                }
                Text(
                    text = "粘贴亲友发放的一次性 HC2: 或 tskey-auth- 授权码即可加入对方网络；即使本机已自建网络，也可加入其它朋友的网络圈并在上方「切换网络圈」切换（仅限制同一网络内不可重复占两个名额）。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MutedInk
                )
                OutlinedTextField(
                    value = enrollCodeInput,
                    onValueChange = { enrollCodeInput = it },
                    label = { Text("一次性 tsnet 授权码（HC2: 或 tskey-auth-）") },
                    placeholder = { Text("粘贴 HC2: 或 tskey-auth-...") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Button(
                    onClick = {
                        viewModel.enrollMemberWithTsnetCode(
                            rawCode = enrollCodeInput,
                            displayName = nicknameInput
                        )
                        enrollCodeInput = ""
                    },
                    enabled = !uiState.loading && enrollCodeInput.isNotBlank(),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (uiState.loading) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), color = Color.White, strokeWidth = 2.dp)
                        Spacer(modifier = Modifier.width(8.dp))
                    }
                    Text("加入网络圈（tsnet）")
                }
            }
        }

        // 3. 授权自建网络（主节点与管理中心入口，需要管理员口令码授权）
        if (hasAdminConsoleEntry) {
            Card(
                colors = CardDefaults.cardColors(containerColor = Color.White),
                border = BorderStroke(1.dp, if (adminAuthorized) Color(0xFFA7F3D0) else Hairline),
                shape = RoundedCornerShape(12.dp)
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Default.AdminPanelSettings,
                            contentDescription = null,
                            tint = if (adminAuthorized) BrandTeal else Color(0xFF1E3A5F),
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            "授权自建网络",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = if (adminAuthorized) "已授权" else "需口令授权",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = if (adminAuthorized) BrandTeal else Color(0xFF1E3A5F)
                        )
                    }
                    Text(
                        text = if (adminAuthorized) {
                            if (uiState.hasAppLock) {
                                "本机自建网络与管理能力已激活；开启本机应用锁后，每次进入管理中心均需校验应用锁密码。"
                            } else {
                                "本机自建网络与管理能力已激活，可在此进入主控台配置域名、隧道、签发 HC2 / 16 位 iPhone 口令、ACL 与主备协同。"
                            }
                        } else {
                            "需要自建家庭主节点与管理家庭成员时，点击下方输入管理员一次性口令码即可激活自建网络管理功能；普通成员加入无需授权此项。"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MutedInk
                    )
                    if (isRemoteMember && boundAdminAcc.isBlank()) {
                        Surface(
                            color = Color(0xFFF0FDF4),
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(1.dp, Color(0xFFBBF7D0)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "当前您已加入他人网络。如果您也注册了 Tailscale 账号，仍可在下方授权并建立自己的自建网络圈（邀请您的朋友加入），之后可在上方「切换网络圈」随时切换。",
                                style = MaterialTheme.typography.labelSmall,
                                color = BrandTeal,
                                modifier = Modifier.padding(8.dp)
                            )
                        }
                    }
                    Button(
                        onClick = onOpenSelfHostedNetwork,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.Lock, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(if (adminAuthorized) "进入自建网络管理中心" else "输入口令码授权自建网络")
                    }
                }
            }
        }

        // 4. 本机应用锁设置（独立可开关）
        Card(
            colors = CardDefaults.cardColors(containerColor = Color.White),
            border = BorderStroke(1.dp, Hairline),
            shape = RoundedCornerShape(12.dp)
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Default.Lock, contentDescription = null, tint = BrandTeal, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        "本机应用锁",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = if (uiState.hasAppLock) "已开启" else "未开启",
                        style = MaterialTheme.typography.labelMedium,
                        color = if (uiState.hasAppLock) BrandTeal else MutedInk
                    )
                }
                Text(
                    text = "可随时独立开启、修改或关闭本机应用锁，保护本机聊天内容与「授权自建网络」入口。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MutedInk
                )
                if (uiState.hasAppLock) {
                    OutlinedTextField(
                        value = currentLockPinInput,
                        onValueChange = { currentLockPinInput = it },
                        label = { Text("当前应用锁密码") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                OutlinedTextField(
                    value = newLockPinInput,
                    onValueChange = { newLockPinInput = it },
                    label = { Text(if (uiState.hasAppLock) "新应用锁密码（至少 4 位）" else "设置应用锁密码（至少 4 位）") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = confirmLockPinInput,
                    onValueChange = { confirmLockPinInput = it },
                    label = { Text("再次确认应用锁密码") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Button(
                    onClick = {
                        viewModel.changeAppLockPin(currentLockPinInput, newLockPinInput, confirmLockPinInput)
                        val validPinInput = (!uiState.hasAppLock || currentLockPinInput.isNotBlank()) &&
                            newLockPinInput.length >= 4 &&
                            newLockPinInput == confirmLockPinInput
                        if (validPinInput) {
                            currentLockPinInput = ""
                            newLockPinInput = ""
                            confirmLockPinInput = ""
                        }
                    },
                    enabled = !uiState.loading,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(if (uiState.hasAppLock) "更新应用锁密码" else "开启本机应用锁")
                }
                if (uiState.hasAppLock) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { viewModel.lockAppLocally() },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("立即锁定应用")
                        }
                        OutlinedButton(
                            onClick = {
                                disableAppLockPin = ""
                                showDisableAppLockDialog = true
                            },
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFFB91C1C)),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("关闭应用锁")
                        }
                    }
                }
            }
        }

        // 5. 聊天记录与隐私存储设置
        Card(
            colors = CardDefaults.cardColors(containerColor = Color.White),
            border = BorderStroke(1.dp, Hairline),
            shape = RoundedCornerShape(12.dp)
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("聊天记录与隐私存储设置", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "只用内存聊天（不落盘·下线即空）",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = InkDark
                        )
                        Text(
                            text = "开启后分布式频道与私聊仅暂存手机运行内存，退出登录、切换账号或彻底关闭应用后本机不留任何记录（管理端私密频道除外）。",
                            style = MaterialTheme.typography.labelSmall,
                            color = MutedInk
                        )
                    }
                    Switch(
                        checked = uiState.memoryOnlyChat,
                        onCheckedChange = { viewModel.setMemoryOnlyChat(it) }
                    )
                }

                HorizontalDivider(color = Hairline)

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "定时自动清理本机记录",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.SemiBold,
                        color = InkDark
                    )
                    val retentionPresets = remember {
                        listOf(
                            0 to "关闭",
                            15 to "15分钟",
                            60 to "1小时",
                            1440 to "24小时",
                            10080 to "7天",
                            43200 to "30天"
                        )
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        retentionPresets.forEach { (minutes, label) ->
                            FilterChip(
                                selected = uiState.localAutoCleanMinutes == minutes,
                                onClick = { viewModel.setLocalAutoCleanMinutes(minutes) },
                                label = { Text(label) }
                            )
                        }
                    }
                    Text(
                        text = buildString {
                            append(if (uiState.memoryOnlyChat) "当前状态：仅内存无痕模式" else "当前状态：本机加密存储")
                            if (uiState.localAutoCleanMinutes > 0) {
                                append(" · 自动清理超过 ${formatMemberRetentionLabel(uiState.localAutoCleanMinutes)} 的消息")
                            }
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = if (uiState.memoryOnlyChat || uiState.localAutoCleanMinutes > 0) BrandTeal else MutedInk
                    )
                }

                OutlinedButton(
                    onClick = { showClearLocalConfirm = true },
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFFB91C1C)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("立即清空本机全部聊天记录与缓存")
                }
            }
        }

        // 6. 管理员专属：修改唯一管理员登录密码
        if (uiState.currentUser != null && uiState.currentUser.isAdmin && uiState.token.isNotBlank()) {
            var currentAdminPwd by remember { mutableStateOf("") }
            var newAdminPwd by remember { mutableStateOf("") }
            var confirmAdminPwd by remember { mutableStateOf("") }
            Card(
                colors = CardDefaults.cardColors(containerColor = Color.White),
                border = BorderStroke(1.dp, Hairline),
                shape = RoundedCornerShape(12.dp)
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("修改管理员账号密码", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    OutlinedTextField(
                        value = currentAdminPwd,
                        onValueChange = { currentAdminPwd = it },
                        label = { Text("当前管理员密码") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = newAdminPwd,
                        onValueChange = { newAdminPwd = it },
                        label = { Text("新密码（至少 4 位）") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = confirmAdminPwd,
                        onValueChange = { confirmAdminPwd = it },
                        label = { Text("再次确认新密码") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Button(
                        onClick = {
                            viewModel.changePassword(currentAdminPwd, newAdminPwd, confirmAdminPwd)
                            val validPwdInput = currentAdminPwd.isNotBlank() &&
                                newAdminPwd.length >= 4 &&
                                newAdminPwd == confirmAdminPwd
                            if (validPwdInput) {
                                currentAdminPwd = ""
                                newAdminPwd = ""
                                confirmAdminPwd = ""
                            }
                        },
                        enabled = !uiState.loading,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("更新管理员密码")
                    }
                }
            }
        }

        // 7. 管理员专属：域名接收与加密兜底存储
        if (canViewAdminSettings) {
            Card(
                colors = CardDefaults.cardColors(containerColor = Color.White),
                border = BorderStroke(1.dp, Hairline),
                shape = RoundedCornerShape(12.dp)
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Dns, contentDescription = null, tint = BrandTeal, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("域名接收与加密兜底存储 (${uiState.fallbackDomains.size})", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    }
                    Text(
                        "管理员可查看或补充兜底 HTTPS 域名；已入网成员会在后台静默接收并加密保存，主域名失联时自动切换。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MutedInk
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = manualDomainInput,
                            onValueChange = { manualDomainInput = it },
                            label = { Text("补充备用 HTTPS 域名") },
                            placeholder = { Text("https://backup.example.com") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        Button(
                            onClick = {
                                viewModel.addFallbackDomain(manualDomainInput)
                                manualDomainInput = ""
                            },
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Icon(Icons.Default.Add, contentDescription = "添加", modifier = Modifier.size(18.dp))
                        }
                    }

                    if (uiState.fallbackDomains.isEmpty()) {
                        Text("暂未存储公网 HTTPS 兜底域名，可手动输入补充。", style = MaterialTheme.typography.labelSmall, color = MutedInk)
                    } else {
                        HorizontalDivider(color = Hairline)
                        uiState.fallbackDomains.forEachIndexed { idx, domain ->
                            val isActive = domain.equals(uiState.serverUrl, ignoreCase = true)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = domain,
                                        style = MaterialTheme.typography.bodySmall,
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = if (isActive) FontWeight.Bold else FontWeight.Normal,
                                        color = if (isActive) BrandTeal else InkDark,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = if (isActive) "当前主用通道" else "加密兜底备用 #${idx + 1}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (isActive) BrandTeal else MutedInk
                                    )
                                }
                                if (!isActive) {
                                    TextButton(onClick = { viewModel.switchToFallbackDomain(domain) }) {
                                        Icon(Icons.Default.SwapHoriz, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text("切换")
                                    }
                                    IconButton(onClick = { viewModel.removeFallbackDomain(domain) }) {
                                        Icon(Icons.Default.Delete, contentDescription = "移除域名", tint = MutedInk, modifier = Modifier.size(18.dp))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        if (canViewAdminSettings && uiState.currentUser?.isAdmin == true) {
            Card(
                colors = CardDefaults.cardColors(containerColor = Color.White),
                border = BorderStroke(1.dp, Hairline),
                shape = RoundedCornerShape(12.dp)
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("服务端记录维护", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    OutlinedButton(
                        onClick = { showClearServerConfirm = true },
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFFB91C1C))
                    ) {
                        Text("清空主端服务器所有频道记录")
                    }
                }
            }
        }
    }

    if (showDisableAppLockDialog) {
        AlertDialog(
            onDismissRequest = { showDisableAppLockDialog = false },
            title = { Text("关闭本机应用锁？") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("请输入当前本机应用锁密码以确认关闭。", style = MaterialTheme.typography.bodySmall)
                    OutlinedTextField(
                        value = disableAppLockPin,
                        onValueChange = { disableAppLockPin = it },
                        label = { Text("当前应用锁密码") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.disableAppLock(disableAppLockPin)
                        disableAppLockPin = ""
                        showDisableAppLockDialog = false
                    },
                    enabled = disableAppLockPin.length >= 4,
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFB91C1C))
                ) {
                    Text("确认关闭")
                }
            },
            dismissButton = {
                TextButton(onClick = { showDisableAppLockDialog = false }) { Text("取消") }
            }
        )
    }

    if (showClearLocalConfirm) {
        AlertDialog(
            onDismissRequest = { showClearLocalConfirm = false },
            title = { Text("清空本机全部聊天记录？") },
            text = { Text("将立即清除本手机保存的分布式频道消息、私聊记录以及解密媒体缓存，不可恢复。") },
            confirmButton = {
                TextButton(onClick = {
                    showClearLocalConfirm = false
                    viewModel.clearAllLocalChatHistory()
                }) {
                    Text("确认清空", color = Color(0xFFB91C1C))
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearLocalConfirm = false }) {
                    Text("取消")
                }
            }
        )
    }

    if (showClearServerConfirm) {
        AlertDialog(
            onDismissRequest = { showClearServerConfirm = false },
            title = { Text("清空主端服务器记录？") },
            text = { Text("将清空主管理端数据库中的私密频道消息与临时中继队列，并通知在线成员同步清理。") },
            confirmButton = {
                TextButton(onClick = {
                    showClearServerConfirm = false
                    viewModel.clearAllMessages()
                    viewModel.clearAllLocalChatHistory()
                }) {
                    Text("确认清空", color = Color(0xFFB91C1C))
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearServerConfirm = false }) {
                    Text("取消")
                }
            }
        )
    }
}

