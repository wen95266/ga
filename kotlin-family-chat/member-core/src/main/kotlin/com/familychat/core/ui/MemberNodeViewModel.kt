package com.familychat.core.ui

import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.LruCache
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.familychat.core.ai.AiCreativeEngine
import com.familychat.core.ai.ModelCatalog
import com.familychat.core.ai.ModelDownloadManager
import com.familychat.core.ai.OfflineAiEngine
import com.familychat.core.ai.OfflineModelSpec
import com.familychat.core.call.CallSignalEvent
import com.familychat.core.data.HearthNodeDatabase
import com.familychat.core.data.SavedSession
import com.familychat.core.data.SessionStore
import com.familychat.core.media.VideoCompressor
import com.familychat.core.network.ChatApiClient
import com.familychat.core.network.UnauthorizedSessionException
import com.familychat.core.security.AuthSecurity
import com.familychat.core.service.HearthMemberService
import com.familychat.shared.AuthResponse
import com.familychat.shared.ChangePinRequest
import com.familychat.shared.CryptoBox
import com.familychat.shared.HearthProtocol
import com.familychat.shared.LoginRequest
import com.familychat.shared.MemberDto
import com.familychat.shared.PasscodeAuthRequest
import com.familychat.shared.RoomDto
import com.familychat.shared.SendMessageRequest
import com.familychat.shared.ServerInfoDto
import com.familychat.shared.TsnetJoinRequest
import com.familychat.shared.WsClientFrame
import com.familychat.shared.WsServerFrame
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import javax.crypto.SecretKey

class MemberNodeViewModel(application: Application) : AndroidViewModel(application) {
    private val appContext = application.applicationContext
    private val sessionStore = SessionStore(application)
    private val apiClient = ChatApiClient()
    private val db = HearthNodeDatabase.getInstance(application)
    private val aiEngine = OfflineAiEngine.getInstance(application)
    private val creativeEngine = AiCreativeEngine(application)
    private val standaloneDownloadManager = ModelDownloadManager(application, viewModelScope)

    private val _uiState = MutableStateFlow(MemberNodeUiState())
    val uiState: StateFlow<MemberNodeUiState> = _uiState.asStateFlow()

    private val _callSignals = MutableSharedFlow<CallSignalEvent>(extraBufferCapacity = 64)
    val callSignals: SharedFlow<CallSignalEvent> = _callSignals.asSharedFlow()

    private var derivedKey: SecretKey? = null
    private var legacyDerivedKey: SecretKey? = null
    private var wsJob: Job? = null
    private var workspaceJob: Job? = null

