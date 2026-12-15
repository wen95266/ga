package com.familychat.admin.ui

import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.familychat.admin.network.ManagerPortalClient
import com.familychat.admin.network.TailscaleAdminClient
import com.familychat.admin.network.TailscaleDevice
import com.familychat.core.network.ChatApiClient
import com.familychat.core.security.ServerKeystoreBox
import com.familychat.core.service.HearthMemberService
import com.familychat.shared.AdminMetadataSnapshot
import com.familychat.shared.AdminOverviewDto
import com.familychat.shared.AdminSyncBundle
import com.familychat.shared.AuthorizedPhoneDto
import com.familychat.shared.CryptoBox
import com.familychat.shared.HaMigrateMessagesRequest
import com.familychat.shared.HearthProtocol
import com.familychat.shared.MemberDto
import com.familychat.shared.MemberEnrollToken
import com.familychat.shared.RoomDto
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

data class AdminControlUiState(
    val loaded: Boolean = false,
    val otpActivated: Boolean = false,
    val activatingOtp: Boolean = false,
    val otpError: String? = null,

    // Primary / Standby Admin role ("primary" | "standby")
    val adminRole: String = "primary",
    val tailnet: String = "-",
    val clientId: String = "",
    val clientSecret: String = "",
    val apiKey: String = "",
    val controlUrl: String = "",
    val hostTsTarget: String = "",
    val fallbackDomain: String = "",
    val fallbackDomainsList: List<String> = emptyList(),
    val haSyncSecret: String = "",

    // HA Standby Monitor & Failover status
    val primaryOnlineReachable: Boolean = true,
    val standbyFailoverActive: Boolean = false,
    val haStatusText: String = "主备对等 · 不同步历史聊天记录",

    val loading: Boolean = false,
    val aclPushed: Boolean = false,
    val lastMintedEnrollCode: String = "",
    val lastMintedExpiresAt: String = "",
    val lastMintedIssuerRole: String = "",

    val devices: List<TailscaleDevice> = emptyList(),
    val localOverview: AdminOverviewDto? = null,
    val localMembers: List<MemberDto> = emptyList(),
    val localRooms: List<RoomDto> = emptyList(),
    val roomAutoCleanDays: Map<String, Int> = emptyMap(),
    val lastAuthorizedPhoneDto: AuthorizedPhoneDto? = null,
    val newJoinedAlert: String? = null,
    val notice: String? = null,
    val error: String? = null
) {
    val hasCredentials: Boolean
        get() = apiKey.isNotBlank() || (clientId.isNotBlank() && clientSecret.isNotBlank())
}

class AdminViewModel(application: Application) : AndroidViewModel(application) {
    private val appContext = application.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val apiClient = ChatApiClient()

    private val _uiState = MutableStateFlow(AdminControlUiState())
    val uiState: StateFlow<AdminControlUiState> = _uiState.asStateFlow()

    private var pollJob: Job? = null
    private var haMonitorJob: Job? = null
    private val seenDeviceIds = mutableSetOf<String>()

    init {
        loadLocalState()
    }

    private fun loadLocalState() {
        val activated = prefs.getBoolean(KEY_OTP_ACTIVATED, false)
        val role = prefs.getString(KEY_ADMIN_ROLE, "primary").orEmpty().ifBlank { "primary" }
        val tailnet = prefs.getString(KEY_TAILNET, "-").orEmpty().ifBlank { "-" }
        val clientId = prefs.getString(KEY_CLIENT_ID, "").orEmpty()
        val clientSecret = ServerKeystoreBox.unseal(prefs.getString(KEY_CLIENT_SECRET, ""))
        val apiKey = ServerKeystoreBox.unseal(prefs.getString(KEY_API_KEY, ""))
        val controlUrl = prefs.getString(KEY_CONTROL_URL, "").orEmpty()
        val hostTs = prefs.getString(KEY_HOST_TS_TARGET, "").orEmpty()
        val domain = prefs.getString(KEY_FALLBACK_DOMAIN, "").orEmpty()
        val extraFallbacksRaw = prefs.getString(KEY_FALLBACK_DOMAINS, "").orEmpty()
        val mergedDomains = HearthProtocol.mergeDomains(
            primary = domain,
            extra = extraFallbacksRaw.split(",", "\n").map { it.trim() }.filter { it.isNotBlank() }
        )
        val haSyncSecret = ServerKeystoreBox.unseal(prefs.getString(KEY_HA_SYNC_SECRET, ""))
        val seenCsv = prefs.getString(KEY_SEEN_DEVICES, "").orEmpty()
        if (seenCsv.isNotBlank()) {
            seenCsv.split(",").filter { it.isNotBlank() }.forEach { seenDeviceIds.add(it) }
        }

        _uiState.update {
            it.copy(
                loaded = true,
                otpActivated = activated,
                adminRole = role,
                tailnet = tailnet,
                clientId = clientId,
                clientSecret = clientSecret,
                apiKey = apiKey,
                controlUrl = controlUrl,
                hostTsTarget = hostTs,
                fallbackDomain = domain,
                fallbackDomainsList = mergedDomains,
                haSyncSecret = haSyncSecret,
                standbyFailoverActive = HearthMemberService.runtimeState.value.standbyFailoverActive
            )
        }
        refreshHaSecretFromService()
        refreshLocalGovernance()
        if (activated && (apiKey.isNotBlank() || (clientId.isNotBlank() && clientSecret.isNotBlank()))) {
            startDevicePolling()
        }
        if (role == "standby") {
            startHaMonitorLoop()
        }
    }

