package com.familychat.admin

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import com.familychat.admin.ui.AdminControlPanel
import com.familychat.admin.ui.AdminViewModel
import com.familychat.core.ui.HearthMemberRoot
import com.familychat.core.ui.MemberNodeViewModel
import com.familychat.shared.HearthProtocol

class AdminActivity : ComponentActivity() {
    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setFlags(
            WindowManager.LayoutParams.FLAG_SECURE,
            WindowManager.LayoutParams.FLAG_SECURE
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            setRecentsScreenshotEnabled(false)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(
                    this,
                    Manifest.permission.POST_NOTIFICATIONS
                ) != PackageManager.PERMISSION_GRANTED
            ) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }

        setContent {
            val adminViewModel: AdminViewModel = viewModel()
            val memberViewModel: MemberNodeViewModel = viewModel()
            val adminState by adminViewModel.uiState.collectAsState()
            val memberUiState by memberViewModel.uiState.collectAsState()

            if (!adminState.loaded) {
                Surface(modifier = Modifier.fillMaxSize(), color = Color(0xFFF6F7F5)) {
                    Box(contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = Color(0xFF0F6E63))
                    }
                }
            } else {
                HearthMemberRoot(
                    appTitle = when {
                        !adminState.otpActivated -> "HearthChat"
                        adminState.adminRole == "standby" -> "HearthChat (备用主控)"
                        else -> "HearthChat"
                    },
                    viewModel = memberViewModel,
                    adminAuthorized = adminState.otpActivated,
                    adminUnlockLoading = adminState.activatingOtp,
                    adminUnlockError = adminState.otpError,
                    onVerifyAdminOtp = { passcode -> adminViewModel.activateWithOneTimePasscode(passcode) },
                    onClearAdminOtpError = { adminViewModel.clearOtpError() },
                    adminConsoleContent = { snackbarHostState, onBackToSettings, onEnterLocalChat ->
                        val localBoundId = memberUiState.nodeRuntime.boundFamilyId
                        val localHostSavedAccKey = memberUiState.savedAccounts.firstOrNull {
                            it.isLocalHost || (localBoundId.isNotBlank() && it.expectedFamilyId.equals(localBoundId, ignoreCase = true))
                        }?.accountKey.orEmpty()
                        val isActiveInLocalHost = memberUiState.currentUser != null && (
                            memberUiState.isLocalHost ||
                                (localBoundId.isNotBlank() && memberUiState.expectedFamilyId.equals(localBoundId, ignoreCase = true))
                            )
                        AdminControlPanel(
                            adminViewModel = adminViewModel,
                            snackbarHostState = snackbarHostState,
                            isRemoteMemberSession = memberUiState.currentUser != null && !memberUiState.currentUser!!.isAdmin,
                            isActiveInLocalHost = isActiveInLocalHost,
                            localHostSavedAccountKey = localHostSavedAccKey,
                            onLocalAdminInitialized = { acc, pwd ->
                                memberViewModel.loginExistingNode(
                                    rawTargetOrBlank = "http://127.0.0.1:${HearthProtocol.DEFAULT_PORT}",
                                    accountPhone = acc,
                                    password = pwd
                                )
                                onEnterLocalChat()
                            },
                            onSwitchToLocalHost = { accKey ->
                                memberViewModel.switchAccount(accKey)
                                onEnterLocalChat()
                            },
                            onEnterLocalChat = onEnterLocalChat,
                            onBack = onBackToSettings
                        )
                    }
                )
            }
        }
    }
}

