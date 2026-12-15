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
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.familychat.core.service.MemberRuntimeState

@Composable
internal fun AdminHaRoleSection(
    state: AdminControlUiState,
    nodeRuntime: MemberRuntimeState,
    adminViewModel: AdminViewModel,
    onShowSyncExport: () -> Unit,
    onShowSyncPaste: () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = Color.White),
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, AdminHairline)
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.AdminPanelSettings, contentDescription = null, tint = AdminNavy)
                Spacer(modifier = Modifier.width(8.dp))
                Text("主备管理端对等切换", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            }
            Text(
                "主用管理端与备用管理端权限对等，均可同步配置、签发授权码及即时踢出设备。",
                style = MaterialTheme.typography.bodySmall,
                color = AdminMuted
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = state.adminRole == "primary",
                    onClick = { adminViewModel.switchRole("primary") },
                    label = { Text("主用管理端") }
                )
                FilterChip(
                    selected = state.adminRole == "standby",
                    onClick = { adminViewModel.switchRole("standby") },
                    label = { Text("备用管理端") }
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = onShowSyncExport,
                    enabled = state.hasCredentials,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Default.Sync, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("查看同步码", maxLines = 1)
                }
                OutlinedButton(
                    onClick = onShowSyncPaste,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("粘贴 HCA1 同步码", maxLines = 1)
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
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Sync, contentDescription = null, tint = AdminTeal)
                Spacer(modifier = Modifier.width(8.dp))
                Text("主备轻量化同步与自动故障接管", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            }
            Surface(
                color = if (state.standbyFailoverActive) Color(0xFFFEF3C7) else Color(0xFFECFDF5),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = state.haStatusText,
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.SemiBold,
                        color = if (state.standbyFailoverActive) Color(0xFF92400E) else Color(0xFF065F46)
                    )
                    Text(
                        text = "存储策略：仅同步成员/口令/频道/密钥/域名元数据，不同步历史聊天记录；主端掉线时备用端仅临时缓存新产生的私密频道消息，主端恢复后自动转存回主端并清空备用端缓存。",
                        style = MaterialTheme.typography.labelSmall,
                        color = AdminMuted
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "主端探测：${if (state.primaryOnlineReachable) "在线" else "不可达"} · 隧道：${if (nodeRuntime.tunnel.running) "开启" else "关闭休眠"}",
                    style = MaterialTheme.typography.labelSmall,
                    color = AdminMuted
                )
                Text(
                    text = "临时缓存：${nodeRuntime.standbyBufferedMessages} 条",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = if (nodeRuntime.standbyBufferedMessages > 0) Color(0xFFB45309) else AdminTeal
                )
            }
            if (nodeRuntime.lastFailbackMigratedCount > 0) {
                Text(
                    text = "最近主端恢复已回传迁移 ${nodeRuntime.lastFailbackMigratedCount} 条临时消息，并清空备用缓存与关闭备用隧道。",
                    style = MaterialTheme.typography.labelSmall,
                    color = AdminTeal
                )
            }
            if (state.adminRole == "standby") {
                OutlinedButton(
                    onClick = { adminViewModel.syncMetadataFromPrimaryNow() },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.Sync, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("立即同步主端元数据（不含历史消息）")
                }
            }
        }
    }
}
