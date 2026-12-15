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
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.familychat.core.service.MemberRuntimeState
import com.familychat.shared.HearthProtocol

@Composable
internal fun AdminDomainSettingsSection(
    state: AdminControlUiState,
    nodeRuntime: MemberRuntimeState,
    primaryDomainInput: String,
    onPrimaryDomainChange: (String) -> Unit,
    backupDomainsInput: String,
    onBackupDomainsChange: (String) -> Unit,
    tunnelTokenInput: String,
    onTunnelTokenChange: (String) -> Unit,
    adminViewModel: AdminViewModel,
    copyText: (String, String) -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = Color.White),
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, AdminHairline)
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Dns, contentDescription = null, tint = AdminTeal)
                Spacer(modifier = Modifier.width(8.dp))
                Text("多域名接收与成员兜底同步", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            }
            Text(
                "配置主 HTTPS 域名与多个备用兜底域名。保存后将通过 WebSocket 实时推送至成员端本地密钥库，主域名失效时成员自动无缝切换。",
                style = MaterialTheme.typography.bodySmall,
                color = AdminMuted
            )
            OutlinedTextField(
                value = primaryDomainInput,
                onValueChange = onPrimaryDomainChange,
                label = { Text("主用 HTTPS 域名") },
                placeholder = { Text("https://home.example.com") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = backupDomainsInput,
                onValueChange = onBackupDomainsChange,
                label = { Text("备用兜底 HTTPS 域名列表（每行或逗号分隔）") },
                placeholder = { Text("https://bak1.example.com\nhttps://bak2.example.com") },
                minLines = 2,
                maxLines = 4,
                modifier = Modifier.fillMaxWidth()
            )
            Button(
                onClick = { adminViewModel.saveFallbackDomains(primaryDomainInput, backupDomainsInput) },
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("保存并向全部成员推送兜底域名")
            }

            val domainLinkPayload = remember(primaryDomainInput, state.fallbackDomainsList, nodeRuntime.boundFamilyId, nodeRuntime.familyName) {
                HearthProtocol.buildConnectLinkPayload(
                    serverUrl = primaryDomainInput.ifBlank { state.fallbackDomain },
                    fallbackDomains = state.fallbackDomainsList,
                    familyId = nodeRuntime.boundFamilyId,
                    familyName = nodeRuntime.familyName
                )
            }
            if (domainLinkPayload.isNotBlank()) {
                HorizontalDivider(color = AdminHairline)
                Text("家庭多域名接入链接（含 ${state.fallbackDomainsList.size} 个域名）", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                Surface(
                    color = Color(0xFFF3F6F4),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = domainLinkPayload,
                        fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(10.dp)
                    )
                }
                OutlinedButton(
                    onClick = { copyText("多域名连接配置", domainLinkPayload) },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("复制多域名接入链接")
                }
            }
        }
    }

    var showTunnelLogs by remember { mutableStateOf(false) }
    Card(
        colors = CardDefaults.cardColors(containerColor = Color.White),
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, AdminHairline)
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Cloudflare 内网穿透隧道与 Safari Web 入口", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(
                "仅在管理端维护穿透隧道 Token，供公网设备与苹果 Safari 免装端直接接入视频与聊天（上方主用 HTTPS 域名仅用于下发接入链接，留空也可直接凭 Token 启动隧道）。",
                style = MaterialTheme.typography.bodySmall,
                color = AdminMuted
            )
            val tunnelStatusText = when {
                !nodeRuntime.tunnel.binaryAvailable -> "未检测到内置 libcloudflared.so 二进制"
                nodeRuntime.tunnel.connected -> buildString {
                    append("隧道已连接")
                    nodeRuntime.tunnel.publicUrl?.takeIf { it.isNotBlank() }?.let { append(" · $it") }
                }
                nodeRuntime.tunnel.reconnecting -> "隧道重连中（第 ${nodeRuntime.tunnel.reconnectAttempt} 次）"
                nodeRuntime.tunnel.running -> "隧道运行中（正在向 Cloudflare 边缘注册...）"
                else -> "隧道当前未开启"
            }
            Text(
                text = "当前状态：$tunnelStatusText",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = if (nodeRuntime.tunnel.connected) AdminTeal else AdminMuted
            )
            nodeRuntime.tunnel.vpnWarning?.takeIf { it.isNotBlank() }?.let { warn ->
                Surface(
                    color = Color(0xFFFEF3C7),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = warn,
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFF92400E),
                        modifier = Modifier.padding(10.dp)
                    )
                }
            }
            nodeRuntime.tunnel.error?.takeIf { it.isNotBlank() }?.let { err ->
                Surface(
                    color = Color(0xFFFEF2F2),
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, Color(0xFFFECACA)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = err,
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFFB91C1C),
                        modifier = Modifier.padding(10.dp)
                    )
                }
            }
            OutlinedTextField(
                value = tunnelTokenInput,
                onValueChange = onTunnelTokenChange,
                label = { Text("Cloudflare Tunnel Token") },
                visualTransformation = PasswordVisualTransformation(),
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            if (state.adminRole == "standby") {
                Surface(
                    color = if (state.standbyFailoverActive) Color(0xFFFEF3C7) else Color(0xFFF3F6F4),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = if (state.standbyFailoverActive) {
                            "当前处于备用故障接管期：主用管理端离线，备用隧道已自动开启并为 iPhone/公网提供临时聊天与存储，待主端上线后自动迁移消息并关闭备用隧道。"
                        } else {
                            "备用管理端策略：家中主管理端在线时，备用端隧道保持关闭休眠（仅保存 Token/域名配置）；仅当主管理端掉线时自动开启备用隧道接管。"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (state.standbyFailoverActive) Color(0xFF92400E) else AdminMuted,
                        modifier = Modifier.padding(10.dp)
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val standbyDormant = state.adminRole == "standby" && !state.standbyFailoverActive
                Button(
                    onClick = {
                        adminViewModel.saveAndStartTunnel(
                            tunnelToken = tunnelTokenInput,
                            tunnelDomain = primaryDomainInput,
                            standbySaveOnly = standbyDormant
                        )
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        when {
                            standbyDormant -> "保存备用故障接管隧道配置"
                            nodeRuntime.tunnel.connected -> "隧道已在线 · 更新"
                            nodeRuntime.tunnel.running -> "隧道启动中 · 更新"
                            else -> "启动隧道"
                        }
                    )
                }
                if (nodeRuntime.tunnel.running) {
                    OutlinedButton(onClick = { adminViewModel.stopTunnel() }) {
                        Text("停止")
                    }
                }
            }
            if (nodeRuntime.tunnel.recentLogs.isNotEmpty()) {
                TextButton(
                    onClick = { showTunnelLogs = !showTunnelLogs },
                    modifier = Modifier.align(Alignment.End)
                ) {
                    Text(
                        if (showTunnelLogs) "收起隧道日志"
                        else "查看隧道日志 (${nodeRuntime.tunnel.recentLogs.size})"
                    )
                }
                if (showTunnelLogs) {
                    Surface(
                        color = Color(0xFFF3F6F4),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = nodeRuntime.tunnel.recentLogs.takeLast(12).joinToString("\n"),
                            fontFamily = FontFamily.Monospace,
                            style = MaterialTheme.typography.labelSmall,
                            color = AdminMuted,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }
            }
        }
    }
}
