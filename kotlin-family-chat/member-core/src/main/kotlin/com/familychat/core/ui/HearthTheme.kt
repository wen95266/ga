package com.familychat.core.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.ChatBubble
import androidx.compose.material.icons.filled.Contacts
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp

internal val BrandTeal = Color(0xFF0F6E63)
internal val BrandTealSoft = Color(0xFFE3F3F0)
internal val PaperBg = Color(0xFFF6F7F5)
internal val Hairline = Color(0xFFE1E5E0)
internal val InkDark = Color(0xFF111827)
internal val MutedInk = Color(0xFF5D6660)

internal val HearthLightColors = lightColorScheme(
    primary = BrandTeal,
    onPrimary = Color.White,
    secondary = Color(0xFF1E3A5F),
    background = PaperBg,
    surface = Color.White,
    onBackground = InkDark,
    onSurface = InkDark
)

internal enum class MemberTab(val label: String, val icon: ImageVector) {
    CHAT("聊天", Icons.Default.ChatBubble),
    CONTACTS("联系人", Icons.Default.Contacts),
    AI_STUDIO("AI 工坊", Icons.Default.AutoAwesome),
    PROFILE("设置", Icons.Default.Settings)
}

internal fun formatMemberRetentionLabel(minutes: Int): String = when {
    minutes <= 0 -> "关闭"
    minutes < 60 -> "${minutes}分钟"
    minutes < 24 * 60 -> "${minutes / 60}小时"
    else -> "${minutes / (24 * 60)}天"
}

@Composable
internal fun AppLockUnlockPane(
    uiState: MemberNodeUiState,
    viewModel: MemberNodeViewModel
) {
    var pinInput by remember { mutableStateOf("") }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Card(
            colors = CardDefaults.cardColors(containerColor = Color.White),
            border = BorderStroke(1.dp, Hairline),
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Lock, contentDescription = null, tint = BrandTeal)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "输入本机应用锁密码",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                }
                Text(
                    text = "当前成员身份「${uiState.currentUser?.displayName.orEmpty()}」已通过 tsnet 专线就绪，验证本机应用锁即可进入聊天。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MutedInk
                )
                OutlinedTextField(
                    value = pinInput,
                    onValueChange = { pinInput = it },
                    label = { Text("本机应用锁密码") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Button(
                    onClick = {
                        viewModel.unlockWithAppLock(pinInput)
                        pinInput = ""
                    },
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("解锁进入聊天")
                }
                TextButton(
                    onClick = { viewModel.logout() },
                    modifier = Modifier.align(Alignment.End)
                ) {
                    Text("清除凭证并重新输入授权码入网", color = MutedInk)
                }
            }
        }
    }
}