    private fun refreshHaSecretFromService() {
        viewModelScope.launch {
            repeat(15) {
                val svc = HearthMemberService.serviceInstance
                if (svc != null && HearthMemberService.runtimeState.value.running) {
                    val snap = runCatching { svc.exportHaMetadataSnapshot() }.getOrNull()
                    if (snap != null && snap.familyCipherKey.isNotBlank()) {
                        if (_uiState.value.haSyncSecret.isBlank() || _uiState.value.adminRole == "primary") {
                            prefs.edit().putString(KEY_HA_SYNC_SECRET, ServerKeystoreBox.seal(snap.familyCipherKey)).apply()
                            _uiState.update { it.copy(haSyncSecret = snap.familyCipherKey) }
                        }
                        return@launch
                    }
                }
                delay(400L)
            }
        }
    }

    fun activateWithOneTimePasscode(passcode: String) {
        val clean = passcode.trim()
        if (clean.length < 6) {
            _uiState.update { it.copy(otpError = "请输入至少 6 位管理端授权口令") }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(activatingOtp = true, otpError = null) }
            val label = "${Build.MANUFACTURER} ${Build.MODEL}".trim()
            ManagerPortalClient.verifyOneTimePasscode(clean, deviceLabel = label)
                .onSuccess {
                    prefs.edit().putBoolean(KEY_OTP_ACTIVATED, true).apply()
                    _uiState.update {
                        it.copy(activatingOtp = false, otpActivated = true, otpError = null)
                    }
                    if (_uiState.value.hasCredentials) {
                        startDevicePolling()
                    }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(activatingOtp = false, otpError = err.message ?: "授权口令校验失败")
                    }
                }
        }
    }

    fun switchRole(role: String) {
        val normalized = if (role == "standby") "standby" else "primary"
        prefs.edit().putString(KEY_ADMIN_ROLE, normalized).apply()
        val intent = Intent(appContext, HearthMemberService::class.java).apply {
            action = HearthMemberService.ACTION_SET_ADMIN_ROLE
            putExtra(HearthMemberService.EXTRA_ADMIN_ROLE, normalized)
        }
        HearthMemberService.dispatchAction(appContext, intent)

        if (normalized == "standby") {
            startHaMonitorLoop()
        } else {
            haMonitorJob?.cancel()
            haMonitorJob = null
        }

        _uiState.update {
            it.copy(
                adminRole = normalized,
                standbyFailoverActive = if (normalized == "primary") false else it.standbyFailoverActive,
                haStatusText = if (normalized == "primary") {
                    "主用管理端运行中（承担聊天记录存储与主隧道流量）"
                } else {
                    "备用管理端待命中（仅同步配置，不同步历史消息，主端掉线自动接管隧道）"
                },
                notice = if (normalized == "primary") "已切换为主用管理端（家主机/主控）" else "已切换为备用管理端（随身手机 · 主端在线期间不启隧道）"
            )
        }
    }

    fun saveFallbackDomains(primaryDomain: String, rawBackupDomains: String) {
        val trimmedPrimary = primaryDomain.trim()
        val resolvedPrimary = if (trimmedPrimary.isNotBlank()) HearthProtocol.resolveHttpsUrl(trimmedPrimary) else ""
        if (resolvedPrimary.isNotBlank() && !HearthProtocol.isValidDomainUrl(resolvedPrimary)) {
            _uiState.update { it.copy(error = "主 HTTPS 域名格式无效，请检查") }
            return
        }
        val extraList = rawBackupDomains
            .split(",", "\n", ";")
            .map { it.trim() }
            .filter { it.isNotBlank() }
        if (extraList.any { it.startsWith("http://", ignoreCase = true) }) {
            _uiState.update { it.copy(error = "兜底域名仅支持 HTTPS，禁止明文 HTTP") }
            return
        }
        val merged = HearthProtocol.mergeDomains(resolvedPrimary, extraList)

        prefs.edit()
            .putString(KEY_FALLBACK_DOMAIN, resolvedPrimary)
            .putString(KEY_FALLBACK_DOMAINS, merged.joinToString(","))
            .apply()

        val intent = Intent(appContext, HearthMemberService::class.java).apply {
            action = HearthMemberService.ACTION_SAVE_FALLBACK_DOMAINS
            putExtra(HearthMemberService.EXTRA_TUNNEL_DOMAIN, resolvedPrimary)
            putExtra(HearthMemberService.EXTRA_FALLBACK_DOMAINS, merged.joinToString(","))
        }
        HearthMemberService.dispatchAction(appContext, intent)

        _uiState.update {
            it.copy(
                fallbackDomain = resolvedPrimary,
                fallbackDomainsList = merged,
                notice = "已保存并向在线成员同步 ${merged.size} 个兜底域名"
            )
        }
    }

    fun saveAndStartTunnel(tunnelToken: String, tunnelDomain: String, standbySaveOnly: Boolean = false) {
        val cleanToken = tunnelToken.trim()
        val cleanDomain = tunnelDomain.trim()
        if (cleanToken.isBlank()) {
            _uiState.update { it.copy(error = "请先输入您的 Cloudflare Tunnel Token") }
            return
        }
        if (cleanDomain.startsWith("http://", ignoreCase = true)) {
            _uiState.update { it.copy(error = "隧道域名仅支持 HTTPS，禁止明文 HTTP") }
            return
        }
        val resolvedDomain = if (cleanDomain.isNotBlank()) HearthProtocol.resolveHttpsUrl(cleanDomain) else ""
        if (resolvedDomain.isNotBlank() && !HearthProtocol.isValidDomainUrl(resolvedDomain)) {
            _uiState.update { it.copy(error = "HTTPS 域名格式无效，请检查如 home.example.com") }
            return
        }

        val cur = _uiState.value
        val deferOnStandby = standbySaveOnly || (cur.adminRole == "standby" && !cur.standbyFailoverActive)
        val intent = Intent(appContext, HearthMemberService::class.java).apply {
            action = HearthMemberService.ACTION_SAVE_TUNNEL_CONFIG
            putExtra(HearthMemberService.EXTRA_TUNNEL_TOKEN, cleanToken)
            putExtra(HearthMemberService.EXTRA_TUNNEL_DOMAIN, resolvedDomain)
            putExtra(HearthMemberService.EXTRA_STANDBY_SAVE_ONLY, deferOnStandby)
        }
        HearthMemberService.dispatchAction(appContext, intent)
        if (resolvedDomain.isNotBlank()) {
            val merged = HearthProtocol.mergeDomains(resolvedDomain, _uiState.value.fallbackDomainsList)
            prefs.edit()
                .putString(KEY_FALLBACK_DOMAIN, resolvedDomain)
                .putString(KEY_FALLBACK_DOMAINS, merged.joinToString(","))
                .apply()
            _uiState.update {
                it.copy(fallbackDomain = resolvedDomain, fallbackDomainsList = merged)
            }
        }
        _uiState.update {
            it.copy(
                notice = if (deferOnStandby) {
                    "已加密保存备用管理端故障接管隧道配置（主管理端在线期间保持休眠，掉线后自动启动）"
                } else {
                    "正在启动 Cloudflare 隧道..."
                }
            )
        }
    }

    fun stopTunnel() {
        HearthMemberService.dispatchAction(
            appContext,
            Intent(appContext, HearthMemberService::class.java).apply {
                action = HearthMemberService.ACTION_STOP_TUNNEL
            }
        )
        _uiState.update { it.copy(notice = "已停止内网穿透隧道") }
    }

    private fun localHostTsnetProfileId(): String {
        val familyId = HearthMemberService.runtimeState.value.boundFamilyId.trim()
        return if (familyId.isNotBlank()) "host_$familyId" else "host_local"
    }

    fun joinTsnetNode(authKey: String, hostname: String, controlUrl: String = "") {
        val cleanKey = authKey.trim()
        if (cleanKey.isBlank()) {
            _uiState.update { it.copy(error = "请输入 Tailscale AuthKey (tskey-auth-...)") }
            return
        }
        val intent = Intent(appContext, HearthMemberService::class.java).apply {
            action = HearthMemberService.ACTION_JOIN_TSNET
            putExtra(HearthMemberService.EXTRA_TSNET_AUTH_KEY, cleanKey)
            putExtra(HearthMemberService.EXTRA_TSNET_HOSTNAME, hostname.trim().ifBlank { "hearth-admin" })
            putExtra(HearthMemberService.EXTRA_TSNET_CONTROL_URL, controlUrl.trim())
            putExtra(HearthMemberService.EXTRA_TSNET_PROFILE_ID, localHostTsnetProfileId())
        }
        HearthMemberService.dispatchAction(appContext, intent)
        _uiState.update { it.copy(notice = "正在将本机自建主节点接入您的 Tailscale tsnet 加密网络...") }
    }

    fun autoJoinAdminTsnet(hostname: String, controlUrl: String = "") {
        val cur = _uiState.value
        if (!cur.hasCredentials) {
            _uiState.update { it.copy(error = "请先在「成员与授权」保存 Tailscale OAuth 凭据或 API Key") }
            return
        }
        val resolvedControl = controlUrl.trim().ifBlank { cur.controlUrl }
        val resolvedHost = hostname.trim().ifBlank { "hearth-admin" }
        viewModelScope.launch {
            _uiState.update { it.copy(loading = true, error = null) }
            val bearer = TailscaleAdminClient.resolveBearer(cur.apiKey, cur.clientId, cur.clientSecret, resolvedControl)
                .getOrElse { err ->
                    _uiState.update { it.copy(loading = false, error = err.message ?: "无法获取 Tailscale 令牌") }
                    return@launch
                }
            val keyRes = TailscaleAdminClient.mintSingleUseMemberAuthKey(
                tailnet = cur.tailnet,
                bearer = bearer,
                expiryHours = 1,
                description = "HC-ADMIN-${System.currentTimeMillis() / 1000}",
                controlUrl = resolvedControl,
                tags = listOf("tag:hearth-admin")
            ).getOrElse { err ->
                _uiState.update { it.copy(loading = false, error = err.message ?: "自动签发管理节点 AuthKey 失败") }
                return@launch
            }
            _uiState.update { it.copy(loading = false) }
            joinTsnetNode(authKey = keyRes.key, hostname = resolvedHost, controlUrl = resolvedControl)
        }
    }

    fun resetTsnetIdentity() {
        HearthMemberService.dispatchAction(
            appContext,
            Intent(appContext, HearthMemberService::class.java).apply {
                action = HearthMemberService.ACTION_RESET_TSNET
                putExtra(HearthMemberService.EXTRA_TSNET_PROFILE_ID, localHostTsnetProfileId())
            }
        )
        _uiState.update { it.copy(notice = "已重置本机自建网络 tsnet 节点身份（不影响已加入的其他网络）") }
    }

    fun saveTailscaleCredentials(
        tailnet: String,
        clientId: String,
        clientSecret: String,
        apiKey: String,
        controlUrl: String,
        hostTsTarget: String,
        fallbackDomain: String,
        extraFallbackDomains: List<String> = _uiState.value.fallbackDomainsList
    ) {
        val cleanTailnet = tailnet.trim().ifBlank { "-" }
        val cleanCid = clientId.trim()
        val cleanSecret = clientSecret.trim()
        val cleanApiKey = apiKey.trim()
        val cleanControl = controlUrl.trim()
        val cleanHostTs = hostTsTarget.trim()
        val cleanDomain = fallbackDomain.trim()
        val mergedDomains = HearthProtocol.mergeDomains(cleanDomain, extraFallbackDomains)

        prefs.edit()
            .putString(KEY_TAILNET, cleanTailnet)
            .putString(KEY_CLIENT_ID, cleanCid)
            .putString(KEY_CLIENT_SECRET, ServerKeystoreBox.seal(cleanSecret))
            .putString(KEY_API_KEY, ServerKeystoreBox.seal(cleanApiKey))
            .putString(KEY_CONTROL_URL, cleanControl)
            .putString(KEY_HOST_TS_TARGET, cleanHostTs)
            .putString(KEY_FALLBACK_DOMAIN, cleanDomain)
            .putString(KEY_FALLBACK_DOMAINS, mergedDomains.joinToString(","))
            .apply()

        _uiState.update {
            it.copy(
                tailnet = cleanTailnet,
                clientId = cleanCid,
                clientSecret = cleanSecret,
                apiKey = cleanApiKey,
                controlUrl = cleanControl,
                hostTsTarget = cleanHostTs,
                fallbackDomain = cleanDomain,
                fallbackDomainsList = mergedDomains,
                notice = "Tailscale 管理凭据已加密保存至本机 Keystore",
                error = null
            )
        }
        if (_uiState.value.hasCredentials) {
            startDevicePolling()
        }
    }

    fun pushAclPolicy() {
        val cur = _uiState.value
        if (!cur.hasCredentials) {
            _uiState.update { it.copy(error = "请先填写并保存 Tailscale OAuth 凭据或 API Key") }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(loading = true, error = null) }
            val bearer = TailscaleAdminClient.resolveBearer(cur.apiKey, cur.clientId, cur.clientSecret, cur.controlUrl)
                .getOrElse { err ->
                    _uiState.update { it.copy(loading = false, error = err.message ?: "无法获取 Tailscale 令牌") }
                    return@launch
                }
            TailscaleAdminClient.pushHearthAclPolicy(cur.tailnet, bearer, cur.controlUrl)
                .onSuccess {
                    _uiState.update {
                        it.copy(
                            loading = false,
                            aclPushed = true,
                            notice = "ACL 安全隔离规则下发成功（tag:hearth-admin / tag:hearth-member）"
                        )
                    }
                }
                .onFailure { err ->
                    _uiState.update { it.copy(loading = false, error = err.message ?: "ACL 规则下发失败") }
                }
        }
    }

    fun mintSingleUseEnrollCode(expiryHours: Int = 24) {
        val cur = _uiState.value
        if (!cur.hasCredentials) {
            _uiState.update { it.copy(error = "请先在设置中填写并保存 Tailscale OAuth 凭据或 API Key") }
            return
        }
        val rt = HearthMemberService.runtimeState.value
        val resolvedTsTarget = cur.hostTsTarget.ifBlank {
            rt.tsnet.dnsName.ifBlank { rt.tsnet.tailscaleIp }
        }
        if (resolvedTsTarget.isBlank()) {
            _uiState.update {
                it.copy(error = "请先在「组网与设备」接入管理端 tsnet 节点，或填写聊天主机 tsnet 地址后再签发入网码")
            }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(loading = true, error = null) }
            val bearer = TailscaleAdminClient.resolveBearer(cur.apiKey, cur.clientId, cur.clientSecret, cur.controlUrl)
                .getOrElse { err ->
                    _uiState.update { it.copy(loading = false, error = err.message ?: "无法获取 Tailscale 令牌") }
                    return@launch
                }

            val roleLabel = if (cur.adminRole == "primary") "主用管理端" else "备用管理端"
            val keyRes = TailscaleAdminClient.mintSingleUseMemberAuthKey(
                tailnet = cur.tailnet,
                bearer = bearer,
                expiryHours = expiryHours,
                description = "HC-${cur.adminRole}-${System.currentTimeMillis() / 1000}",
                controlUrl = cur.controlUrl,
                tags = listOf("tag:hearth-member")
            ).getOrElse { err ->
                _uiState.update { it.copy(loading = false, error = err.message ?: "一次性 AuthKey 签发失败") }
                return@launch
            }

            val expiresAtMs = System.currentTimeMillis() + expiryHours * 3600_000L
            // Single-use HC2 code carries tsnet enrollment only (no tunnel domain required upfront);
            // if Admin configures tunnel/domains later, they are pushed automatically over tsnet.
            val token = MemberEnrollToken(
                v = 2,
                authKey = keyRes.key,
                tsTarget = resolvedTsTarget,
                domain = "",
                fallbackDomains = emptyList(),
                controlUrl = cur.controlUrl,
                familyId = rt.boundFamilyId,
                familyName = rt.familyName,
                issuedBy = cur.adminRole,
                expiresAt = expiresAtMs
            )
            val hc2Code = HearthProtocol.encodeMemberEnrollToken(token)
            _uiState.update {
                it.copy(
                    loading = false,
                    lastMintedEnrollCode = hc2Code,
                    lastMintedExpiresAt = keyRes.expires.ifBlank { "${expiryHours}小时内单次有效" },
                    lastMintedIssuerRole = roleLabel,
                    notice = "已签发纯 tsnet 单次入网码（后续配置隧道域名后将通过 tsnet 自动同步给成员端）"
                )
            }
        }
    }

    fun buildAdminSyncPayload(): String {
        val cur = _uiState.value
        val rt = HearthMemberService.runtimeState.value
        val primary = cur.fallbackDomain.ifBlank { rt.savedTunnelDomain }
        val allFallbacks = HearthProtocol.mergeDomains(primary, cur.fallbackDomainsList + rt.fallbackDomains)
        return HearthProtocol.encodeAdminSyncBundle(
            AdminSyncBundle(
                v = 1,
                tailnet = cur.tailnet,
                clientId = cur.clientId,
                clientSecret = cur.clientSecret,
                apiKey = cur.apiKey,
                controlUrl = cur.controlUrl,
                familyId = rt.boundFamilyId,
                familyName = rt.familyName,
                hostTsTarget = cur.hostTsTarget.ifBlank { rt.tsnet.dnsName.ifBlank { rt.tsnet.tailscaleIp } },
                fallbackDomain = primary,
                fallbackDomains = allFallbacks,
                haSyncSecret = cur.haSyncSecret,
                tunnelToken = rt.savedTunnelToken
            )
        )
    }

    fun importAdminSyncPayload(raw: String, switchToStandby: Boolean = true) {
        val bundle = HearthProtocol.decodeAdminSyncBundle(raw)
        if (bundle == null) {
            _uiState.update { it.copy(error = "无法识别的主备管理端同步码（需为 HCA1: 开头）") }
            return
        }
        val nextRole = if (switchToStandby) "standby" else _uiState.value.adminRole
        prefs.edit()
            .putString(KEY_ADMIN_ROLE, nextRole)
            .apply {
                if (bundle.haSyncSecret.isNotBlank()) {
                    putString(KEY_HA_SYNC_SECRET, ServerKeystoreBox.seal(bundle.haSyncSecret))
                }
            }
            .apply()
        val mergedDomains = HearthProtocol.mergeDomains(bundle.fallbackDomain, bundle.fallbackDomains)
        saveTailscaleCredentials(
            tailnet = bundle.tailnet,
            clientId = bundle.clientId,
            clientSecret = bundle.clientSecret,
            apiKey = bundle.apiKey,
            controlUrl = bundle.controlUrl,
            hostTsTarget = bundle.hostTsTarget,
            fallbackDomain = bundle.fallbackDomain,
            extraFallbackDomains = mergedDomains
        )
        if (bundle.familyId.isNotBlank() && bundle.haSyncSecret.isNotBlank()) {
            viewModelScope.launch {
                HearthMemberService.serviceInstance?.syncMemberIdentityForP2p(bundle.familyId, bundle.haSyncSecret)
            }
        }
        if (bundle.tunnelToken.isNotBlank()) {
            saveAndStartTunnel(
                tunnelToken = bundle.tunnelToken,
                tunnelDomain = bundle.fallbackDomain.ifBlank { mergedDomains.firstOrNull().orEmpty() },
                standbySaveOnly = (nextRole == "standby")
            )
        }
        if (switchToStandby) {
            switchRole("standby")
        }
        _uiState.update {
            it.copy(
                adminRole = nextRole,
                haSyncSecret = bundle.haSyncSecret.ifBlank { it.haSyncSecret },
                notice = "主备同步成功！已接管「${bundle.familyName.ifBlank { "家庭节点" }}」配置并开启轻量化热备（不同步聊天记录）"
            )
        }
        if (nextRole == "standby") {
            syncMetadataFromPrimaryNow()
        }
    }

    fun refreshDevices(silent: Boolean = false) {
        val cur = _uiState.value
        if (!cur.hasCredentials) return
        viewModelScope.launch {
            if (!silent) _uiState.update { it.copy(loading = true, error = null) }
            val bearer = TailscaleAdminClient.resolveBearer(cur.apiKey, cur.clientId, cur.clientSecret, cur.controlUrl)
                .getOrElse { err ->
                    if (!silent) _uiState.update { it.copy(loading = false, error = err.message ?: "刷新设备失败") }
                    return@launch
                }
            TailscaleAdminClient.listDevices(cur.tailnet, bearer, cur.controlUrl)
                .onSuccess { list ->
                    val freshAdditions = if (seenDeviceIds.isNotEmpty()) {
                        list.filter { it.id.isNotBlank() && it.id !in seenDeviceIds }
                    } else {
                        emptyList()
                    }
                    if (list.isNotEmpty()) {
                        val allIds = list.mapNotNull { it.id.takeIf(String::isNotBlank) }
                        seenDeviceIds.addAll(allIds)
                        prefs.edit().putString(KEY_SEEN_DEVICES, seenDeviceIds.joinToString(",")).apply()
                    }
                    val alertMsg = if (freshAdditions.isNotEmpty()) {
                        val latest = freshAdditions.first()
                        "新成员已入网：${latest.hostname.ifBlank { latest.name }} (${latest.primaryIp.ifBlank { "分配中" }})"
                    } else null

                    _uiState.update {
                        it.copy(
                            loading = false,
                            devices = list.sortedByDescending { d -> d.online },
                            newJoinedAlert = alertMsg ?: it.newJoinedAlert
                        )
                    }
                }
                .onFailure { err ->
                    if (!silent) {
                        _uiState.update { it.copy(loading = false, error = err.message ?: "查询组网设备失败") }
                    }
                }
        }
    }

    fun kickDevice(device: TailscaleDevice) {
        val cur = _uiState.value
        if (!cur.hasCredentials) return
        viewModelScope.launch {
            _uiState.update { it.copy(loading = true, error = null) }
            val bearer = TailscaleAdminClient.resolveBearer(cur.apiKey, cur.clientId, cur.clientSecret, cur.controlUrl)
                .getOrElse { err ->
                    _uiState.update { it.copy(loading = false, error = err.message ?: "获取令牌失败") }
                    return@launch
                }
            TailscaleAdminClient.deleteDevice(device.id, bearer, cur.controlUrl)
                .onSuccess {
                    seenDeviceIds.remove(device.id)
                    prefs.edit().putString(KEY_SEEN_DEVICES, seenDeviceIds.joinToString(",")).apply()
                    _uiState.update { state ->
                        state.copy(
                            loading = false,
                            devices = state.devices.filterNot { it.id == device.id },
                            notice = "已将「${device.hostname.ifBlank { device.name }}」强制踢出组网"
                        )
                    }
                }
                .onFailure { err ->
                    _uiState.update { it.copy(loading = false, error = err.message ?: "踢出设备失败") }
                }
        }
    }

    fun kickLocalChatMember(memberId: String, displayName: String) {
        HearthMemberService.dispatchAction(
            appContext,
            Intent(appContext, HearthMemberService::class.java).apply {
                action = HearthMemberService.ACTION_REMOVE_MEMBER
                putExtra(HearthMemberService.EXTRA_MEMBER_ID, memberId)
            }
        )
        _uiState.update { it.copy(notice = "已吊销本机聊天成员「$displayName」会话") }
    }

    fun acknowledgeNewMemberAlert() {
        _uiState.update { it.copy(newJoinedAlert = null) }
    }

    fun clearNotice() = _uiState.update { it.copy(notice = null) }
    fun clearError() = _uiState.update { it.copy(error = null) }
    fun clearOtpError() = _uiState.update { it.copy(otpError = null) }

    fun refreshLocalGovernance() {
        viewModelScope.launch {
            var svc = HearthMemberService.serviceInstance
            if (svc == null) {
                repeat(12) {
                    delay(250L)
                    svc = HearthMemberService.serviceInstance
                    if (svc != null) return@repeat
                }
            }
            val instance = svc ?: return@launch
            runCatching {
                val overview = instance.getAdminOverviewLocal()
                val members = instance.listMembersLocal()
                val rooms = instance.listRoomsLocal()
                val cleanDays = instance.getRoomAutoCleanMapLocal()
                _uiState.update {
                    it.copy(
                        localOverview = overview,
                        localMembers = members,
                        localRooms = rooms,
                        roomAutoCleanDays = cleanDays
                    )
                }
            }
        }
    }

    fun initializeLocalHostAdmin(
        adminAccount: String,
        displayName: String,
        password: String,
        familyName: String,
        onSuccessLogin: (String, String) -> Unit = { _, _ -> }
    ) {
        val cleanAcc = HearthProtocol.normalizePhone(adminAccount)
        if (cleanAcc.length < 3 || password.length < 4) {
            _uiState.update { it.copy(error = "管理员账号至少 3 位，密码至少 4 位") }
            return
        }
        val cleanName = displayName.trim().ifBlank { cleanAcc }
        viewModelScope.launch {
            _uiState.update { it.copy(loading = true, error = null) }
            val startIntent = Intent(appContext, HearthMemberService::class.java).apply {
                action = HearthMemberService.ACTION_START
                putExtra(HearthMemberService.EXTRA_PORT, HearthProtocol.DEFAULT_PORT)
            }
            HearthMemberService.dispatchAction(appContext, startIntent)
            var svc = HearthMemberService.serviceInstance
            if (svc == null) {
                repeat(16) {
                    delay(250L)
                    svc = HearthMemberService.serviceInstance
                    if (svc != null) return@repeat
                }
            }
            if (svc != null) {
                svc.saveLocalNodeAccountAndEnsureRunning(cleanAcc, cleanName, password, familyName.trim())
                    .onSuccess {
                        refreshLocalGovernance()
                        _uiState.update {
                            it.copy(loading = false, notice = "已初始化本机家庭管理员账号：$cleanName ($cleanAcc)")
                        }
                        onSuccessLogin(cleanAcc, password)
                    }
                    .onFailure { err ->
                        _uiState.update {
                            it.copy(loading = false, error = err.message ?: "初始化本机家庭管理员账号失败")
                        }
                    }
            } else {
                val intent = Intent(appContext, HearthMemberService::class.java).apply {
                    action = HearthMemberService.ACTION_SAVE_LOCAL_ADMIN
                    putExtra(HearthMemberService.EXTRA_PHONE, cleanAcc)
                    putExtra(HearthMemberService.EXTRA_DISPLAY_NAME, cleanName)
                    putExtra(HearthMemberService.EXTRA_PASSWORD, password)
                    putExtra(HearthMemberService.EXTRA_FAMILY_NAME, familyName.trim())
                }
                HearthMemberService.dispatchAction(appContext, intent)
                delay(1200L)
                refreshLocalGovernance()
                val rtErr = HearthMemberService.runtimeState.value.error
                _uiState.update {
                    if (rtErr != null) {
                        it.copy(loading = false, error = rtErr)
                    } else {
                        it.copy(loading = false, notice = "已初始化本机家庭管理员账号：$cleanName ($cleanAcc)")
                    }
                }
                if (rtErr == null) {
                    onSuccessLogin(cleanAcc, password)
                }
            }
        }
    }

    fun toggleRegistrationLock(locked: Boolean) {
        val svc = HearthMemberService.serviceInstance ?: run {
            _uiState.update { it.copy(error = "节点服务尚未就绪") }
            return
        }
        viewModelScope.launch {
            runCatching { svc.setRegistrationLockLocal(locked) }
                .onSuccess { overview ->
                    _uiState.update {
                        it.copy(
                            localOverview = overview,
                            notice = if (locked) "已锁定新成员名额，暂止未注册手机号接入" else "已开放新成员口令注册"
                        )
                    }
                }
                .onFailure { err ->
                    _uiState.update { it.copy(error = err.message ?: "切换注册锁定状态失败") }
                }
        }
    }

    fun authorizeMemberPhone(phone: String, note: String) {
        val svc = HearthMemberService.serviceInstance ?: run {
            _uiState.update { it.copy(error = "节点服务尚未就绪") }
            return
        }
        viewModelScope.launch {
            svc.authorizeMemberPhoneLocal(phone, note)
                .onSuccess { res ->
                    _uiState.update {
                        it.copy(
                            localOverview = res.overview,
                            lastAuthorizedPhoneDto = res.authorizedPhone,
                            notice = "已生成 16 位成员注册口令码"
                        )
                    }
                }
                .onFailure { err ->
                    _uiState.update { it.copy(error = err.message ?: "生成成员口令失败") }
                }
        }
    }

    fun revokeAuthorizedPhone(phone: String) {
        val svc = HearthMemberService.serviceInstance ?: return
        viewModelScope.launch {
            svc.revokeAuthorizedPhoneLocal(phone)
                .onSuccess { overview ->
                    val members = runCatching { svc.listMembersLocal() }.getOrDefault(_uiState.value.localMembers)
                    _uiState.update {
                        it.copy(
                            localOverview = overview,
                            localMembers = members,
                            lastAuthorizedPhoneDto = if (it.lastAuthorizedPhoneDto?.phone.equals(phone, ignoreCase = true)) null else it.lastAuthorizedPhoneDto,
                            notice = "已撤销「$phone」的授权与成员会话"
                        )
                    }
                }
                .onFailure { err ->
                    _uiState.update { it.copy(error = err.message ?: "撤销授权失败") }
                }
        }
    }

    fun updateRoomConfig(
        roomId: String,
        visibleToAll: Boolean,
        visibleMemberIds: List<String>,
        aiEnabled: Boolean
    ) {
        val svc = HearthMemberService.serviceInstance ?: return
        viewModelScope.launch {
            svc.updateRoomConfigLocal(roomId, visibleToAll, visibleMemberIds, aiEnabled)
                .onSuccess {
                    refreshLocalGovernance()
                    _uiState.update { it.copy(notice = "已更新频道成员权限与 AI 开关") }
                }
                .onFailure { err ->
                    _uiState.update { it.copy(error = err.message ?: "更新频道配置失败") }
                }
        }
    }

    fun createPrivateRoom(
        name: String,
        description: String,
        visibleMemberIds: List<String>,
        aiEnabled: Boolean
    ) {
        val svc = HearthMemberService.serviceInstance ?: return
        viewModelScope.launch {
            svc.createPrivateRoomLocal(
                name = name,
                description = description,
                visibleMemberIds = visibleMemberIds,
                aiEnabled = aiEnabled
            ).onSuccess { created ->
                refreshLocalGovernance()
                _uiState.update { it.copy(notice = "已创建私密频道「${created.name}」（仅存主管理端）") }
            }.onFailure { err ->
                _uiState.update { it.copy(error = err.message ?: "创建私密频道失败") }
            }
        }
    }

    fun deletePrivateRoom(roomId: String) {
        val svc = HearthMemberService.serviceInstance ?: return
        viewModelScope.launch {
            svc.deletePrivateRoomLocal(roomId)
                .onSuccess {
                    refreshLocalGovernance()
                    _uiState.update { it.copy(notice = "已删除私密频道及其服务器记录") }
                }
                .onFailure { err ->
                    _uiState.update { it.copy(error = err.message ?: "删除私密频道失败") }
                }
        }
    }

    fun setRoomAutoCleanDays(roomId: String, days: Int) {
        val svc = HearthMemberService.serviceInstance ?: return
        viewModelScope.launch {
            svc.setRoomAutoCleanDaysLocal(roomId, days)
                .onSuccess {
                    refreshLocalGovernance()
                    _uiState.update {
                        it.copy(notice = if (days > 0) "已设置每 $days 天自动清理该频道" else "已关闭该频道定时清理")
                    }
                }
                .onFailure { err ->
                    _uiState.update { it.copy(error = err.message ?: "设置定时清理失败") }
                }
        }
    }

    fun clearRoomMessages(roomId: String) {
        val svc = HearthMemberService.serviceInstance ?: return
        viewModelScope.launch {
            runCatching { svc.clearRoomMessagesLocal(roomId) }
                .onSuccess { count ->
                    refreshLocalGovernance()
                    _uiState.update { it.copy(notice = "已清空该频道 $count 条聊天记录") }
                }
                .onFailure { err ->
                    _uiState.update { it.copy(error = err.message ?: "清空频道消息失败") }
                }
        }
    }

    fun clearAllMessages() {
        val svc = HearthMemberService.serviceInstance ?: return
        viewModelScope.launch {
            runCatching { svc.clearAllMessagesLocal() }
                .onSuccess { count ->
                    refreshLocalGovernance()
                    _uiState.update { it.copy(notice = "已清空全站 $count 条聊天记录") }
                }
                .onFailure { err ->
                    _uiState.update { it.copy(error = err.message ?: "清空全部消息失败") }
                }
        }
    }

    fun resetMemberPin(memberId: String, newPin: String) {
        val svc = HearthMemberService.serviceInstance ?: return
        viewModelScope.launch {
            svc.resetMemberPinLocal(memberId, newPin)
                .onSuccess {
                    refreshLocalGovernance()
                    _uiState.update { it.copy(notice = "已重置成员登录密码，旧登录凭证已失效") }
                }
                .onFailure { err ->
                    _uiState.update { it.copy(error = err.message ?: "重置密码失败") }
                }
        }
    }

    fun removeMember(memberId: String) {
        val svc = HearthMemberService.serviceInstance ?: return
        viewModelScope.launch {
            svc.removeMemberLocal(memberId)
                .onSuccess {
                    refreshLocalGovernance()
                    _uiState.update { it.copy(notice = "已移除该家庭成员并踢出在线会话") }
                }
                .onFailure { err ->
                    _uiState.update { it.copy(error = err.message ?: "移除成员失败") }
                }
        }
    }

    fun syncMetadataFromPrimaryNow() {
        viewModelScope.launch {
            runHaSyncAndFailoverTick(manual = true)
        }
    }

    private fun startHaMonitorLoop() {
        haMonitorJob?.cancel()
        haMonitorJob = viewModelScope.launch {
            var consecutiveFailures = 0
            while (isActive) {
                if (_uiState.value.adminRole == "standby") {
                    val tickOk = runHaSyncAndFailoverTick(manual = false)
                    if (tickOk == true) {
                        consecutiveFailures = 0
                    } else if (tickOk == false) {
                        consecutiveFailures++
                        if (consecutiveFailures >= 2 && !_uiState.value.standbyFailoverActive) {
                            val svc = HearthMemberService.serviceInstance
                            svc?.setStandbyFailoverTunnelActive(true)
                            _uiState.update {
                                it.copy(
                                    primaryOnlineReachable = false,
                                    standbyFailoverActive = true,
                                    haStatusText = "主管理端掉线 · 备用端已自动开启隧道并临时缓存新消息",
                                    notice = "检测到家中主管理端离线，备用管理端已自动启动隧道接管成员与 iPhone 访问！"
                                )
                            }
                        }
                    }
                }
                delay(10_000L)
            }
        }
    }

    /**
     * Returns true if Primary reachable & synced, false if Primary unreachable, null if Standby tsnet not ready yet.
     */
    private suspend fun runHaSyncAndFailoverTick(manual: Boolean): Boolean? {
        val svc = HearthMemberService.serviceInstance ?: return null
        val ts = svc.accessTsnetManager()
        val tsState = ts.state.value
        if (!tsState.connected) {
            if (manual) _uiState.update { it.copy(error = "请先在「组网与设备」接入备用端 tsnet 节点") }
            return null
        }
        val cur = _uiState.value
        val rt = HearthMemberService.runtimeState.value
        val target = cur.hostTsTarget.ifBlank {
            tsState.peers.firstOrNull { peer ->
                peer.ip.isNotBlank() &&
                    peer.ip != tsState.tailscaleIp &&
                    peer.tags.contains("tag:hearth-admin")
            }?.ip.orEmpty()
        }
        if (target.isBlank()) {
            if (manual) _uiState.update { it.copy(error = "未配置主管理端 tsnet 地址，且暂无其他在线管理端节点") }
            return null
        }
        val normalizedTarget = if (":" in target) target else "$target:${HearthProtocol.DEFAULT_PORT}"
        val bridge = ts.openPeerBridge(normalizedTarget) ?: run {
            if (manual) _uiState.update { it.copy(error = "无法建立至主管理端的 tsnet 隧道桥接") }
            return false
        }
        val info = apiClient.fetchServerInfo(bridge).getOrNull() ?: run {
            if (manual) _uiState.update { it.copy(error = "主管理端当前不在线（未响应 tsnet 心跳）") }
            return false
        }
        val familyId = info.familyId.ifBlank { rt.boundFamilyId }
        val secret = cur.haSyncSecret.ifBlank {
            runCatching { svc.exportHaMetadataSnapshot().familyCipherKey }.getOrDefault("")
        }
        if (familyId.isNotBlank() && secret.isNotBlank()) {
            val syncProof = CryptoBox.hmacSha256Hex(secret, "ha-sync:$familyId")
            val snap = apiClient.fetchHaMetadata(bridge, syncProof).getOrNull()
            if (snap != null) {
                svc.applyHaMetadataSnapshot(snap)
            }
        }

        // Failback: if Standby had taken over while Primary was offline, migrate temp messages back & shut down Standby tunnel!
        if (rt.standbyFailoverActive || cur.standbyFailoverActive) {
            val buffered = svc.getBufferedMessagesForMigration()
            var migratedCount = 0
            if (buffered.isNotEmpty() && familyId.isNotBlank() && secret.isNotBlank()) {
                val migrateProof = CryptoBox.hmacSha256Hex(secret, "ha-migrate:$familyId:${buffered.size}")
                val res = apiClient.migrateMessagesToHost(
                    bridge,
                    HaMigrateMessagesRequest(
                        familyId = familyId,
                        messages = buffered,
                        authProof = migrateProof
                    )
                ).getOrNull()
                if (res != null) {
                    migratedCount = res.acceptedCount
                    svc.clearTemporaryStandbyMessages()
                }
            } else if (buffered.isEmpty()) {
                svc.clearTemporaryStandbyMessages()
            }
            svc.recordFailbackMigratedCount(migratedCount)
            svc.setStandbyFailoverTunnelActive(false)
            _uiState.update {
                it.copy(
                    primaryOnlineReachable = true,
                    standbyFailoverActive = false,
                    haStatusText = "主管理端已恢复上线 · 已回传 $migratedCount 条临时消息并关闭备用隧道",
                    notice = "主管理端已恢复！备用端已自动迁移 $migratedCount 条消息回主端并关闭备用隧道。"
                )
            }
        } else {
            if (rt.tunnel.running) {
                svc.setStandbyFailoverTunnelActive(false)
            }
            _uiState.update {
                it.copy(
                    primaryOnlineReachable = true,
                    standbyFailoverActive = false,
                    haStatusText = "主端在线 · 已同步成员/频道/域名元数据（不同步历史聊天记录）",
                    notice = if (manual) "已从主管理端同步最新配置（不含聊天记录）" else it.notice
                )
            }
        }
        return true
    }

    private fun startDevicePolling() {
        pollJob?.cancel()
        pollJob = viewModelScope.launch {
            while (isActive) {
                if (_uiState.value.otpActivated && _uiState.value.hasCredentials) {
                    refreshDevices(silent = true)
                }
                delay(10_000L)
            }
        }
    }

    override fun onCleared() {
        pollJob?.cancel()
        haMonitorJob?.cancel()
        apiClient.close()
        super.onCleared()
    }

    companion object {
        private const val PREFS_NAME = "hearth_admin_ctrl"
        private const val KEY_OTP_ACTIVATED = "otp_activated"
        private const val KEY_ADMIN_ROLE = "admin_role"
        private const val KEY_TAILNET = "tailnet"
        private const val KEY_CLIENT_ID = "client_id"
        private const val KEY_CLIENT_SECRET = "client_secret"
        private const val KEY_API_KEY = "api_key"
        private const val KEY_CONTROL_URL = "control_url"
        private const val KEY_HOST_TS_TARGET = "host_ts_target"
        private const val KEY_FALLBACK_DOMAIN = "fallback_domain"
        private const val KEY_FALLBACK_DOMAINS = "fallback_domains_list"
        private const val KEY_HA_SYNC_SECRET = "ha_sync_secret"
        private const val KEY_SEEN_DEVICES = "seen_device_ids"
    }
}
