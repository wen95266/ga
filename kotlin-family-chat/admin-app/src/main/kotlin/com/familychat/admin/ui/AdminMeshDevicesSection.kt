package com.familychat.admin.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.familychat.admin.network.TailscaleDevice
import com.familychat.core.service.MemberRuntimeState

@Composable
internal fun AdminMeshDevicesSection(
    state: AdminControlUiState,
    nodeRuntime: MemberRuntimeState,
    tsJoinKeyInput: String,
    onTsJoinKeyChange: (String) -> Unit,
    tsHostnameInput: String,
    onTsHostnameChange: (String) -> Unit,
    tailnetInput: String,
    clientIdInput: String,
    clientSecretInput: String,
    apiKeyInput: String,
    controlUrlInput: String,
    hostTsInput: String,
    primaryDomainInput: String,
    adminViewModel: AdminViewModel,
    onRequestKickDevice: (TailscaleDevice) -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = Color.White),
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, AdminHairline)
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            val localProfileId = "host_${nodeRuntime.boundFamilyId.ifBlank { "local" }}"
            val isOnHostProfile = nodeRuntime.tsnet.profileId.isBlank() || nodeRuntime.tsnet.profileId == localProfileId
            Text("管理端专用 tsnet 组网节点", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(
                when {
                    nodeRuntime.tsnet.connected && isOnHostProfile ->
                        "本自建网络 tsnet 已连接 · ${nodeRuntime.tsnet.tailscaleIp} · ${nodeRuntime.tsnet.dnsName}"
                    nodeRuntime.tsnet.connected && !isOnHostProfile ->
                        "当前活动通道为其它已加入网络（${nodeRuntime.tsnet.profileId}）；点击下方接入将启用本机自建网络独立节点（$localProfileId）"
                    else ->
                        "当前状态：${nodeRuntime.tsnet.backendState}" + (nodeRuntime.tsnet.error?.let { " · $it" } ?: "")
                },
                style = MaterialTheme.typography.bodySmall,
                color = if (nodeRuntime.tsnet.connected && isOnHostProfile) AdminTeal else AdminMuted
            )
            if (!nodeRuntime.tsnet.connected &&
                nodeRuntime.tsnet.lastLogLine.isNotBlank() &&
                nodeRuntime.tsnet.lastLogLine != nodeRuntime.tsnet.error
            ) {
                Surface(
                    color = Color(0xFFF3F6F4),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = nodeRuntime.tsnet.lastLogLine,
                        fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.labelSmall,
                        color = AdminMuted,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(8.dp)
                    )
                }
            }
            OutlinedTextField(
                value = tsJoinKeyInput,
                onValueChange = onTsJoinKeyChange,
                label = { Text("管理节点 AuthKey (tskey-auth-...)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = tsHostnameInput,
                onValueChange = onTsHostnameChange,
                label = { Text("节点主机名") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = { adminViewModel.joinTsnetNode(tsJoinKeyInput, tsHostnameInput, controlUrlInput) },
                    modifier = Modifier.weight(1f)
                ) {
                    Text("AuthKey 接入")
                }
                val hasEffectiveCredentials = state.hasCredentials ||
                    apiKeyInput.isNotBlank() ||
                    (clientIdInput.isNotBlank() && clientSecretInput.isNotBlank())
                OutlinedButton(
                    onClick = {
                        if (apiKeyInput.isNotBlank() || (clientIdInput.isNotBlank() && clientSecretInput.isNotBlank())) {
                            if (tailnetInput != state.tailnet ||
                                clientIdInput != state.clientId ||
                                clientSecretInput != state.clientSecret ||
                                apiKeyInput != state.apiKey ||
                                controlUrlInput != state.controlUrl ||
                                hostTsInput != state.hostTsTarget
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
                        }
                        adminViewModel.autoJoinAdminTsnet(tsHostnameInput, controlUrlInput)
                    },
                    enabled = hasEffectiveCredentials && !state.loading,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("OAuth 一键接入")
                }
            }
            TextButton(
                onClick = { adminViewModel.resetTsnetIdentity() },
                modifier = Modifier.align(Alignment.End)
            ) {
                Text("重置本机 tsnet 身份")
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
                    text = "已入网设备监控 (${state.devices.size})",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = { adminViewModel.refreshDevices(silent = false) }) {
                    Icon(Icons.Default.Refresh, contentDescription = "刷新成员列表")
                }
            }
            if (state.devices.isEmpty()) {
                Text(
                    text = if (state.hasCredentials) "暂无设备记录，点击刷新或等待成员入网。" else "请先在「成员与授权」中配置凭据。",
                    style = MaterialTheme.typography.bodySmall,
                    color = AdminMuted
                )
            } else {
                state.devices.forEach { dev ->
                    Surface(
                        color = Color(0xFFF8FAF9),
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, AdminHairline),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(if (dev.online) Color(0xFF16A34A) else Color(0xFF94A3B8))
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = dev.hostname.ifBlank { dev.name },
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "${dev.primaryIp.ifBlank { "无IP" }} · ${dev.os.ifBlank { "device" }} · ${if (dev.online) "在线" else "离线"}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = AdminMuted
                                )
                            }
                            OutlinedButton(
                                onClick = { onRequestKickDevice(dev) },
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFFB91C1C))
                            ) {
                                Icon(Icons.Default.DeleteForever, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("踢出")
                            }
                        }
                    }
                }
            }
        }
    }
}