    private val imageBitmapCache = object : LruCache<String, Bitmap>(16 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount.coerceAtLeast(1)
    }
    private val voiceBytesCache = object : LruCache<String, ByteArray>(8 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ByteArray): Int = value.size.coerceAtLeast(1)
    }

    private val callCoordinator = MemberCallCoordinator(
        scope = viewModelScope,
        apiClient = apiClient,
        uiState = _uiState,
        callSignals = _callSignals
    )
    private val chatPrivacyDelegate = MemberChatPrivacyDelegate(
        appContext = appContext,
        scope = viewModelScope,
        apiClient = apiClient,
        db = db,
        sessionStore = sessionStore,
        uiState = _uiState,
        derivedKeyProvider = { derivedKey },
        legacyDerivedKeyProvider = { legacyDerivedKey },
        clearMediaCachesCallback = { clearMediaCaches() }
    )
    private val aiDelegate = MemberAiDelegate(
        scope = viewModelScope,
        aiEngine = aiEngine,
        creativeEngine = creativeEngine,
        downloadManager = standaloneDownloadManager,
        uiState = _uiState
    )

    init {
        ensureNodeServiceStarted()
        observeRuntimeAndLocalAi()
        observeSavedAccounts()
        restoreSession()
        chatPrivacyDelegate.startAutoCleanScheduler()
    }

    private fun ensureNodeServiceStarted() {
        val intent = Intent(appContext, HearthMemberService::class.java).apply {
            action = HearthMemberService.ACTION_START
            putExtra(HearthMemberService.EXTRA_PORT, HearthProtocol.DEFAULT_PORT)
        }
        HearthMemberService.dispatchAction(appContext, intent)
    }

    private fun observeRuntimeAndLocalAi() {
        val (totalRam, _) = ModelCatalog.detectDeviceRamGb(appContext)
        val tier = ModelCatalog.recommendedTier(totalRam)
        _uiState.update {
            it.copy(
                deviceTotalRamGb = totalRam,
                recommendedTierLabel = tier.label,
                activeTextModelId = aiEngine.activeModelId
            )
        }

        viewModelScope.launch {
            HearthMemberService.runtimeState.collect { rt ->
                val selfIp = rt.tsnet.tailscaleIp
                val peerCnt = rt.tsnet.peers.count { it.online && it.ip.isNotBlank() && it.ip != selfIp }
                _uiState.update { cur ->
                    val useLocalRoom = cur.serverUrl.isBlank() || cur.serverUrl.startsWith("http://127.0.0.1")
                    cur.copy(
                        nodeRuntime = rt,
                        p2pPeerCount = peerCnt,
                        activeTextModelId = aiEngine.activeModelId ?: cur.activeTextModelId,
                        videoRoomState = if (useLocalRoom) rt.videoRoomState else cur.videoRoomState
                    )
                }
            }
        }
        viewModelScope.launch {
            var svc = HearthMemberService.serviceInstance
            while (svc == null && isActive) {
                delay(300L)
                svc = HearthMemberService.serviceInstance
            }
            svc?.accessChatEngine()?.p2pIncomingMessages?.collect { dto ->
                val isPrivateRoom = _uiState.value.rooms.firstOrNull { it.id == dto.roomId }?.isPrivate == true
                val expired = !isPrivateRoom && (chatPrivacyDelegate.cutoffForAutoClean()?.let { dto.createdAt < it } == true)
                val wiped = !isPrivateRoom && chatPrivacyDelegate.isWipedLocally(dto)
                if (expired || wiped) return@collect
                if (!isPrivateRoom) {
                    chatPrivacyDelegate.saveDistributedMessageLocally(dto)
                }
                val decrypted = chatPrivacyDelegate.decryptDto(dto)
                _uiState.update { cur ->
                    val updatedMsgs = if (cur.activeRoom?.id == decrypted.roomId &&
                        cur.messages.none { it.id == decrypted.id }
                    ) {
                        (cur.messages + decrypted).sortedBy { it.createdAt }
                    } else {
                        cur.messages
                    }
                    cur.copy(
                        messages = updatedMsgs,
                        p2pRelayActive = !cur.wsConnected,
                        activeTransportLabel = if (!cur.wsConnected) "tsnet 无中心 P2P 直连" else cur.activeTransportLabel
                    )
                }
            }
        }
        viewModelScope.launch {
            db.aiCreativeAssetDao().observeAll().collect { assets ->
                _uiState.update { it.copy(creativeAssets = assets) }
            }
        }
        viewModelScope.launch {
            standaloneDownloadManager.downloadedFiles.collect { files ->
                _uiState.update { it.copy(downloadedModels = files) }
            }
        }
        viewModelScope.launch {
            standaloneDownloadManager.downloadState.collect { st ->
                _uiState.update { it.copy(modelDownloadState = st) }
            }
        }
    }

    private fun observeSavedAccounts() {
        viewModelScope.launch {
            sessionStore.sessionFlow.collect { saved ->
                _uiState.update {
                    it.copy(
                        savedAccounts = saved.accounts,
                        activeAccountKey = saved.activeAccountKey,
                        tsnetProfileId = saved.tsnetProfileId.ifBlank { it.tsnetProfileId },
                        tsnetHostname = saved.tsnetHostname.ifBlank { it.tsnetHostname },
                        tsnetControlUrl = saved.tsnetControlUrl.ifBlank { it.tsnetControlUrl },
                        isLocalHost = saved.isLocalHost,
                        hasAppLock = saved.hasAppLock,
                        memoryOnlyChat = saved.memoryOnlyChat,
                        localAutoCleanMinutes = saved.localAutoCleanMinutes,
                        preferredNickname = saved.preferredNickname,
                        fallbackDomains = if (saved.fallbackDomains.isNotEmpty()) saved.fallbackDomains else it.fallbackDomains
                    )
                }
            }
        }
    }

    private fun buildRemoteTsnetProfileId(
        parsedFamilyId: String,
        tsTarget: String,
        authKey: String
    ): String {
        val raw = when {
            parsedFamilyId.isNotBlank() -> "net_$parsedFamilyId"
            tsTarget.isNotBlank() -> "net_$tsTarget"
            authKey.isNotBlank() -> "net_${AuthSecurity.sha256Hex(authKey).take(12)}"
            else -> "default"
        }
        return raw.replace(Regex("[^a-zA-Z0-9_.-]"), "_").take(48)
    }

    private suspend fun applyCipherKey(cipherKey: String, familyId: String) {
        if (cipherKey.isBlank()) {
            derivedKey = null
            legacyDerivedKey = null
            return
        }
        val (primaryKey, fallbackKey) = withContext(Dispatchers.Default) {
            CryptoBox.deriveKey(cipherKey, familyId) to
                if (familyId.isNotBlank()) CryptoBox.deriveLegacyKey(cipherKey) else null
        }
        derivedKey = primaryKey
        legacyDerivedKey = fallbackKey
    }

    private fun restoreSession() {
        viewModelScope.launch {
            val saved: SavedSession = sessionStore.sessionFlow.first()
            val seedOwnerKey = saved.activeAccountKey
                .ifBlank { "${saved.expectedFamilyId}:${saved.userId}" }
                .ifBlank { "default" }
            if (saved.memoryOnlyChat) {
                chatPrivacyDelegate.clearVolatileState(purgeDiskForOwnerKey = seedOwnerKey)
            } else if (saved.localAutoCleanMinutes > 0) {
                val cutoff = System.currentTimeMillis() - saved.localAutoCleanMinutes.toLong() * 60_000L
                db.clientLocalMessageDao().deleteOlderThanByOwner(seedOwnerKey, cutoff)
            }
            if (saved.token.isBlank()) {
                _uiState.update {
                    it.copy(
                        hasAppLock = saved.hasAppLock,
                        appLocked = false,
                        memoryOnlyChat = saved.memoryOnlyChat,
                        localAutoCleanMinutes = saved.localAutoCleanMinutes,
                        preferredNickname = saved.preferredNickname,
                        fallbackDomains = if (saved.fallbackDomains.isNotEmpty()) saved.fallbackDomains else it.fallbackDomains
                    )
                }
                return@launch
            }
            val activeSavedEntry = saved.accounts.firstOrNull { it.accountKey == saved.activeAccountKey }
            val restoreProfileId = saved.tsnetProfileId.ifBlank {
                if (saved.isLocalHost) "host_${saved.expectedFamilyId}" else ""
            }
            if (restoreProfileId.isNotBlank() || saved.tsnetTarget.isNotBlank()) {
                var svc = HearthMemberService.serviceInstance
                if (svc == null) {
                    repeat(12) {
                        delay(250L)
                        svc = HearthMemberService.serviceInstance
                        if (svc != null) return@repeat
                    }
                }
                if (svc != null && restoreProfileId.isNotBlank() &&
                    svc.accessTsnetManager().hasPersistedProfile(restoreProfileId) &&
                    (svc.accessTsnetManager().state.value.profileId != restoreProfileId ||
                        !svc.accessTsnetManager().state.value.connected)
                ) {
                    svc.switchTsnetProfile(
                        profileId = restoreProfileId,
                        hostname = saved.tsnetHostname,
                        controlUrl = saved.tsnetControlUrl
                    )
                }
                repeat(16) {
                    val s = HearthMemberService.serviceInstance
                    val ts = s?.accessTsnetManager()?.state?.value
                    if (ts != null && ts.connected &&
                        (restoreProfileId.isBlank() || ts.profileId == restoreProfileId)
                    ) {
                        return@repeat
                    }
                    delay(400L)
                }
            }
            val isLocalHostAccount = saved.isLocalHost || saved.serverUrl.startsWith("http://127.0.0.1")
            val (endpoint, label) = if (isLocalHostAccount) {
                "http://127.0.0.1:${HearthProtocol.DEFAULT_PORT}" to "本机自建节点"
            } else {
                resolvePreferredBaseUrl(
                    tsTarget = saved.tsnetTarget,
                    primaryUrl = saved.serverUrl,
                    fallbackDomains = saved.fallbackDomains,
                    expectedFamilyId = saved.expectedFamilyId
                )
            }
            if (endpoint.isBlank()) return@launch
            applyCipherKey(saved.familyPassphrase, saved.expectedFamilyId)
            HearthMemberService.serviceInstance?.syncMemberIdentityForP2p(
                saved.expectedFamilyId,
                saved.familyPassphrase
            )
            val fallbackServerInfo = if (saved.expectedFamilyId.isNotBlank() || activeSavedEntry != null) {
                ServerInfoDto(
                    familyId = saved.expectedFamilyId,
                    familyName = activeSavedEntry?.familyName?.ifBlank { saved.expectedFamilyId } ?: "HearthChat",
                    memberCount = 0,
                    roomCount = 0,
                    adminRegistered = true,
                    authorizedAdminAccount = saved.authorizedAccount,
                    primaryDomain = saved.serverUrl,
                    fallbackDomains = saved.fallbackDomains
                )
            } else null
            _uiState.update {
                it.copy(
                    serverUrl = endpoint,
                    fallbackDomains = HearthProtocol.mergeDomains(endpoint, saved.fallbackDomains),
                    tsnetTarget = saved.tsnetTarget,
                    tsnetProfileId = restoreProfileId,
                    tsnetHostname = saved.tsnetHostname,
                    tsnetControlUrl = saved.tsnetControlUrl,
                    isLocalHost = isLocalHostAccount,
                    expectedFamilyId = saved.expectedFamilyId,
                    familyPassphrase = saved.familyPassphrase,
                    serverInfo = it.serverInfo ?: fallbackServerInfo,
                    token = saved.token,
                    hasAppLock = saved.hasAppLock,
                    appLocked = saved.hasAppLock,
                    memoryOnlyChat = saved.memoryOnlyChat,
                    localAutoCleanMinutes = saved.localAutoCleanMinutes,
                    preferredNickname = saved.preferredNickname.ifBlank { saved.displayName },
                    activeTransportLabel = label,
                    currentUser = MemberDto(
                        id = saved.userId,
                        displayName = saved.displayName,
                        roleLabel = saved.roleLabel,
                        phone = saved.phone,
                        online = true,
                        isAdmin = saved.isAdmin
                    )
                )
            }
            loadWorkspaceAndConnect()
        }
    }

    private suspend fun resolvePreferredBaseUrl(
        tsTarget: String,
        primaryUrl: String,
        fallbackDomains: List<String> = emptyList(),
        expectedFamilyId: String = ""
    ): Pair<String, String> {
        val svc = HearthMemberService.serviceInstance
        if (tsTarget.isNotBlank() && svc != null && svc.accessTsnetManager().state.value.connected) {
            val bridge = svc.accessTsnetManager().openPeerBridge(tsTarget)
            if (!bridge.isNullOrBlank()) {
                return bridge to "家庭加密通道"
            }
        }
        if (primaryUrl.startsWith("http://127.0.0.1")) {
            return primaryUrl to "本机节点服务"
        }
        val candidates = HearthProtocol.mergeDomains(primaryUrl, fallbackDomains)
        if (candidates.isNotEmpty()) {
            val probed = apiClient.probeFirstReachableDomain(candidates, expectedFamilyId).getOrNull()
            if (probed != null) {
                val (reachableUrl, _) = probed
                val isPrimary = reachableUrl.equals(candidates.first(), ignoreCase = true)
                return reachableUrl to if (isPrimary) "主用 HTTPS 域名" else "兜底备用域名"
            }
            val localUrl = "http://127.0.0.1:${HearthProtocol.DEFAULT_PORT}"
            val localInfo = apiClient.fetchServerInfo(localUrl).getOrNull()
            if (localInfo != null && localInfo.adminRegistered &&
                (expectedFamilyId.isBlank() || localInfo.familyId.equals(expectedFamilyId, ignoreCase = true))
            ) {
                return localUrl to "本机家庭节点"
            }
            return candidates.first() to "已存储主域名"
        }
        return "" to "未连接"
    }

    fun enrollMemberWithTsnetCode(
        rawCode: String,
        displayName: String,
        appLockPin: String = ""
    ) {
        val parsed = runCatching { HearthProtocol.parseConnectTarget(rawCode) }.getOrElse { err ->
            _uiState.update { it.copy(error = err.message ?: "无法识别的一次性 tsnet 授权码") }
            return
        }
        val localRt = _uiState.value.nodeRuntime
        val localBoundId = localRt.boundFamilyId.trim()
        if (localRt.authorizedAdminAccount.isNotBlank() &&
            localBoundId.isNotBlank() &&
            parsed.familyId.isNotBlank() &&
            parsed.familyId.equals(localBoundId, ignoreCase = true)
        ) {
            _uiState.update {
                it.copy(
                    error = "该授权码属于本机已自建的网络，不能在同一网络内再以成员身份重复占名额；如需加入其他人的网络圈，请粘贴对方发放的 HC2: 授权码。"
                )
            }
            return
        }
        val cleanName = displayName.trim().ifBlank { _uiState.value.preferredNickname.trim() }
        val cleanPin = appLockPin.trim()
        if (parsed.tailscaleAuthKey.isBlank()) {
            _uiState.update { it.copy(error = "请粘贴管理端签发的一次性 tsnet 授权码（HC2: 或 tskey-auth-）") }
            return
        }
        if (cleanName.length < 2) {
            _uiState.update { it.copy(error = "请先填写至少 2 个字的个人聊天昵称（可在上方「我的昵称」设置）") }
            return
        }
        if (cleanPin.isNotBlank() && cleanPin.length < 4) {
            _uiState.update { it.copy(error = "若设置本机应用锁密码，至少需要 4 位") }
            return
        }

        val targetProfileId = buildRemoteTsnetProfileId(
            parsedFamilyId = parsed.familyId,
            tsTarget = parsed.tsnetTarget,
            authKey = parsed.tailscaleAuthKey
        )

        viewModelScope.launch {
            _uiState.update { it.copy(loading = true, error = null) }
            sessionStore.setPreferredNickname(cleanName)

            val joinIntent = Intent(appContext, HearthMemberService::class.java).apply {
                action = HearthMemberService.ACTION_JOIN_TSNET
                putExtra(HearthMemberService.EXTRA_TSNET_PROFILE_ID, targetProfileId)
                putExtra(HearthMemberService.EXTRA_TSNET_AUTH_KEY, parsed.tailscaleAuthKey)
                putExtra(HearthMemberService.EXTRA_TSNET_HOSTNAME, cleanName)
                putExtra(HearthMemberService.EXTRA_TSNET_CONTROL_URL, parsed.controlUrl)
            }
            HearthMemberService.dispatchAction(appContext, joinIntent)
            repeat(40) {
                val ts = HearthMemberService.runtimeState.value.tsnet
                val matchingProfile = ts.profileId == targetProfileId || targetProfileId == "default"
                if (matchingProfile && (ts.connected || !ts.error.isNullOrBlank())) return@repeat
                delay(500L)
            }

            var targetUrl = ""
            var resolvedTsTarget = parsed.tsnetTarget
            var serverInfo: ServerInfoDto? = null
            val svc = HearthMemberService.serviceInstance

            if (svc != null && svc.accessTsnetManager().state.value.connected &&
                svc.accessTsnetManager().state.value.profileId == targetProfileId
            ) {
                val tsState = svc.accessTsnetManager().state.value
                val peerCandidates = buildList {
                    if (parsed.tsnetTarget.isNotBlank()) add(parsed.tsnetTarget)
                    tsState.peers
                        .filter { it.online && (it.dnsName.isNotBlank() || it.ip.isNotBlank()) }
                        .sortedByDescending { p -> p.tags.any { t -> t.contains("admin", ignoreCase = true) } }
                        .forEach { p -> add(p.dnsName.ifBlank { p.ip }) }
                }.distinct()

                for (attempt in 0 until 6) {
                    for (candidateTarget in peerCandidates) {
                        val bridge = svc.accessTsnetManager().openPeerBridge(candidateTarget)
                        if (!bridge.isNullOrBlank()) {
                            val bridgeInfo = apiClient.fetchServerInfo(bridge).getOrNull()
                            if (bridgeInfo != null) {
                                targetUrl = bridge
                                resolvedTsTarget = candidateTarget
                                serverInfo = bridgeInfo
                                break
                            }
                        }
                    }
                    if (serverInfo != null) break
                    delay(500L)
                }
            }

            val resolvedInfo = serverInfo ?: run {
                val tsErr = HearthMemberService.runtimeState.value.tsnet.error
                _uiState.update {
                    it.copy(
                        loading = false,
                        error = tsErr ?: "tsnet 直连管理端超时，请确认一次性授权码未失效且管理端在线"
                    )
                }
                return@launch
            }

            val resolvedFamilyId = resolvedInfo.familyId.ifBlank { parsed.familyId }
            val latestRt = _uiState.value.nodeRuntime
            if (latestRt.authorizedAdminAccount.isNotBlank() &&
                latestRt.boundFamilyId.isNotBlank() &&
                resolvedFamilyId.equals(latestRt.boundFamilyId, ignoreCase = true)
            ) {
                svc?.accessTsnetManager()?.resetIdentityAndStop(targetProfileId)
                _uiState.update {
                    it.copy(
                        loading = false,
                        error = "检测到该授权码属于本机自建网络，已自动拦截以防止同一网络内占两个名额。"
                    )
                }
                return@launch
            }
            val mergedFallbacks = HearthProtocol.mergeDomains(
                primary = resolvedInfo.primaryDomain.ifBlank { parsed.serverUrl },
                extra = parsed.fallbackDomains + resolvedInfo.fallbackDomains + _uiState.value.fallbackDomains
            )

            val authResp = apiClient.tsnetJoin(
                baseUrl = targetUrl,
                request = TsnetJoinRequest(
                    tsnetAuthKey = parsed.tailscaleAuthKey,
                    displayName = cleanName,
                    roleLabel = "成员",
                    expectedFamilyId = resolvedFamilyId
                )
            ).getOrElse { err ->
                _uiState.update {
                    it.copy(
                        loading = false,
                        fallbackDomains = mergedFallbacks,
                        error = err.message ?: "成员入网验证失败，请确认授权码有效"
                    )
                }
                return@launch
            }

            val finalHasAppLock = if (cleanPin.isNotBlank()) {
                sessionStore.setAppLockPin(cleanPin)
                true
            } else {
                sessionStore.sessionFlow.first().hasAppLock
            }
            completeAuthSession(
                targetUrl = targetUrl,
                httpsPrimary = resolvedInfo.primaryDomain.ifBlank { parsed.serverUrl },
                fallbackDomains = mergedFallbacks,
                tsTarget = resolvedTsTarget,
                tsnetProfileId = targetProfileId,
                tsnetHostname = cleanName,
                tsnetControlUrl = parsed.controlUrl,
                isLocalHost = false,
                transportLabel = "tsnet 家庭专线",
                info = resolvedInfo,
                authResp = authResp,
                hasAppLock = finalHasAppLock
            )
        }
    }

    fun enrollWithCodeOrDomain(
        rawCodeOrDomain: String,
        accountPhone: String,
        displayName: String,
        password: String,
        memberPasscode: String = ""
    ) {
        val parsed = runCatching { HearthProtocol.parseConnectTarget(rawCodeOrDomain) }.getOrElse { err ->
            _uiState.update { it.copy(error = err.message ?: "无法识别的连接链接或域名格式") }
            return
        }
        val localRt = _uiState.value.nodeRuntime
        if (localRt.authorizedAdminAccount.isNotBlank() &&
            localRt.boundFamilyId.isNotBlank() &&
            parsed.familyId.isNotBlank() &&
            parsed.familyId.equals(localRt.boundFamilyId, ignoreCase = true)
        ) {
            _uiState.update {
                it.copy(
                    error = "该连接口令属于本机已自建的网络，不能在同一网络内以成员身份重复占名额。"
                )
            }
            return
        }
        val cleanPhone = HearthProtocol.normalizePhone(accountPhone)
        val cleanName = displayName.trim()
        val cleanPasscode = HearthProtocol.normalizePasscode(memberPasscode)
        if (cleanPhone.length < 3 || password.length < 4) {
            _uiState.update { it.copy(error = "请输入至少 3 位账号/手机号与至少 4 位密码") }
            return
        }

        val targetProfileId = if (parsed.tailscaleAuthKey.isNotBlank()) {
            buildRemoteTsnetProfileId(
                parsedFamilyId = parsed.familyId,
                tsTarget = parsed.tsnetTarget,
                authKey = parsed.tailscaleAuthKey
            )
        } else {
            ""
        }

        viewModelScope.launch {
            _uiState.update { it.copy(loading = true, error = null) }

            if (parsed.tailscaleAuthKey.isNotBlank()) {
                val joinIntent = Intent(appContext, HearthMemberService::class.java).apply {
                    action = HearthMemberService.ACTION_JOIN_TSNET
                    putExtra(HearthMemberService.EXTRA_TSNET_PROFILE_ID, targetProfileId)
                    putExtra(HearthMemberService.EXTRA_TSNET_AUTH_KEY, parsed.tailscaleAuthKey)
                    putExtra(HearthMemberService.EXTRA_TSNET_HOSTNAME, cleanName.ifBlank { cleanPhone })
                    putExtra(HearthMemberService.EXTRA_TSNET_CONTROL_URL, parsed.controlUrl)
                }
                HearthMemberService.dispatchAction(appContext, joinIntent)
                repeat(40) {
                    val ts = HearthMemberService.runtimeState.value.tsnet
                    val matchingProfile = ts.profileId == targetProfileId || targetProfileId == "default"
                    if (matchingProfile && (ts.connected || !ts.error.isNullOrBlank())) return@repeat
                    delay(500L)
                }
            }

            val existingFallbacks = _uiState.value.fallbackDomains
            val allCandidateDomains = HearthProtocol.mergeDomains(
                primary = parsed.serverUrl,
                extra = parsed.fallbackDomains + existingFallbacks
            )

            if (allCandidateDomains.isNotEmpty()) {
                sessionStore.saveFallbackDomains(
                    primaryDomain = parsed.serverUrl,
                    domains = allCandidateDomains,
                    replaceAll = false
                )
            }

            var targetUrl = ""
            var transportLabel = "HTTPS 域名"
            var serverInfo: ServerInfoDto? = null

            val svc = HearthMemberService.serviceInstance
            if (parsed.tsnetTarget.isNotBlank() && svc != null && svc.accessTsnetManager().state.value.connected) {
                repeat(6) {
                    val bridge = svc.accessTsnetManager().openPeerBridge(parsed.tsnetTarget)
                    if (!bridge.isNullOrBlank()) {
                        val bridgeInfo = apiClient.fetchServerInfo(bridge).getOrNull()
                        if (bridgeInfo != null) {
                            targetUrl = bridge
                            transportLabel = "tsnet 家庭专线"
                            serverInfo = bridgeInfo
                            return@repeat
                        }
                    }
                    delay(500L)
                }
            }

            if (serverInfo == null) {
                if (allCandidateDomains.isEmpty()) {
                    val tsErr = HearthMemberService.runtimeState.value.tsnet.error
                    _uiState.update {
                        it.copy(
                            loading = false,
                            error = tsErr ?: "tsnet 直连管理端超时，请确认管理端节点在线且 ACL 已放行"
                        )
                    }
                    return@launch
                }
                val probed = apiClient.probeFirstReachableDomain(allCandidateDomains, parsed.familyId).getOrElse { err ->
                    _uiState.update {
                        it.copy(
                            loading = false,
                            fallbackDomains = allCandidateDomains,
                            error = "所有已配置域名均无法连接：${err.message ?: "请检查网络或补充备用域名"}"
                        )
                    }
                    return@launch
                }
                targetUrl = probed.first
                serverInfo = probed.second
                transportLabel = if (targetUrl.equals(allCandidateDomains.firstOrNull(), ignoreCase = true)) {
                    "主用 HTTPS 域名"
                } else {
                    "自动切换兜底域名"
                }
            }

            val resolvedFamilyId = serverInfo.familyId.ifBlank { parsed.familyId }
            val latestRt = _uiState.value.nodeRuntime
            if (latestRt.authorizedAdminAccount.isNotBlank() &&
                latestRt.boundFamilyId.isNotBlank() &&
                resolvedFamilyId.equals(latestRt.boundFamilyId, ignoreCase = true)
            ) {
                if (targetProfileId.isNotBlank()) {
                    svc?.accessTsnetManager()?.resetIdentityAndStop(targetProfileId)
                }
                _uiState.update {
                    it.copy(
                        loading = false,
                        error = "检测到该网络属于本机自建网络，不可在同一网络内再以成员账号登录（避免占双名额）。"
                    )
                }
                return@launch
            }
            val mergedFallbacks = HearthProtocol.mergeDomains(
                primary = serverInfo.primaryDomain.ifBlank { parsed.serverUrl.ifBlank { targetUrl } },
                extra = allCandidateDomains + serverInfo.fallbackDomains
            )

            val authResult = if (cleanPasscode.isNotBlank()) {
                apiClient.passcodeLogin(
                    baseUrl = targetUrl,
                    request = PasscodeAuthRequest(
                        phone = cleanPhone,
                        passcode = cleanPasscode,
                        displayName = cleanName.ifBlank { cleanPhone },
                        password = password,
                        roleLabel = "成员",
                        expectedFamilyId = resolvedFamilyId
                    )
                )
            } else {
                apiClient.login(
                    baseUrl = targetUrl,
                    request = LoginRequest(
                        displayName = cleanName.ifBlank { cleanPhone },
                        account = cleanPhone,
                        pin = password,
                        expectedFamilyId = resolvedFamilyId
                    )
                )
            }

            val authResp = authResult.getOrElse { err ->
                _uiState.update { s ->
                    s.copy(
                        loading = false,
                        fallbackDomains = mergedFallbacks,
                        error = err.message ?: "登录失败，首次加入请填写管理员发放的 16 位成员口令"
                    )
                }
                return@launch
            }

            completeAuthSession(
                targetUrl = targetUrl,
                httpsPrimary = serverInfo.primaryDomain.ifBlank { parsed.serverUrl.ifBlank { targetUrl } },
                fallbackDomains = mergedFallbacks,
                tsTarget = parsed.tsnetTarget,
                tsnetProfileId = targetProfileId,
                tsnetHostname = cleanName.ifBlank { cleanPhone },
                tsnetControlUrl = parsed.controlUrl,
                isLocalHost = false,
                transportLabel = transportLabel,
                info = serverInfo,
                authResp = authResp
            )
        }
    }

    fun initializeAndLoginLocalNode(
        account: String,
        displayName: String,
        password: String,
        familyName: String
    ) {
        val cleanAcc = HearthProtocol.normalizePhone(account)
        val cleanName = displayName.trim().ifBlank { cleanAcc }
        if (cleanAcc.length < 3 || password.length < 4) {
            _uiState.update { it.copy(error = "请输入至少 3 位账号与至少 4 位密码") }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(loading = true, error = null) }
            ensureNodeServiceStarted()
            HearthMemberService.serviceInstance?.clearRuntimeError()

            var svc = HearthMemberService.serviceInstance
            if (svc == null) {
                repeat(16) {
                    delay(250L)
                    svc = HearthMemberService.serviceInstance
                    if (svc != null) return@repeat
                }
            }

            if (svc != null) {
                val initRes = svc.saveLocalNodeAccountAndEnsureRunning(
                    adminAccount = cleanAcc,
                    displayName = cleanName,
                    password = password,
                    familyName = familyName
                )
                initRes.onFailure { err ->
                    _uiState.update {
                        it.copy(loading = false, error = err.message ?: "本机家庭节点初始化失败")
                    }
                    return@launch
                }
            } else {
                val intent = Intent(appContext, HearthMemberService::class.java).apply {
                    action = HearthMemberService.ACTION_SAVE_LOCAL_ADMIN
                    putExtra(HearthMemberService.EXTRA_PHONE, cleanAcc)
                    putExtra(HearthMemberService.EXTRA_DISPLAY_NAME, cleanName)
                    putExtra(HearthMemberService.EXTRA_PASSWORD, password)
                    putExtra(HearthMemberService.EXTRA_FAMILY_NAME, familyName)
                }
                HearthMemberService.dispatchAction(appContext, intent)
            }

            val localUrl = "http://127.0.0.1:${HearthProtocol.DEFAULT_PORT}"
            var info: ServerInfoDto? = null
            repeat(30) {
                val rtErr = HearthMemberService.runtimeState.value.error
                if (!rtErr.isNullOrBlank()) {
                    _uiState.update { it.copy(loading = false, error = rtErr) }
                    return@launch
                }
                val candidate = apiClient.fetchServerInfo(localUrl).getOrNull()
                if (candidate != null &&
                    candidate.adminRegistered &&
                    HearthProtocol.normalizePhone(candidate.authorizedAdminAccount).equals(cleanAcc, ignoreCase = true)
                ) {
                    info = candidate
                    return@repeat
                }
                delay(300L)
            }
            val resolvedInfo = info ?: apiClient.fetchServerInfo(localUrl).getOrNull() ?: run {
                val rtErr = HearthMemberService.runtimeState.value.error
                _uiState.update { it.copy(loading = false, error = rtErr ?: "本机节点启动超时，请重试") }
                return@launch
            }
            val authResp = apiClient.login(
                baseUrl = localUrl,
                request = LoginRequest(displayName = cleanName, account = cleanAcc, pin = password)
            ).getOrElse { err ->
                _uiState.update { it.copy(loading = false, error = err.message ?: "本地登录失败") }
                return@launch
            }
            val merged = HearthProtocol.mergeDomains(
                primary = resolvedInfo.primaryDomain,
                extra = resolvedInfo.fallbackDomains + _uiState.value.fallbackDomains
            )
            completeAuthSession(
                targetUrl = localUrl,
                httpsPrimary = resolvedInfo.primaryDomain.ifBlank { localUrl },
                fallbackDomains = merged,
                tsTarget = "",
                tsnetProfileId = "host_${resolvedInfo.familyId}",
                tsnetHostname = "hearth-${cleanName.lowercase().replace(Regex("[^a-z0-9-]"), "").ifBlank { "admin" }}",
                isLocalHost = true,
                transportLabel = "本机自建节点",
                info = resolvedInfo,
                authResp = authResp
            )
        }
    }

    fun loginExistingNode(
        rawTargetOrBlank: String,
        accountPhone: String,
        password: String
    ) {
        val rawAccount = accountPhone.trim()
        val cleanPhone = HearthProtocol.normalizePhone(rawAccount)
        if (cleanPhone.length < 3 || password.length < 4) {
            _uiState.update { it.copy(error = "请输入至少 3 位账号/昵称与至少 4 位登录密码") }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(loading = true, error = null) }
            ensureNodeServiceStarted()
            val trimmedTarget = rawTargetOrBlank.trim()
            val cur = _uiState.value
            var targetUrl = ""
            var transportLabel = "账号密码直连"
            var serverInfo: ServerInfoDto? = null
            var resolvedTsTarget = cur.tsnetTarget
            var candidateDomains = cur.fallbackDomains
            var parsedServerUrl = ""
            var parsedFamilyId = cur.expectedFamilyId

            if (trimmedTarget.isNotBlank()) {
                if (trimmedTarget.startsWith("http://127.0.0.1", ignoreCase = true)) {
                    val localInfo = apiClient.fetchServerInfo(trimmedTarget).getOrNull()
                    if (localInfo != null) {
                        targetUrl = trimmedTarget.removeSuffix("/")
                        transportLabel = "本机家庭节点"
                        serverInfo = localInfo
                    }
                } else {
                    val parsed = runCatching { HearthProtocol.parseConnectTarget(trimmedTarget) }.getOrElse { err ->
                        _uiState.update { it.copy(loading = false, error = err.message ?: "无法识别的连接地址或域名") }
                        return@launch
                    }
                    parsedServerUrl = parsed.serverUrl
                    parsedFamilyId = parsed.familyId.ifBlank { cur.expectedFamilyId }
                    if (parsed.tsnetTarget.isNotBlank()) resolvedTsTarget = parsed.tsnetTarget
                    candidateDomains = HearthProtocol.mergeDomains(
                        primary = parsed.serverUrl,
                        extra = parsed.fallbackDomains + cur.fallbackDomains
                    )
                }
            }

            if (serverInfo == null && (trimmedTarget.isNotBlank() || resolvedTsTarget.isNotBlank())) {
                val (resolvedUrl, resolvedLabel) = resolvePreferredBaseUrl(
                    tsTarget = resolvedTsTarget,
                    primaryUrl = parsedServerUrl.ifBlank { cur.serverUrl },
                    fallbackDomains = candidateDomains,
                    expectedFamilyId = parsedFamilyId
                )
                if (resolvedUrl.isNotBlank()) {
                    val info = apiClient.fetchServerInfo(resolvedUrl).getOrNull()
                    if (info != null) {
                        targetUrl = resolvedUrl
                        transportLabel = resolvedLabel
                        serverInfo = info
                    }
                }
            }

            var localUnregistered = false
            if (serverInfo == null) {
                val localUrl = "http://127.0.0.1:${HearthProtocol.DEFAULT_PORT}"
                var localInfo: ServerInfoDto? = null
                repeat(12) {
                    val candidate = apiClient.fetchServerInfo(localUrl).getOrNull()
                    if (candidate != null) {
                        localInfo = candidate
                        return@repeat
                    }
                    delay(250L)
                }
                if (localInfo != null) {
                    if (localInfo.adminRegistered) {
                        val targetAllowed = trimmedTarget.isBlank() ||
                            parsedServerUrl.equals(localInfo.primaryDomain, ignoreCase = true) ||
                            localInfo.fallbackDomains.any { it.equals(parsedServerUrl, ignoreCase = true) }
                        if (targetAllowed) {
                            targetUrl = localUrl
                            transportLabel = "本机家庭节点"
                            serverInfo = localInfo
                        }
                    } else if (trimmedTarget.isBlank()) {
                        localUnregistered = true
                    }
                }
            }

            val resolvedInfo = serverInfo ?: run {
                val msg = when {
                    localUnregistered -> "本机尚未初始化家庭与唯一管理员账号，请先完成首次初始化"
                    !HearthMemberService.runtimeState.value.error.isNullOrBlank() && trimmedTarget.isBlank() ->
                        HearthMemberService.runtimeState.value.error!!
                    else -> "未能连接家庭节点，请填写正确的 HTTPS 域名或确认本机服务已启动"
                }
                _uiState.update { it.copy(loading = false, error = msg) }
                return@launch
            }

            val finalFamilyId = resolvedInfo.familyId.ifBlank { parsedFamilyId }
            val mergedFallbacks = HearthProtocol.mergeDomains(
                primary = resolvedInfo.primaryDomain.ifBlank { parsedServerUrl.ifBlank { targetUrl } },
                extra = candidateDomains + resolvedInfo.fallbackDomains
            )
            val authResp = apiClient.login(
                baseUrl = targetUrl,
                request = LoginRequest(
                    displayName = rawAccount,
                    account = cleanPhone.ifBlank { rawAccount },
                    pin = password,
                    expectedFamilyId = finalFamilyId
                )
            ).getOrElse { err ->
                _uiState.update {
                    it.copy(
                        loading = false,
                        fallbackDomains = mergedFallbacks,
                        error = err.message ?: "账号或密码错误"
                    )
                }
                return@launch
            }

            val isLocalHostLogin = targetUrl.startsWith("http://127.0.0.1") ||
                (authResp.user.isAdmin &&
                    _uiState.value.nodeRuntime.boundFamilyId.isNotBlank() &&
                    finalFamilyId.equals(_uiState.value.nodeRuntime.boundFamilyId, ignoreCase = true))
            val resolvedProfileId = if (isLocalHostLogin) {
                "host_$finalFamilyId"
            } else {
                buildRemoteTsnetProfileId(finalFamilyId, resolvedTsTarget, "")
            }

            completeAuthSession(
                targetUrl = targetUrl,
                httpsPrimary = resolvedInfo.primaryDomain.ifBlank { parsedServerUrl.ifBlank { targetUrl } },
                fallbackDomains = mergedFallbacks,
                tsTarget = resolvedTsTarget,
                tsnetProfileId = resolvedProfileId,
                isLocalHost = isLocalHostLogin,
                transportLabel = if (isLocalHostLogin) "本机自建节点" else transportLabel,
                info = resolvedInfo,
                authResp = authResp
            )
        }
    }

    fun changePassword(currentPin: String, newPin: String, confirmPin: String) {
        if (currentPin.isBlank() || newPin.length < 4) {
            _uiState.update { it.copy(error = "请输入当前密码，且新密码至少 4 位") }
            return
        }
        if (newPin != confirmPin) {
            _uiState.update { it.copy(error = "两次输入的新密码不一致") }
            return
        }
        val state = _uiState.value
        val baseUrl = state.serverUrl.ifBlank { "http://127.0.0.1:${HearthProtocol.DEFAULT_PORT}" }
        val token = state.token
        if (token.isBlank()) {
            _uiState.update { it.copy(error = "请先登录后再修改密码") }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(loading = true, error = null) }
            val authResp = apiClient.changePin(
                baseUrl = baseUrl,
                token = token,
                request = ChangePinRequest(currentPin = currentPin, newPin = newPin)
            ).getOrElse { err ->
                _uiState.update { it.copy(loading = false, error = err.message ?: "修改密码失败") }
                return@launch
            }
            val familyName = state.serverInfo?.familyName?.ifBlank { null } ?: "HearthChat"
            val cipherKey = authResp.familyCipherKey.ifBlank { state.familyPassphrase }
            sessionStore.saveAuth(
                token = authResp.token,
                userId = authResp.user.id,
                displayName = authResp.user.displayName,
                roleLabel = authResp.user.roleLabel,
                phone = authResp.user.phone,
                isAdmin = authResp.user.isAdmin,
                familyName = familyName,
                familyCipherKey = cipherKey,
                tsnetTarget = state.tsnetTarget,
                fallbackDomains = state.fallbackDomains
            )
            _uiState.update {
                it.copy(
                    loading = false,
                    token = authResp.token,
                    currentUser = authResp.user,
                    notice = "登录密码已修改，并已自动刷新加密会话令牌"
                )
            }
            loadWorkspaceAndConnect()
        }
    }

    fun addFallbackDomain(rawDomain: String) {
        val trimmed = rawDomain.trim()
        if (trimmed.isBlank()) {
            _uiState.update { it.copy(error = "请输入有效的 HTTPS 备用域名") }
            return
        }
        if (trimmed.startsWith("http://", ignoreCase = true)) {
            _uiState.update { it.copy(error = "兜底域名仅支持 HTTPS 加密传输") }
            return
        }
        val normalized = HearthProtocol.resolveHttpsUrl(trimmed)
        if (!HearthProtocol.isValidDomainUrl(normalized)) {
            _uiState.update { it.copy(error = "域名格式无效，请检查如 backup.example.com") }
            return
        }
        viewModelScope.launch {
            val next = HearthProtocol.mergeDomains(_uiState.value.serverUrl, _uiState.value.fallbackDomains + normalized)
            sessionStore.saveFallbackDomains(primaryDomain = _uiState.value.serverUrl, domains = next, replaceAll = false)
            _uiState.update {
                it.copy(
                    fallbackDomains = next,
                    notice = "已加密存储备用兜底域名：$normalized"
                )
            }
        }
    }

    fun removeFallbackDomain(domain: String) {
        val currentPrimary = _uiState.value.serverUrl
        if (domain.equals(currentPrimary, ignoreCase = true)) {
            _uiState.update { it.copy(error = "正在使用中的主连接域名不可移除，请先切换其它域名") }
            return
        }
        viewModelScope.launch {
            val filtered = _uiState.value.fallbackDomains.filterNot { it.equals(domain, ignoreCase = true) }
            sessionStore.saveFallbackDomains(primaryDomain = currentPrimary, domains = filtered, replaceAll = true)
            _uiState.update {
                it.copy(
                    fallbackDomains = filtered,
                    notice = "已移除备用域名：$domain"
                )
            }
        }
    }

    fun switchToFallbackDomain(domain: String) {
        val normalized = HearthProtocol.resolveHttpsUrl(domain)
        if (!HearthProtocol.isValidDomainUrl(normalized)) {
            _uiState.update { it.copy(error = "域名格式无效") }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(loading = true, error = null) }
            val expectedFamilyId = _uiState.value.expectedFamilyId
            val info = apiClient.fetchServerInfo(normalized).getOrElse { err ->
                _uiState.update {
                    it.copy(loading = false, error = "备用域名「$normalized」暂不可达：${err.message ?: "请检查网络"}")
                }
                return@launch
            }
            if (expectedFamilyId.isNotBlank() && info.familyId.isNotBlank() && info.familyId != expectedFamilyId) {
                _uiState.update { it.copy(loading = false, error = "该备用域名不属于当前家庭节点") }
                return@launch
            }
            sessionStore.promoteFallbackDomain(normalized)
            val nextList = HearthProtocol.mergeDomains(
                primary = normalized,
                extra = _uiState.value.fallbackDomains + info.fallbackDomains
            )
            sessionStore.saveFallbackDomains(primaryDomain = normalized, domains = nextList, replaceAll = false)
            _uiState.update {
                it.copy(
                    loading = false,
                    serverUrl = normalized,
                    fallbackDomains = nextList,
                    serverInfo = info,
                    activeTransportLabel = "备用域名直连",
                    notice = "已切换至可用域名：$normalized"
                )
            }
            loadWorkspaceAndConnect()
        }
    }

    private suspend fun tryAutoFailover(failedUrl: String): Boolean {
        val tsTarget = _uiState.value.tsnetTarget
        val svc = HearthMemberService.serviceInstance
        if (tsTarget.isNotBlank() && svc != null && svc.accessTsnetManager().state.value.connected) {
            val bridge = svc.accessTsnetManager().openPeerBridge(tsTarget)
            if (!bridge.isNullOrBlank() && !bridge.equals(failedUrl, ignoreCase = true)) {
                val info = apiClient.fetchServerInfo(bridge).getOrNull()
                if (info != null) {
                    _uiState.update {
                        it.copy(
                            serverUrl = bridge,
                            serverInfo = info,
                            activeTransportLabel = "tsnet 家庭专线"
                        )
                    }
                    return true
                }
            }
        }
        val candidates = HearthProtocol.mergeDomains("", _uiState.value.fallbackDomains)
            .filterNot { it.equals(failedUrl, ignoreCase = true) }
        if (candidates.isEmpty()) return false
        val probed = apiClient.probeFirstReachableDomain(candidates, _uiState.value.expectedFamilyId).getOrNull()
            ?: return false
        val (healthyUrl, info) = probed
        sessionStore.promoteFallbackDomain(healthyUrl)
        val merged = HearthProtocol.mergeDomains(healthyUrl, _uiState.value.fallbackDomains + info.fallbackDomains)
        sessionStore.saveFallbackDomains(primaryDomain = healthyUrl, domains = merged, replaceAll = false)
        _uiState.update {
            it.copy(
                serverUrl = healthyUrl,
                fallbackDomains = merged,
                serverInfo = info,
                activeTransportLabel = "自动容灾切换",
                notice = "主通道连接中断，已自动切换至兜底域名：$healthyUrl"
            )
        }
        return true
    }

    fun unlockWithAppLock(pin: String) {
        if (pin.length < 4) {
            _uiState.update { it.copy(error = "请输入至少 4 位的本机应用锁密码") }
            return
        }
        viewModelScope.launch {
            val ok = sessionStore.verifyAndUnlockAppLock(pin)
            if (ok) {
                _uiState.update { it.copy(appLocked = false, error = null) }
            } else {
                _uiState.update { it.copy(error = "本机应用锁密码错误") }
            }
        }
    }

    fun lockAppLocally() {
        viewModelScope.launch {
            sessionStore.lockApp()
            _uiState.update { it.copy(appLocked = true) }
        }
    }

    fun updatePreferredNickname(nickname: String) {
        val clean = nickname.trim()
        if (clean.length !in 2..24) {
            _uiState.update { it.copy(error = "聊天昵称需为 2~24 个字") }
            return
        }
        val state = _uiState.value
        viewModelScope.launch {
            sessionStore.setPreferredNickname(clean)
            if (state.currentUser != null && state.token.isNotBlank()) {
                val baseUrl = state.serverUrl.ifBlank { "http://127.0.0.1:${HearthProtocol.DEFAULT_PORT}" }
                apiClient.updateProfile(baseUrl, state.token, clean)
                    .onSuccess { updatedUser ->
                        sessionStore.updateCurrentDisplayName(updatedUser.displayName)
                        _uiState.update {
                            it.copy(
                                preferredNickname = updatedUser.displayName,
                                currentUser = updatedUser,
                                notice = "我的昵称已更新为「${updatedUser.displayName}」"
                            )
                        }
                    }
                    .onFailure { err ->
                        _uiState.update { it.copy(error = err.message ?: "昵称同步到节点失败") }
                    }
            } else {
                _uiState.update {
                    it.copy(
                        preferredNickname = clean,
                        notice = "已保存预设昵称「$clean」"
                    )
                }
            }
        }
    }

    fun verifyAppLockPinForAction(pin: String, onVerified: () -> Unit) {
        if (pin.length < 4) {
            _uiState.update { it.copy(error = "请输入至少 4 位的本机应用锁密码") }
            return
        }
        viewModelScope.launch {
            val ok = sessionStore.verifyAndUnlockAppLock(pin)
            if (ok) {
                _uiState.update { it.copy(appLocked = false, error = null) }
                onVerified()
            } else {
                _uiState.update { it.copy(error = "本机应用锁密码错误") }
            }
        }
    }

    fun disableAppLock(currentPin: String) {
        if (!_uiState.value.hasAppLock) return
        if (currentPin.length < 4) {
            _uiState.update { it.copy(error = "请输入当前应用锁密码以关闭") }
            return
        }
        viewModelScope.launch {
            val ok = sessionStore.verifyAndUnlockAppLock(currentPin)
            if (!ok) {
                _uiState.update { it.copy(error = "当前应用锁密码不正确") }
                return@launch
            }
            sessionStore.clearAppLock()
            _uiState.update {
                it.copy(
                    hasAppLock = false,
                    appLocked = false,
                    notice = "已关闭本机应用锁"
                )
            }
        }
    }

    fun changeAppLockPin(currentPin: String, newPin: String, confirmPin: String) {
        if (_uiState.value.hasAppLock && currentPin.isBlank()) {
            _uiState.update { it.copy(error = "请输入当前应用锁密码") }
            return
        }
        if (newPin.length < 4) {
            _uiState.update { it.copy(error = "应用锁密码至少需要 4 位") }
            return
        }
        if (newPin != confirmPin) {
            _uiState.update { it.copy(error = "两次输入的应用锁密码不一致") }
            return
        }
        viewModelScope.launch {
            val hadAppLock = _uiState.value.hasAppLock
            if (hadAppLock) {
                val ok = sessionStore.verifyAndUnlockAppLock(currentPin)
                if (!ok) {
                    _uiState.update { it.copy(error = "当前应用锁密码不正确") }
                    return@launch
                }
            }
            sessionStore.setAppLockPin(newPin)
            _uiState.update {
                it.copy(
                    hasAppLock = true,
                    appLocked = false,
                    notice = if (hadAppLock) "本机应用锁密码已更新" else "已开启本机应用锁"
                )
            }
        }
    }

    private suspend fun completeAuthSession(
        targetUrl: String,
        httpsPrimary: String,
        fallbackDomains: List<String>,
        tsTarget: String,
        tsnetProfileId: String = "",
        tsnetHostname: String = "",
        tsnetControlUrl: String = "",
        isLocalHost: Boolean = targetUrl.startsWith("http://127.0.0.1"),
        transportLabel: String,
        info: ServerInfoDto,
        authResp: AuthResponse,
        hasAppLock: Boolean = _uiState.value.hasAppLock
    ) {
        wsJob?.cancel()
        workspaceJob?.cancel()
        apiClient.disconnectWebSocket()
        clearMediaCaches()

        val finalFamilyId = authResp.familyId.ifBlank { info.familyId }
        val cipherKey = authResp.familyCipherKey.trim().ifBlank { finalFamilyId }
        val familyName = info.familyName.ifBlank { finalFamilyId.ifBlank { "HearthChat" } }
        applyCipherKey(cipherKey, finalFamilyId)
        HearthMemberService.serviceInstance?.syncMemberIdentityForP2p(finalFamilyId, cipherKey)

        val isStandaloneLocal = isLocalHost || targetUrl == "http://127.0.0.1:${HearthProtocol.DEFAULT_PORT}"
        val cleanHttpsPrimary = if (httpsPrimary.startsWith("https://", ignoreCase = true)) httpsPrimary else ""
        val storedFallbacks = HearthProtocol.mergeDomains(
            primary = cleanHttpsPrimary,
            extra = fallbackDomains + info.fallbackDomains
        )
        val storedUrl = cleanHttpsPrimary.ifBlank {
            storedFallbacks.firstOrNull() ?: if (isStandaloneLocal) targetUrl else ""
        }
        val finalProfileId = tsnetProfileId.ifBlank {
            if (isStandaloneLocal && finalFamilyId.isNotBlank()) "host_$finalFamilyId" else ""
        }

        sessionStore.saveConnection(
            serverUrl = storedUrl,
            fallbackDomains = storedFallbacks,
            tsnetTarget = tsTarget,
            tsnetProfileId = finalProfileId,
            tsnetHostname = tsnetHostname,
            tsnetControlUrl = tsnetControlUrl,
            isLocalHost = isStandaloneLocal,
            passphrase = cipherKey,
            expectedFamilyId = finalFamilyId,
            familyName = familyName,
            authorizedAccount = info.authorizedAdminAccount
        )
        sessionStore.saveAuth(
            token = authResp.token,
            userId = authResp.user.id,
            displayName = authResp.user.displayName,
            roleLabel = authResp.user.roleLabel,
            phone = authResp.user.phone,
            isAdmin = authResp.user.isAdmin,
            familyName = familyName,
            familyCipherKey = cipherKey,
            expectedFamilyId = finalFamilyId,
            tsnetTarget = tsTarget,
            tsnetProfileId = finalProfileId,
            tsnetHostname = tsnetHostname,
            tsnetControlUrl = tsnetControlUrl,
            isLocalHost = isStandaloneLocal,
            fallbackDomains = storedFallbacks
        )

        _uiState.update {
            it.copy(
                loading = false,
                serverUrl = targetUrl,
                fallbackDomains = storedFallbacks,
                tsnetTarget = tsTarget,
                tsnetProfileId = finalProfileId,
                tsnetHostname = tsnetHostname,
                tsnetControlUrl = tsnetControlUrl,
                isLocalHost = isStandaloneLocal,
                expectedFamilyId = finalFamilyId,
                familyPassphrase = cipherKey,
                serverInfo = info,
                currentUser = authResp.user,
                token = authResp.token,
                rooms = emptyList(),
                members = emptyList(),
                activeRoom = null,
                messages = emptyList(),
                hasAppLock = hasAppLock,
                appLocked = false,
                activeTransportLabel = transportLabel,
                notice = when {
                    isStandaloneLocal -> "已进入自建网络：$familyName（管理员）"
                    storedFallbacks.isNotEmpty() -> "已加入：$familyName（已加密备份 ${storedFallbacks.size} 条兜底线路）"
                    else -> "已通过 tsnet 专线加入：$familyName"
                }
            )
        }
        loadWorkspaceAndConnect()
    }

    private fun loadWorkspaceAndConnect() {
        val state = _uiState.value
        val baseUrl = state.serverUrl.ifBlank { "http://127.0.0.1:${HearthProtocol.DEFAULT_PORT}" }
        val token = state.token
        if (token.isBlank()) return

        workspaceJob?.cancel()
        workspaceJob = viewModelScope.launch {
            var activeBaseUrl = baseUrl
            var roomsRes = apiClient.fetchRooms(activeBaseUrl, token)
            var membersRes = apiClient.fetchMembers(activeBaseUrl, token)
            var authErr = roomsRes.exceptionOrNull() as? UnauthorizedSessionException
                ?: membersRes.exceptionOrNull() as? UnauthorizedSessionException
            if (authErr != null) {
                handleUnauthorizedSession("登录凭证已失效，请重新验证登录")
                return@launch
            }
            if (roomsRes.isFailure && !activeBaseUrl.startsWith("http://127.0.0.1")) {
                if (tryAutoFailover(activeBaseUrl)) {
                    activeBaseUrl = _uiState.value.serverUrl.ifBlank { activeBaseUrl }
                    roomsRes = apiClient.fetchRooms(activeBaseUrl, token)
                    membersRes = apiClient.fetchMembers(activeBaseUrl, token)
                    authErr = roomsRes.exceptionOrNull() as? UnauthorizedSessionException
                        ?: membersRes.exceptionOrNull() as? UnauthorizedSessionException
                    if (authErr != null) {
                        handleUnauthorizedSession("登录凭证已失效，请重新验证登录")
                        return@launch
                    }
                }
            }
            val loadedRooms = roomsRes.getOrDefault(emptyList())
            val resolvedRoom = _uiState.value.activeRoom?.let { a -> loadedRooms.firstOrNull { it.id == a.id } }
                ?: loadedRooms.firstOrNull { it.id == HearthProtocol.ROOM_ID_FAMILY }
                ?: loadedRooms.firstOrNull()
            val roomState = apiClient.fetchVideoRoomStatus(activeBaseUrl, token).getOrNull()
            _uiState.update {
                it.copy(
                    rooms = loadedRooms,
                    members = membersRes.getOrDefault(it.members),
                    activeRoom = resolvedRoom,
                    videoRoomState = roomState ?: it.videoRoomState
                )
            }
            if (resolvedRoom != null) {
                val curState = _uiState.value
                chatPrivacyDelegate.flushPendingP2pOutbox(activeBaseUrl, curState.expectedFamilyId, curState.familyPassphrase)
                apiClient.fetchWipeTombstones(activeBaseUrl, token).onSuccess { tombstones ->
                    tombstones.forEach { chatPrivacyDelegate.applyWipeTombstoneLocally(it, updateUi = false) }
                }
                chatPrivacyDelegate.loadMessagesForRoom(activeBaseUrl, token, resolvedRoom)
            }
        }

        wsJob?.cancel()
        wsJob = viewModelScope.launch {
            while (isActive) {
                val activeBaseUrl = _uiState.value.serverUrl.ifBlank { "http://127.0.0.1:${HearthProtocol.DEFAULT_PORT}" }
                val res = runCatching {
                    apiClient.observeWebSocket(
                        baseUrl = activeBaseUrl,
                        token = token,
                        onConnected = {
                            _uiState.update { it.copy(wsConnected = true, p2pRelayActive = false) }
                            viewModelScope.launch {
                                val st = _uiState.value
                                chatPrivacyDelegate.flushPendingP2pOutbox(activeBaseUrl, st.expectedFamilyId, st.familyPassphrase)
                            }
                        }
                    ).collect { frame ->
                        handleIncomingWsFrame(frame)
                    }
                }
                if (res.exceptionOrNull() is UnauthorizedSessionException) {
                    handleUnauthorizedSession("凭证已被管理员吊销或已失效")
                    break
                }
                _uiState.update { it.copy(wsConnected = false) }
                if (!activeBaseUrl.startsWith("http://127.0.0.1")) {
                    tryAutoFailover(activeBaseUrl)
                }
                delay(2500L)
            }
        }
    }

    private suspend fun handleIncomingWsFrame(frame: WsServerFrame) {
        when (frame) {
            is WsServerFrame.NewMessage -> {
                val targetRoom = _uiState.value.rooms.firstOrNull { it.id == frame.message.roomId }
                val isPrivateRoom = targetRoom?.isPrivate == true
                if (!isPrivateRoom) {
                    if (chatPrivacyDelegate.cutoffForAutoClean()?.let { frame.message.createdAt < it } == true) return
                    if (chatPrivacyDelegate.isWipedLocally(frame.message)) return
                    chatPrivacyDelegate.saveDistributedMessageLocally(frame.message)
                }
                val decrypted = chatPrivacyDelegate.decryptDto(frame.message)
                _uiState.update { cur ->
                    if (cur.activeRoom?.id == decrypted.roomId && cur.messages.none { it.id == decrypted.id }) {
                        cur.copy(messages = (cur.messages + decrypted).sortedBy { it.createdAt })
                    } else cur
                }
            }
            is WsServerFrame.RoomCreated -> {
                _uiState.update { cur ->
                    val next = if (cur.rooms.any { it.id == frame.room.id }) {
                        cur.rooms.map { if (it.id == frame.room.id) frame.room else it }
                    } else {
                        cur.rooms + frame.room
                    }
                    cur.copy(rooms = next)
                }
            }
            is WsServerFrame.RoomUpdated -> {
                _uiState.update { cur ->
                    val next = if (cur.rooms.any { it.id == frame.room.id }) {
                        cur.rooms.map { if (it.id == frame.room.id) frame.room else it }
                    } else {
                        cur.rooms + frame.room
                    }
                    val nextActive = if (cur.activeRoom?.id == frame.room.id) frame.room else cur.activeRoom
                    cur.copy(rooms = next, activeRoom = nextActive)
                }
            }
            is WsServerFrame.RoomRemoved -> {
                var nextSelected: RoomDto? = null
                _uiState.update { cur ->
                    val nextRooms = cur.rooms.filterNot { it.id == frame.roomId }
                    val removedActive = cur.activeRoom?.id == frame.roomId
                    nextSelected = if (removedActive) nextRooms.firstOrNull() else cur.activeRoom
                    cur.copy(
                        rooms = nextRooms,
                        activeRoom = nextSelected,
                        messages = if (removedActive) emptyList() else cur.messages
                    )
                }
                val fallbackRoom = nextSelected
                if (fallbackRoom != null && _uiState.value.messages.isEmpty()) {
                    selectRoom(fallbackRoom)
                }
            }
            is WsServerFrame.MessagesWiped -> {
                chatPrivacyDelegate.applyWipeTombstoneLocally(frame.tombstone, updateUi = true)
            }
            is WsServerFrame.RoomCleared -> {
                chatPrivacyDelegate.handleRoomCleared(frame.roomId, frame.cutoffTimestamp)
            }
            is WsServerFrame.Presence -> {
                _uiState.update { cur -> cur.copy(members = frame.onlineMembers) }
            }
            is WsServerFrame.FallbackDomainsUpdated -> {
                val safePrimary = frame.primaryDomain.takeIf { it.startsWith("https://", ignoreCase = true) }.orEmpty()
                val merged = HearthProtocol.mergeDomains(
                    primary = safePrimary,
                    extra = frame.fallbackDomains + _uiState.value.fallbackDomains
                )
                if (merged.isNotEmpty()) {
                    sessionStore.saveFallbackDomains(
                        primaryDomain = safePrimary.ifBlank { merged.first() },
                        domains = merged,
                        replaceAll = false
                    )
                    _uiState.update {
                        it.copy(
                            fallbackDomains = merged,
                            notice = "已通过当前通道自动接收并加密存储 ${merged.size} 个兜底域名"
                        )
                    }
                }
            }
            is WsServerFrame.VideoRoomState,
            is WsServerFrame.CallInvite,
            is WsServerFrame.CallAccept,
            is WsServerFrame.CallOffer,
            is WsServerFrame.CallAnswer,
            is WsServerFrame.CallIce,
            is WsServerFrame.CallMediaFrame,
            is WsServerFrame.CallHangup -> callCoordinator.handleCallFrame(frame)
            is WsServerFrame.ErrorFrame -> _uiState.update { it.copy(error = frame.reason) }
            else -> Unit
        }
    }

    // --- Chat & Media Actions ---
    fun selectRoom(room: RoomDto) = chatPrivacyDelegate.selectRoom(room)
    fun openDirectMessage(peer: MemberDto, onOpened: () -> Unit = {}) = chatPrivacyDelegate.openDirectMessage(peer, onOpened)
    fun wipeCurrentRoomMessages() = chatPrivacyDelegate.wipeCurrentRoomMessages()

    private suspend fun deliverMessageWithRestFallback(
        baseUrl: String,
        token: String,
        room: RoomDto,
        ciphertext: String,
        iv: String
    ): Result<Unit> {
        val clientMessageId = UUID.randomUUID().toString()
        if (_uiState.value.wsConnected) {
            val wsRes = apiClient.sendEncryptedMessage(
                WsClientFrame.SendMessage(room.id, ciphertext, iv, clientMessageId)
            )
            if (wsRes.isSuccess) return Result.success(Unit)
        }
        if (token.isNotBlank()) {
            val restRes = apiClient.sendMessageRest(
                baseUrl = baseUrl,
                token = token,
                roomId = room.id,
                request = SendMessageRequest(
                    ciphertext = ciphertext,
                    iv = iv,
                    clientMessageId = clientMessageId
                )
            )
            if (restRes.isSuccess) {
                val dto = restRes.getOrThrow()
                if (!room.isPrivate) {
                    chatPrivacyDelegate.saveDistributedMessageLocally(dto)
                }
                val decrypted = chatPrivacyDelegate.decryptDto(dto)
                _uiState.update { cur ->
                    val curRoomId = cur.activeRoom?.id ?: cur.rooms.firstOrNull()?.id
                    if (curRoomId == dto.roomId && cur.messages.none { it.id == decrypted.id }) {
                        cur.copy(messages = (cur.messages + decrypted).sortedBy { it.createdAt })
                    } else {
                        cur
                    }
                }
                return Result.success(Unit)
            }
        }
        if (chatPrivacyDelegate.trySendViaP2pMesh(room, ciphertext, iv)) {
            return Result.success(Unit)
        }
        return Result.failure(IllegalStateException("消息发送失败：管理端连接中断且无可用 P2P 直连节点"))
    }

    fun sendMessage(plaintext: String) {
        val trimmed = plaintext.trim()
        val state = _uiState.value
        val room = state.activeRoom ?: state.rooms.firstOrNull() ?: return
        val key = derivedKey ?: run {
            _uiState.update { it.copy(error = "尚未建立家庭加密会话，请先登录") }
            return
        }
        if (trimmed.isBlank()) return
        val baseUrl = state.serverUrl.ifBlank { "http://127.0.0.1:${HearthProtocol.DEFAULT_PORT}" }
        viewModelScope.launch {
            val enc = withContext(Dispatchers.Default) { CryptoBox.encrypt(trimmed, key) }
            deliverMessageWithRestFallback(baseUrl, state.token, room, enc.ciphertext, enc.iv)
                .onFailure { err ->
                    _uiState.update { it.copy(error = err.message ?: "消息发送失败，请重试") }
                }
        }
    }

    fun sendImageMessage(imageBytes: ByteArray, mimeType: String = "image/jpeg", caption: String = "") {
        if (imageBytes.isEmpty()) return
        val state = _uiState.value
        val room = state.activeRoom ?: state.rooms.firstOrNull() ?: return
        val key = derivedKey ?: run {
            _uiState.update { it.copy(error = "尚未建立家庭加密会话，请先登录") }
            return
        }
        val baseUrl = state.serverUrl.ifBlank { "http://127.0.0.1:${HearthProtocol.DEFAULT_PORT}" }
        viewModelScope.launch {
            val encBytes = withContext(Dispatchers.Default) { CryptoBox.encryptBytes(imageBytes, key) }
            val uploaded = apiClient.uploadEncryptedMedia(baseUrl, state.token, room.id, encBytes).getOrElse {
                _uiState.update { s -> s.copy(error = it.message ?: "上传加密图片失败") }
                return@launch
            }
            val ref = "${HearthProtocol.MEDIA_IMAGE_REF_PREFIX}${uploaded.mediaId};$mimeType|${caption.trim()}"
            val encRef = withContext(Dispatchers.Default) { CryptoBox.encrypt(ref, key) }
            deliverMessageWithRestFallback(baseUrl, state.token, room, encRef.ciphertext, encRef.iv)
                .onFailure { err ->
                    _uiState.update { it.copy(error = err.message ?: "图片加密消息发送失败") }
                }
        }
    }

    fun sendVoiceMessage(durationSeconds: Int, audioBytes: ByteArray) {
        if (audioBytes.isEmpty()) return
        val state = _uiState.value
        val room = state.activeRoom ?: state.rooms.firstOrNull() ?: return
        val key = derivedKey ?: run {
            _uiState.update { it.copy(error = "尚未建立家庭加密会话，请先登录") }
            return
        }
        val baseUrl = state.serverUrl.ifBlank { "http://127.0.0.1:${HearthProtocol.DEFAULT_PORT}" }
        viewModelScope.launch {
            val encBytes = withContext(Dispatchers.Default) { CryptoBox.encryptBytes(audioBytes, key) }
            val uploaded = apiClient.uploadEncryptedMedia(baseUrl, state.token, room.id, encBytes).getOrElse {
                _uiState.update { s -> s.copy(error = it.message ?: "语音上传失败") }
                return@launch
            }
            voiceBytesCache.put(uploaded.mediaId, audioBytes)
            val ref = "${HearthProtocol.MEDIA_VOICE_REF_PREFIX}${uploaded.mediaId}:${durationSeconds.coerceIn(1, 120)}"
            val encRef = withContext(Dispatchers.Default) { CryptoBox.encrypt(ref, key) }
            deliverMessageWithRestFallback(baseUrl, state.token, room, encRef.ciphertext, encRef.iv)
                .onFailure { err ->
                    _uiState.update { it.copy(error = err.message ?: "语音消息发送失败") }
                }
        }
    }

    fun sendMediaFileMessage(
        fileBytes: ByteArray,
        mimeType: String = "application/octet-stream",
        fileName: String = "shared_file",
        caption: String = ""
    ) {
        if (fileBytes.isEmpty()) return
        if (fileBytes.size.toLong() > HearthProtocol.MEDIA_MAX_RAW_BYTES) {
            _uiState.update { it.copy(error = "文件超过 96MB 加密传输上限") }
            return
        }
        val state = _uiState.value
        val room = state.activeRoom ?: state.rooms.firstOrNull() ?: return
        val key = derivedKey ?: run {
            _uiState.update { it.copy(error = "尚未建立家庭加密会话，请先登录") }
            return
        }
        val baseUrl = state.serverUrl.ifBlank { "http://127.0.0.1:${HearthProtocol.DEFAULT_PORT}" }
        val inferredMime = HearthProtocol.inferMediaMimeType(fileName, mimeType)
        val safeMime = inferredMime.replace(';', '_').replace('|', '_')
        val safeName = fileName.ifBlank { "shared_file" }.replace(';', '_').replace('|', '_')
        viewModelScope.launch {
            val encBytes = withContext(Dispatchers.Default) { CryptoBox.encryptBytes(fileBytes, key) }
            val uploaded = apiClient.uploadEncryptedMedia(baseUrl, state.token, room.id, encBytes).getOrElse {
                _uiState.update { s -> s.copy(error = it.message ?: "上传加密文件失败") }
                return@launch
            }
            if (fileBytes.size <= 4 * 1024 * 1024) {
                voiceBytesCache.put(uploaded.mediaId, fileBytes)
            }
            val ref = "${HearthProtocol.MEDIA_FILE_REF_PREFIX}${uploaded.mediaId};$safeMime;${fileBytes.size};$safeName|${caption.trim()}"
            val encRef = withContext(Dispatchers.Default) { CryptoBox.encrypt(ref, key) }
            deliverMessageWithRestFallback(baseUrl, state.token, room, encRef.ciphertext, encRef.iv)
                .onFailure { err ->
                    _uiState.update { it.copy(error = err.message ?: "文件分享消息发送失败") }
                }
        }
    }

    fun sendSharedMediaUri(
        uri: Uri,
        fileName: String,
        rawMimeType: String = "",
        caption: String = ""
    ) {
        val state = _uiState.value
        val room = state.activeRoom ?: state.rooms.firstOrNull() ?: return
        val key = derivedKey ?: run {
            _uiState.update { it.copy(error = "尚未建立家庭加密会话，请先登录") }
            return
        }
        val baseUrl = state.serverUrl.ifBlank { "http://127.0.0.1:${HearthProtocol.DEFAULT_PORT}" }
        val inferredMime = HearthProtocol.inferMediaMimeType(fileName, rawMimeType)
        viewModelScope.launch {
            val tmpDir = File(appContext.cacheDir, "hearth_tmp").apply { mkdirs() }
            val safeExt = fileName.substringAfterLast('.', "").lowercase()
                .replace(Regex("[^a-z0-9]"), "")
                .ifBlank { "bin" }
            val srcFile = File(tmpDir, "src_${UUID.randomUUID()}.$safeExt")
            val compressedFile = File(tmpDir, "cmp_${UUID.randomUUID()}.mp4")
            val encFile = File(tmpDir, "enc_${UUID.randomUUID()}.bin")
            try {
                if (HearthProtocol.isImageMedia(inferredMime, fileName)) {
                    _uiState.update { it.copy(mediaTransferStatus = "正在压缩并加密图片...") }
                    val jpegBytes = withContext(Dispatchers.IO) {
                        VideoCompressor.compressImageToJpegBytes(appContext, uri).getOrThrow()
                    }
                    _uiState.update { it.copy(mediaTransferStatus = "正在上传加密图片...") }
                    val encBytes = withContext(Dispatchers.Default) { CryptoBox.encryptBytes(jpegBytes, key) }
                    val uploaded = apiClient.uploadEncryptedMedia(baseUrl, state.token, room.id, encBytes).getOrThrow()
                    val ref = "${HearthProtocol.MEDIA_IMAGE_REF_PREFIX}${uploaded.mediaId};image/jpeg|${caption.trim()}"
                    val encRef = withContext(Dispatchers.Default) { CryptoBox.encrypt(ref, key) }
                    _uiState.update { it.copy(mediaTransferStatus = "正在发送图片消息...") }
                    deliverMessageWithRestFallback(baseUrl, state.token, room, encRef.ciphertext, encRef.iv).getOrThrow()
                    return@launch
                }

                _uiState.update { it.copy(mediaTransferStatus = "正在读取媒体文件...") }
                val rawLen = withContext(Dispatchers.IO) {
                    VideoCompressor.copyUriToTempFile(appContext, uri, srcFile).getOrThrow()
                }
                if (rawLen <= 0L) {
                    _uiState.update { it.copy(error = "未能读取所选文件内容") }
                    return@launch
                }

                var uploadFile = srcFile
                var finalMime = inferredMime
                var finalName = fileName.ifBlank { "shared_file" }

                if (HearthProtocol.isVideoMedia(inferredMime, fileName)) {
                    _uiState.update { it.copy(mediaTransferStatus = "正在准备智能压缩视频...") }
                    val compRes = withContext(Dispatchers.IO) {
                        VideoCompressor.compressVideoIfNeeded(
                            inputFile = srcFile,
                            outputFile = compressedFile,
                            originalFileName = finalName,
                            originalMimeType = inferredMime,
                            targetMaxBytes = 14L * 1024L * 1024L,
                            onProgress = { pct ->
                                _uiState.update { it.copy(mediaTransferStatus = "正在压缩视频 $pct%...") }
                            }
                        )
                    }
                    compRes.onSuccess { res ->
                        uploadFile = res.outputFile
                        finalMime = res.mimeType
                        finalName = res.fileName
                    }.onFailure { err ->
                        if (rawLen > HearthProtocol.MEDIA_MAX_RAW_BYTES) {
                            throw err
                        }
                    }
                }

                val finalLen = uploadFile.length()
                if (finalLen > HearthProtocol.MEDIA_MAX_RAW_BYTES) {
                    _uiState.update { it.copy(error = "压缩后仍超过 96MB 传输上限，请剪短视频后再发送") }
                    return@launch
                }

                val mbText = String.format("%.1f", finalLen / (1024.0 * 1024.0))
                _uiState.update { it.copy(mediaTransferStatus = "正在加密处理 (${mbText}MB)...") }
                withContext(Dispatchers.IO) {
                    CryptoBox.encryptFile(uploadFile, encFile, key).getOrThrow()
                }
                _uiState.update { it.copy(mediaTransferStatus = "正在上传加密文件 0% (${mbText}MB)...") }
                val uploaded = apiClient.uploadEncryptedMediaFile(
                    baseUrl = baseUrl,
                    token = state.token,
                    roomId = room.id,
                    encryptedFile = encFile,
                    onProgress = { pct ->
                        _uiState.update { it.copy(mediaTransferStatus = "正在上传加密文件 $pct% (${mbText}MB)...") }
                    }
                ).getOrThrow()
                val safeMime = HearthProtocol.inferMediaMimeType(finalName, finalMime).replace(';', '_').replace('|', '_')
                val safeName = finalName.ifBlank { "shared_file" }.replace(';', '_').replace('|', '_')
                val ref = "${HearthProtocol.MEDIA_FILE_REF_PREFIX}${uploaded.mediaId};$safeMime;$finalLen;$safeName|${caption.trim()}"
                val encRef = withContext(Dispatchers.Default) { CryptoBox.encrypt(ref, key) }
                _uiState.update { it.copy(mediaTransferStatus = "正在同步发送至频道...") }
                deliverMessageWithRestFallback(baseUrl, state.token, room, encRef.ciphertext, encRef.iv).getOrThrow()
            } catch (err: Exception) {
                _uiState.update { it.copy(error = err.message ?: "处理或发送媒体失败") }
            } finally {
                runCatching { srcFile.delete() }
                runCatching { compressedFile.delete() }
                runCatching { encFile.delete() }
                _uiState.update { it.copy(mediaTransferStatus = null) }
            }
        }
    }

    suspend fun loadDecryptedImageBitmap(roomId: String, mediaId: String): Bitmap? {
        if (!HearthProtocol.isValidUuid(mediaId)) return null
        imageBitmapCache.get(mediaId)?.let { return it }
        val state = _uiState.value
        val key = derivedKey ?: return null
        val baseUrl = state.serverUrl.ifBlank { "http://127.0.0.1:${HearthProtocol.DEFAULT_PORT}" }
        val enc = apiClient.downloadEncryptedMedia(baseUrl, state.token, roomId, mediaId).getOrNull() ?: return null
        return withContext(Dispatchers.Default) {
            val plain = CryptoBox.decryptBytes(enc, key).getOrNull()
                ?: legacyDerivedKey?.let { CryptoBox.decryptBytes(enc, it).getOrNull() }
                ?: return@withContext null
            BitmapFactory.decodeByteArray(plain, 0, plain.size)?.also { imageBitmapCache.put(mediaId, it) }
        }
    }

    suspend fun loadDecryptedMediaFile(roomId: String, mediaId: String, fileName: String): File? {
        if (!HearthProtocol.isValidUuid(mediaId)) return null
        val key = derivedKey ?: return null
        val safeExt = fileName.substringAfterLast('.', "").lowercase()
            .replace(Regex("[^a-z0-9]"), "")
            .ifBlank { "mp4" }
        val playDir = File(appContext.cacheDir, "hearth_play").apply { mkdirs() }
        val cachedFile = File(playDir, "$mediaId.$safeExt")
        if (cachedFile.exists() && cachedFile.isFile && cachedFile.length() > 0L) {
            return cachedFile
        }
        val state = _uiState.value
        val baseUrl = state.serverUrl.ifBlank { "http://127.0.0.1:${HearthProtocol.DEFAULT_PORT}" }
        val encTemp = File(playDir, "$mediaId.${UUID.randomUUID()}.enc")
        val decTemp = File(playDir, "$mediaId.${UUID.randomUUID()}.dec")
        return withContext(Dispatchers.IO) {
            try {
                apiClient.downloadEncryptedMediaToFile(baseUrl, state.token, roomId, mediaId, encTemp).getOrThrow()
                val decRes = CryptoBox.decryptFile(encTemp, decTemp, key)
                if (decRes.isFailure) {
                    val legacy = legacyDerivedKey ?: return@withContext null
                    runCatching { decTemp.delete() }
                    CryptoBox.decryptFile(encTemp, decTemp, legacy).getOrThrow()
                }
                if (!decTemp.exists() || decTemp.length() <= 0L) return@withContext null
                if (cachedFile.exists()) cachedFile.delete()
                if (!decTemp.renameTo(cachedFile)) {
                    decTemp.copyTo(cachedFile, overwrite = true)
                    decTemp.delete()
                }
                cachedFile
            } catch (_: Exception) {
                runCatching { decTemp.delete() }
                null
            } finally {
                runCatching { encTemp.delete() }
            }
        }
    }

    suspend fun loadDecryptedVideoThumbnail(roomId: String, mediaId: String, fileName: String): Bitmap? {
        if (!HearthProtocol.isValidUuid(mediaId)) return null
        val cacheKey = "vthumb:$mediaId"
        imageBitmapCache.get(cacheKey)?.let { return it }
        val videoFile = loadDecryptedMediaFile(roomId, mediaId, fileName) ?: return null
        return withContext(Dispatchers.IO) {
            VideoCompressor.extractVideoThumbnail(videoFile, 480)?.also { bmp ->
                imageBitmapCache.put(cacheKey, bmp)
            }
        }
    }

    suspend fun loadDecryptedVoiceBytes(roomId: String, mediaId: String): ByteArray? =
        loadDecryptedFileBytes(roomId, mediaId)

    suspend fun loadDecryptedFileBytes(roomId: String, mediaId: String): ByteArray? {
        if (!HearthProtocol.isValidUuid(mediaId)) return null
        voiceBytesCache.get(mediaId)?.let { return it }
        val state = _uiState.value
        val key = derivedKey ?: return null
        val baseUrl = state.serverUrl.ifBlank { "http://127.0.0.1:${HearthProtocol.DEFAULT_PORT}" }
        val enc = apiClient.downloadEncryptedMedia(baseUrl, state.token, roomId, mediaId).getOrNull() ?: return null
        return withContext(Dispatchers.Default) {
            (CryptoBox.decryptBytes(enc, key).getOrNull()
                ?: legacyDerivedKey?.let { CryptoBox.decryptBytes(enc, it).getOrNull() })
                ?.also { bytes ->
                    if (bytes.size <= 4 * 1024 * 1024) {
                        voiceBytesCache.put(mediaId, bytes)
                    }
                }
        }
    }

    // --- 1-to-1 & Multi-Party WebRTC Call Signaling ---
    fun startCall(peer: MemberDto, mediaType: String) = callCoordinator.startCall(peer, mediaType)
    fun acceptIncomingCall() = callCoordinator.acceptIncomingCall()
    fun flushPendingIncomingSignals(callId: String) = callCoordinator.flushPendingIncomingSignals(callId)
    fun hangupCall() = callCoordinator.hangupCall()
    fun sendCallAcceptReady(callId: String, targetMemberId: String) =
        callCoordinator.sendCallAcceptReady(callId, targetMemberId)
    fun sendCallOffer(callId: String, targetMemberId: String, sdp: String) =
        callCoordinator.sendCallOffer(callId, targetMemberId, sdp)
    fun sendCallAnswer(callId: String, targetMemberId: String, sdp: String) =
        callCoordinator.sendCallAnswer(callId, targetMemberId, sdp)
    fun sendCallIce(callId: String, targetMemberId: String, candidateJson: String) =
        callCoordinator.sendCallIce(callId, targetMemberId, candidateJson)
    fun sendCallMediaFrame(callId: String, targetMemberId: String, kind: String, payload: String) =
        callCoordinator.sendCallMediaFrame(callId, targetMemberId, kind, payload)

    fun onVideoRoomStageReady() = callCoordinator.onVideoRoomStageReady()
    fun onVideoRoomStageDisposed() = callCoordinator.onVideoRoomStageDisposed()
    fun joinVideoRoom(invitedMemberIds: List<String> = emptyList()) = callCoordinator.joinVideoRoom(invitedMemberIds)
    fun inviteToVideoRoom(memberIds: List<String>) = callCoordinator.inviteToVideoRoom(memberIds)
    fun leaveVideoRoom() = callCoordinator.leaveVideoRoom()
    fun toggleVideoRoomMic() = callCoordinator.toggleVideoRoomMic()
    fun toggleVideoRoomCam() = callCoordinator.toggleVideoRoomCam()
    fun sendVideoRoomOffer(targetMemberId: String, sdp: String, mediaType: String) =
        callCoordinator.sendVideoRoomOffer(targetMemberId, sdp, mediaType)
    fun sendVideoRoomAnswer(targetMemberId: String, sdp: String) =
        callCoordinator.sendVideoRoomAnswer(targetMemberId, sdp)
    fun sendVideoRoomIce(targetMemberId: String, candidateJson: String) =
        callCoordinator.sendVideoRoomIce(targetMemberId, candidateJson)
    fun sendVideoRoomMediaFrame(targetMemberId: String, kind: String, payload: String) =
        callCoordinator.sendVideoRoomMediaFrame(targetMemberId, kind, payload)

    // --- Personal Standalone Multimodal AI Studio ---
    fun sendPersonalAiPrompt(prompt: String) = aiDelegate.sendPersonalAiPrompt(prompt)
    fun generatePersonalArtwork(prompt: String) = aiDelegate.generatePersonalArtwork(prompt)
    fun generatePersonalMusic(prompt: String, bpm: Int = 78, durationSec: Int = 14) =
        aiDelegate.generatePersonalMusic(prompt, bpm, durationSec)
    fun downloadAiModel(spec: OfflineModelSpec, useCnMirror: Boolean = true) =
        aiDelegate.downloadAiModel(spec, useCnMirror)
    fun cancelAiDownload() = aiDelegate.cancelAiDownload()
    fun loadTextModel(modelId: String) = aiDelegate.loadTextModel(modelId)
    fun unloadTextModel() = aiDelegate.unloadTextModel()
    fun importCustomModel(uri: Uri) = aiDelegate.importCustomModel(uri)
    fun deleteModel(modelId: String) = aiDelegate.deleteModel(modelId)

    // --- Chat History Privacy Policy & Local Cleanup ---
    fun setMemoryOnlyChat(enabled: Boolean) = chatPrivacyDelegate.setMemoryOnlyChat(enabled)
    fun setLocalAutoCleanMinutes(minutes: Int) = chatPrivacyDelegate.setLocalAutoCleanMinutes(minutes)
    fun clearAllLocalChatHistory() = chatPrivacyDelegate.clearAllLocalChatHistory()

    // --- Saved accounts & cleanup ---
    fun switchAccount(accountKey: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(loading = true, error = null) }
            val previousOwnerKey = chatPrivacyDelegate.currentOwnerKey()
            val memoryOnly = _uiState.value.memoryOnlyChat
            wsJob?.cancel()
            workspaceJob?.cancel()
            apiClient.disconnectWebSocket()
            clearMediaCaches()
            chatPrivacyDelegate.cleanupTempMediaFiles()
            chatPrivacyDelegate.clearVolatileState(purgeDiskForOwnerKey = if (memoryOnly) previousOwnerKey else null)

            val switched = sessionStore.switchToAccount(accountKey) ?: run {
                _uiState.update { it.copy(loading = false, error = "未找到目标网络账号记录") }
                return@launch
            }
            if (memoryOnly) {
                db.clientLocalMessageDao().deleteByOwner(switched.accountKey)
            }

            val isLocalHostAccount = switched.isLocalHost || switched.serverUrl.startsWith("http://127.0.0.1")
            val targetProfileId = switched.tsnetProfileId.ifBlank {
                if (isLocalHostAccount && switched.expectedFamilyId.isNotBlank()) {
                    "host_${switched.expectedFamilyId}"
                } else {
                    ""
                }
            }
            val svc = HearthMemberService.serviceInstance
            if (svc != null && targetProfileId.isNotBlank() &&
                svc.accessTsnetManager().hasPersistedProfile(targetProfileId)
            ) {
                if (svc.accessTsnetManager().state.value.profileId != targetProfileId ||
                    !svc.accessTsnetManager().state.value.connected
                ) {
                    svc.switchTsnetProfile(
                        profileId = targetProfileId,
                        hostname = switched.tsnetHostname.ifBlank { switched.displayName },
                        controlUrl = switched.tsnetControlUrl
                    )
                    repeat(16) {
                        val ts = svc.accessTsnetManager().state.value
                        if (ts.profileId == targetProfileId && (ts.connected || !ts.error.isNullOrBlank())) {
                            return@repeat
                        }
                        delay(400L)
                    }
                }
            }

            val (resolvedUrl, label) = if (isLocalHostAccount) {
                "http://127.0.0.1:${HearthProtocol.DEFAULT_PORT}" to "本机自建节点"
            } else {
                resolvePreferredBaseUrl(
                    tsTarget = switched.tsnetTarget,
                    primaryUrl = switched.serverUrl,
                    fallbackDomains = switched.fallbackDomains,
                    expectedFamilyId = switched.expectedFamilyId
                )
            }

            applyCipherKey(switched.familyPassphrase, switched.expectedFamilyId)
            svc?.syncMemberIdentityForP2p(switched.expectedFamilyId, switched.familyPassphrase)

            val liveServerInfo = if (resolvedUrl.isNotBlank()) {
                apiClient.fetchServerInfo(resolvedUrl).getOrNull()
            } else null
            val effectiveServerInfo = liveServerInfo ?: ServerInfoDto(
                familyId = switched.expectedFamilyId,
                familyName = switched.familyName.ifBlank { switched.expectedFamilyId.ifBlank { "HearthChat" } },
                memberCount = 0,
                roomCount = 0,
                adminRegistered = true,
                authorizedAdminAccount = switched.authorizedAccount,
                primaryDomain = switched.serverUrl,
                fallbackDomains = switched.fallbackDomains
            )

            _uiState.update {
                it.copy(
                    loading = false,
                    activeAccountKey = switched.accountKey,
                    serverUrl = resolvedUrl,
                    fallbackDomains = HearthProtocol.mergeDomains(resolvedUrl, switched.fallbackDomains),
                    tsnetTarget = switched.tsnetTarget,
                    tsnetProfileId = targetProfileId,
                    tsnetHostname = switched.tsnetHostname,
                    tsnetControlUrl = switched.tsnetControlUrl,
                    isLocalHost = isLocalHostAccount,
                    expectedFamilyId = switched.expectedFamilyId,
                    familyPassphrase = switched.familyPassphrase,
                    serverInfo = effectiveServerInfo,
                    token = switched.token,
                    rooms = emptyList(),
                    members = emptyList(),
                    activeRoom = null,
                    messages = emptyList(),
                    wsConnected = false,
                    p2pRelayActive = false,
                    p2pPendingCount = 0,
                    activeTransportLabel = label,
                    activeCall = null,
                    videoRoomJoined = false,
                    videoRoomMicMuted = false,
                    videoRoomCamOff = false,
                    currentUser = if (switched.token.isBlank()) {
                        null
                    } else {
                        MemberDto(
                            id = switched.userId,
                            displayName = switched.displayName,
                            roleLabel = switched.roleLabel,
                            phone = switched.phone,
                            online = true,
                            isAdmin = switched.isAdmin
                        )
                    },
                    notice = "已切换至网络：${effectiveServerInfo.familyName}"
                )
            }
            callCoordinator.clearAllSignals()
            if (switched.token.isNotBlank()) {
                loadWorkspaceAndConnect()
            }
        }
    }

    fun logout() {
        if (_uiState.value.videoRoomJoined) {
            leaveVideoRoom()
        }
        _uiState.value.activeCall?.let { cur ->
            viewModelScope.launch {
                runCatching { apiClient.sendWsFrame(WsClientFrame.CallHangup(cur.callId, cur.peerMemberId)) }
            }
        }
        callCoordinator.clearAllSignals()
        wsJob?.cancel()
        workspaceJob?.cancel()
        viewModelScope.launch {
            val ownerKey = chatPrivacyDelegate.currentOwnerKey()
            val memoryOnly = _uiState.value.memoryOnlyChat
            apiClient.disconnectWebSocket()
            clearMediaCaches()
            chatPrivacyDelegate.cleanupTempMediaFiles()
            chatPrivacyDelegate.clearVolatileState(purgeDiskForOwnerKey = if (memoryOnly) ownerKey else null)
            sessionStore.clearAuth()
            val preservedLock = sessionStore.sessionFlow.first().hasAppLock
            _uiState.update {
                it.copy(
                    token = "",
                    currentUser = null,
                    rooms = emptyList(),
                    messages = emptyList(),
                    activeRoom = null,
                    wsConnected = false,
                    p2pRelayActive = false,
                    p2pPendingCount = 0,
                    activeCall = null,
                    videoRoomJoined = false,
                    videoRoomMicMuted = false,
                    videoRoomCamOff = false,
                    hasAppLock = preservedLock,
                    appLocked = false,
                    notice = if (memoryOnly) "已下线并清空内存及本机临时记录" else it.notice
                )
            }
        }
    }

    private suspend fun handleUnauthorizedSession(reason: String) {
        val ownerKey = chatPrivacyDelegate.currentOwnerKey()
        callCoordinator.clearAllSignals()
        wsJob?.cancel()
        workspaceJob?.cancel()
        apiClient.disconnectWebSocket()
        clearMediaCaches()
        chatPrivacyDelegate.cleanupTempMediaFiles()
        chatPrivacyDelegate.clearVolatileState(purgeDiskForOwnerKey = if (_uiState.value.memoryOnlyChat) ownerKey else null)
        sessionStore.clearAuth()
        val preservedLock = sessionStore.sessionFlow.first().hasAppLock
        _uiState.update {
            it.copy(
                token = "",
                currentUser = null,
                rooms = emptyList(),
                messages = emptyList(),
                activeRoom = null,
                wsConnected = false,
                p2pRelayActive = false,
                p2pPendingCount = 0,
                activeCall = null,
                videoRoomJoined = false,
                videoRoomMicMuted = false,
                videoRoomCamOff = false,
                hasAppLock = preservedLock,
                appLocked = false,
                error = reason
            )
        }
    }

    fun clearRoomMessages(roomId: String) {
        HearthMemberService.dispatchAction(
            appContext,
            Intent(appContext, HearthMemberService::class.java).apply {
                action = HearthMemberService.ACTION_CLEAR_ROOM_MESSAGES
                putExtra(HearthMemberService.EXTRA_ROOM_ID, roomId)
            }
        )
    }

    fun clearAllMessages() {
        HearthMemberService.dispatchAction(
            appContext,
            Intent(appContext, HearthMemberService::class.java).apply {
                action = HearthMemberService.ACTION_CLEAR_ALL_MESSAGES
            }
        )
    }

    fun clearError() = _uiState.update { it.copy(error = null) }
    fun clearNotice() = _uiState.update { it.copy(notice = null) }
    fun reportUiError(message: String) = _uiState.update { it.copy(error = message) }
    fun reportUiNotice(message: String) = _uiState.update { it.copy(notice = message) }

    private fun clearMediaCaches() {
        imageBitmapCache.evictAll()
        voiceBytesCache.evictAll()
    }

    override fun onCleared() {
        chatPrivacyDelegate.stopAutoCleanScheduler()
        wsJob?.cancel()
        workspaceJob?.cancel()
        chatPrivacyDelegate.clearRamCachesSync()
        clearMediaCaches()
        chatPrivacyDelegate.cleanupTempMediaFiles()
        apiClient.close()
        super.onCleared()
    }
}
