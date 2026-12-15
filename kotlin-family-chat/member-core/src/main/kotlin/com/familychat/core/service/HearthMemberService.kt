package com.familychat.core.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import com.familychat.core.ai.AiCreativeEngine
import com.familychat.core.ai.ModelDownloadManager
import com.familychat.core.ai.OfflineAiEngine
import com.familychat.core.data.AuthorizedPhoneEntity
import com.familychat.core.data.HearthNodeDatabase
import com.familychat.core.data.MemberEntity
import com.familychat.core.data.ServerConfigEntity
import com.familychat.core.network.ChatApiClient
import com.familychat.core.network.KtorChatEngine
import com.familychat.core.security.AuthSecurity
import com.familychat.core.security.ServerKeystoreBox
import com.familychat.core.tunnel.CloudflareTunnelManager
import com.familychat.core.tunnel.TsnetMeshManager
import com.familychat.core.tunnel.TsnetState
import com.familychat.core.tunnel.TunnelKind
import com.familychat.core.tunnel.TunnelRuntimeState
import com.familychat.core.video.VideoRoomManager
import com.familychat.shared.AdminAuthorizePhoneResponse
import com.familychat.shared.AdminMetadataSnapshot
import com.familychat.shared.AdminOverviewDto
import com.familychat.shared.HearthProtocol
import com.familychat.shared.MemberDto
import com.familychat.shared.MessageDto
import com.familychat.shared.P2pRelayPacket
import com.familychat.shared.RoomDto
import com.familychat.shared.VideoRoomStateDto
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.util.UUID

data class MemberRuntimeState(
    val running: Boolean = false,
    val port: Int = HearthProtocol.DEFAULT_PORT,
    val familyName: String = "我的节点空间",
    val onlineCount: Int = 0,
    val paired: Boolean = false,
    val registrationLocked: Boolean = false,
    val boundFamilyId: String = "",
    val authorizedAdminAccount: String = "",
    val tsnet: TsnetState = TsnetState(),
    val tunnel: TunnelRuntimeState = TunnelRuntimeState(),
    val savedTunnelDomain: String = "",
    val fallbackDomains: List<String> = emptyList(),
    val savedTunnelToken: String = "",
    val videoRoomState: VideoRoomStateDto = VideoRoomStateDto(),
    val adminRole: String = "primary",
    val standbyFailoverActive: Boolean = false,
    val standbyBufferedMessages: Int = 0,
    val lastMetadataSyncAt: Long = 0L,
    val lastFailbackMigratedCount: Int = 0,
    val error: String? = null
)

/**
 * Unified Foreground Service for the single HearthChat app (`:admin-app`).
 * Hosts the local Ktor node (chat + Safari Web Portal + Multi-Party Video Room + WebRTC signaling),
 * Tailscale `tsnet` mesh sidecar, Cloudflare Tunnel fallback, and AI engines.
 */
class HearthMemberService : Service() {
    private val serviceExceptionHandler = CoroutineExceptionHandler { _, err ->
        _runtimeState.update { it.copy(error = err.message ?: "节点后台服务异常") }
    }
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO + serviceExceptionHandler)
    private lateinit var db: HearthNodeDatabase
    private lateinit var chatEngine: KtorChatEngine
    private lateinit var tunnelManager: CloudflareTunnelManager
    private lateinit var tsnetManager: TsnetMeshManager
    private lateinit var videoRoomManager: VideoRoomManager
    private lateinit var aiEngine: OfflineAiEngine
    private lateinit var modelDownloadManager: ModelDownloadManager
    private lateinit var creativeEngine: AiCreativeEngine

    private val provisionMutex = Mutex()
    private val nodeLifecycleMutex = Mutex()
    private val p2pApiClient = ChatApiClient()
    private var autoCleanJob: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    @Volatile
    private var isForegroundActive: Boolean = false

    private fun ensureForeground(content: String) {
        if (!isForegroundActive) {
            runCatching {
                startForeground(NOTIFICATION_ID, buildNotification(content))
                isForegroundActive = true
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        db = HearthNodeDatabase.getInstance(this)
        aiEngine = OfflineAiEngine.getInstance(this)
        modelDownloadManager = ModelDownloadManager(this, serviceScope)
        creativeEngine = AiCreativeEngine(this)
        tunnelManager = CloudflareTunnelManager(this, serviceScope)
        tsnetManager = TsnetMeshManager(this)
        videoRoomManager = VideoRoomManager()

        chatEngine = KtorChatEngine(
            db = db,
            mediaDir = File(filesDir, "hearth_media").apply { mkdirs() },
            videoRoomManager = videoRoomManager,
            tsnetAddressProvider = {
                val ts = tsnetManager.state.value
                ts.dnsName.ifBlank { ts.tailscaleIp }
            },
            onRegistrationLockChanged = { locked ->
                _runtimeState.update { it.copy(registrationLocked = locked) }
            },
            onFallbackDomainsChanged = { primary, fallbacks ->
                _runtimeState.update { cur ->
                    cur.copy(
                        savedTunnelDomain = primary.ifBlank { cur.savedTunnelDomain },
                        fallbackDomains = fallbacks
                    )
                }
            },
            onMetadataSynced = { syncedAt ->
                _runtimeState.update { it.copy(lastMetadataSyncAt = syncedAt) }
            },
            onP2pForwardNeeded = { packet ->
                broadcastP2pPacketToPeers(packet, excludeIp = packet.senderTsnetIp)
            },
            onProcessChannelAi = { channelKey, channelName, captionOrText, imageBase64, recentContext ->
                aiEngine.processChannelMessage(channelKey, channelName, captionOrText, imageBase64, recentContext)
            }
        )

        serviceInstance = this
        createNotificationChannel()

        serviceScope.launch {
            loadPersistedConfigAndAutoStart()
        }
        serviceScope.launch {
            runCatching { aiEngine.autoLoadSavedOrAvailableModel() }
        }

        serviceScope.launch {
            db.messageDao().observeTotalCount().collect { total ->
                _runtimeState.update { it.copy(standbyBufferedMessages = total) }
            }
        }
        serviceScope.launch {
            chatEngine.onlineMemberIds.collect { ids ->
                _runtimeState.update { it.copy(onlineCount = ids.size) }
            }
        }
        serviceScope.launch {
            tsnetManager.state.collect { ts ->
                _runtimeState.update { it.copy(tsnet = ts) }
                updateNotificationSummary()
            }
        }
        serviceScope.launch {
            tunnelManager.state.collect { t ->
                _runtimeState.update { it.copy(tunnel = t) }
                updateNotificationSummary()
            }
        }
        serviceScope.launch {
            videoRoomManager.state.collect { roomSt ->
                _runtimeState.update { it.copy(videoRoomState = roomSt) }
                if (_runtimeState.value.running) {
                    runCatching { chatEngine.broadcastVideoRoomState(roomSt) }
                }
            }
        }
    }

    private suspend fun loadPersistedConfigAndAutoStart() {
        val configDao = db.configDao()
        val savedFamily = configDao.getValue(KtorChatEngine.KEY_FAMILY_NAME).orEmpty().ifBlank { "我的私密家庭节点" }
        val savedPort = configDao.getValue(KEY_SAVED_PORT)?.toIntOrNull() ?: HearthProtocol.DEFAULT_PORT
        val savedDomain = configDao.getValue(KtorChatEngine.KEY_TUNNEL_DOMAIN).orEmpty()
        val extraFallbacks = configDao.getValue(KtorChatEngine.KEY_FALLBACK_DOMAINS).orEmpty()
            .split(",")
            .map { it.trim() }
            .filter { it.isNotBlank() }
        val mergedDomains = HearthProtocol.mergeDomains(savedDomain, extraFallbacks)
        val rawToken = configDao.getValue(KtorChatEngine.KEY_TUNNEL_TOKEN)
        val savedToken = ServerKeystoreBox.unseal(rawToken)
        if (savedToken.isNotBlank() && !ServerKeystoreBox.isSealed(rawToken)) {
            configDao.setValue(ServerConfigEntity(KtorChatEngine.KEY_TUNNEL_TOKEN, ServerKeystoreBox.seal(savedToken)))
        }
        val savedFamilyId = configDao.getValue(KtorChatEngine.KEY_FAMILY_ID).orEmpty().ifBlank {
            UUID.randomUUID().toString().also {
                configDao.setValue(ServerConfigEntity(KtorChatEngine.KEY_FAMILY_ID, it))
            }
        }
        val savedAdmin = configDao.getValue(KtorChatEngine.KEY_AUTHORIZED_ADMIN).orEmpty()
        val registrationLocked = configDao.getValue(KtorChatEngine.KEY_REGISTRATION_LOCKED) == "true"
        val adminRole = configDao.getValue(KtorChatEngine.KEY_ADMIN_ROLE).orEmpty().ifBlank { "primary" }
        val standbyFailoverActive = configDao.getValue(KtorChatEngine.KEY_STANDBY_FAILOVER_ACTIVE) == "true"
        val lastMetadataSyncAt = configDao.getValue(KtorChatEngine.KEY_HA_LAST_SYNC_AT)?.toLongOrNull() ?: 0L

        // Ensure node is paired & ready locally even for standalone Member APK use
        configDao.setValue(ServerConfigEntity(KtorChatEngine.KEY_PAIRED, "true"))

        _runtimeState.value = _runtimeState.value.copy(
            familyName = savedFamily,
            port = savedPort,
            paired = true,
            registrationLocked = registrationLocked,
            boundFamilyId = savedFamilyId,
            authorizedAdminAccount = savedAdmin,
            savedTunnelDomain = savedDomain,
            fallbackDomains = mergedDomains,
            savedTunnelToken = savedToken,
            adminRole = adminRole,
            standbyFailoverActive = standbyFailoverActive,
            lastMetadataSyncAt = lastMetadataSyncAt
        )

        // Start local Ktor engine before resuming tsnet sidecar so incoming tailnet connections have an active backend
        startNodeSuspend(savedPort, savedFamily)

        // Resume tsnet for the last active network profile (if persisted)
        val savedActiveProfile = configDao.getValue(KEY_ACTIVE_TSNET_PROFILE).orEmpty().ifBlank { "default" }
        if (tsnetManager.hasPersistedProfile(savedActiveProfile)) {
            val host = configDao.getValue("${KEY_TSNET_PROFILE_HOST_PREFIX}$savedActiveProfile")
                ?.takeIf { it.isNotBlank() }
                ?: configDao.getValue(KtorChatEngine.KEY_TSNET_HOSTNAME).orEmpty()
            val control = configDao.getValue("${KEY_TSNET_PROFILE_CTRL_PREFIX}$savedActiveProfile")
                ?.takeIf { it.isNotBlank() }
                ?: configDao.getValue(KtorChatEngine.KEY_TSNET_CONTROL_URL).orEmpty()
            val dnsAddr = tunnelManager.ensureSharedDnsProxyAddress()
            tsnetManager.start(
                hostname = host,
                authKey = "",
                controlUrl = control,
                localBackendPort = savedPort,
                listenPort = savedPort,
                localDnsProxyAddr = dnsAddr,
                profileId = savedActiveProfile
            )
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                val port = intent.getIntExtra(EXTRA_PORT, HearthProtocol.DEFAULT_PORT)
                val familyName = intent.getStringExtra(EXTRA_FAMILY_NAME).orEmpty()
                _runtimeState.value = _runtimeState.value.copy(error = null)
                ensureForeground("正在启动 HearthChat 节点服务...")
                serviceScope.launch { startNodeSuspend(port, familyName) }
            }

            ACTION_JOIN_TSNET -> {
                val authKey = intent.getStringExtra(EXTRA_TSNET_AUTH_KEY).orEmpty()
                val hostname = intent.getStringExtra(EXTRA_TSNET_HOSTNAME).orEmpty()
                val controlUrl = intent.getStringExtra(EXTRA_TSNET_CONTROL_URL).orEmpty()
                val requestedProfileId = intent.getStringExtra(EXTRA_TSNET_PROFILE_ID).orEmpty()
                ensureForeground("正在加入 Tailscale tsnet 组网...")
                serviceScope.launch {
                    if (!_runtimeState.value.running) {
                        startNodeSuspend(_runtimeState.value.port, _runtimeState.value.familyName)
                    }
                    val fallbackHostProfile = _runtimeState.value.boundFamilyId
                        .takeIf { it.isNotBlank() }
                        ?.let { "host_$it" }
                        ?: "default"
                    val profileId = tsnetManager.sanitizeProfileId(
                        requestedProfileId.ifBlank { fallbackHostProfile }
                    )
                    val configDao = db.configDao()
                    configDao.setValue(ServerConfigEntity(KEY_ACTIVE_TSNET_PROFILE, profileId))
                    if (hostname.isNotBlank()) {
                        configDao.setValue(ServerConfigEntity(KtorChatEngine.KEY_TSNET_HOSTNAME, hostname.trim()))
                        configDao.setValue(ServerConfigEntity("${KEY_TSNET_PROFILE_HOST_PREFIX}$profileId", hostname.trim()))
                    }
                    configDao.setValue(ServerConfigEntity(KtorChatEngine.KEY_TSNET_CONTROL_URL, controlUrl.trim()))
                    configDao.setValue(ServerConfigEntity("${KEY_TSNET_PROFILE_CTRL_PREFIX}$profileId", controlUrl.trim()))
                    val dnsAddr = tunnelManager.ensureSharedDnsProxyAddress()
                    tsnetManager.start(
                        hostname = hostname,
                        authKey = authKey,
                        controlUrl = controlUrl,
                        localBackendPort = _runtimeState.value.port,
                        listenPort = _runtimeState.value.port,
                        localDnsProxyAddr = dnsAddr,
                        profileId = profileId
                    )
                }
            }

            ACTION_SWITCH_TSNET_PROFILE -> {
                val profileId = intent.getStringExtra(EXTRA_TSNET_PROFILE_ID).orEmpty()
                val hostname = intent.getStringExtra(EXTRA_TSNET_HOSTNAME).orEmpty()
                val controlUrl = intent.getStringExtra(EXTRA_TSNET_CONTROL_URL).orEmpty()
                if (profileId.isNotBlank()) {
                    ensureForeground("正在切换 tsnet 网络通道...")
                    serviceScope.launch {
                        switchTsnetProfile(profileId, hostname, controlUrl)
                    }
                }
            }

            ACTION_STOP_TSNET -> {
                ensureForeground("正在断开 Tailscale tsnet 节点...")
                tsnetManager.stop()
            }

            ACTION_RESET_TSNET -> {
                val targetProfileId = intent.getStringExtra(EXTRA_TSNET_PROFILE_ID).orEmpty()
                ensureForeground("正在重置 tsnet 节点身份...")
                tsnetManager.resetIdentityAndStop(targetProfileId)
            }

            ACTION_SAVE_LOCAL_ADMIN -> {
                val adminAccount = intent.getStringExtra(EXTRA_PHONE).orEmpty()
                val displayName = intent.getStringExtra(EXTRA_DISPLAY_NAME).orEmpty()
                val password = intent.getStringExtra(EXTRA_PASSWORD).orEmpty()
                val familyName = intent.getStringExtra(EXTRA_FAMILY_NAME).orEmpty()
                _runtimeState.value = _runtimeState.value.copy(error = null)
                ensureForeground("正在初始化本机节点账号...")
                serviceScope.launch {
                    saveLocalNodeAccount(adminAccount, displayName, password, familyName)
                }
            }

            ACTION_SAVE_TUNNEL_CONFIG -> {
                val tunnelToken = intent.getStringExtra(EXTRA_TUNNEL_TOKEN).orEmpty()
                val tunnelDomain = intent.getStringExtra(EXTRA_TUNNEL_DOMAIN).orEmpty()
                val familyName = intent.getStringExtra(EXTRA_FAMILY_NAME).orEmpty()
                val standbySaveOnly = intent.getBooleanExtra(EXTRA_STANDBY_SAVE_ONLY, false)
                _runtimeState.value = _runtimeState.value.copy(error = null)
                ensureForeground(if (standbySaveOnly) "正在保存备用端故障接管隧道配置..." else "正在启动 Cloudflare 兜底隧道...")
                serviceScope.launch {
                    saveTunnelConfigAndStart(tunnelToken, tunnelDomain, familyName, standbySaveOnly)
                }
            }

            ACTION_SET_ADMIN_ROLE -> {
                ensureForeground("正在切换主备管理端角色...")
                val role = if (intent.getStringExtra(EXTRA_ADMIN_ROLE) == "standby") "standby" else "primary"
                serviceScope.launch {
                    setAdminRoleInternal(role)
                }
            }

            ACTION_START_TUNNEL -> {
                _runtimeState.value = _runtimeState.value.copy(error = null)
                ensureForeground("正在连接隧道兜底与 Safari Web 入口...")
                serviceScope.launch {
                    val configDao = db.configDao()
                    val domain = (intent.getStringExtra(EXTRA_TUNNEL_DOMAIN)?.takeIf { it.isNotBlank() }
                        ?: configDao.getValue(KtorChatEngine.KEY_TUNNEL_DOMAIN).orEmpty()).trim()
                    val rawToken = configDao.getValue(KtorChatEngine.KEY_TUNNEL_TOKEN)
                    val storedToken = ServerKeystoreBox.unseal(rawToken)
                    val token = (intent.getStringExtra(EXTRA_TUNNEL_TOKEN)?.takeIf { it.isNotBlank() } ?: storedToken).trim()
                    if (token.isBlank()) {
                        _runtimeState.value = _runtimeState.value.copy(error = "请先填写并保存 Cloudflare Tunnel Token")
                        return@launch
                    }
                    if (!_runtimeState.value.running) {
                        startNodeSuspend(_runtimeState.value.port, _runtimeState.value.familyName)
                    }
                    if (!tunnelManager.state.value.running) {
                        tunnelManager.start(token, domain, TunnelKind.DEDICATED)
                    }
                }
            }

            ACTION_STOP_TUNNEL -> {
                ensureForeground("正在停止内网穿透隧道...")
                tunnelManager.stop()
            }

            ACTION_SAVE_FALLBACK_DOMAINS -> {
                val primary = intent.getStringExtra(EXTRA_TUNNEL_DOMAIN).orEmpty()
                val rawFallbacks = intent.getStringExtra(EXTRA_FALLBACK_DOMAINS).orEmpty()
                ensureForeground("正在同步多域名兜底配置...")
                serviceScope.launch {
                    saveFallbackDomains(primary, rawFallbacks)
                }
            }

            ACTION_REMOVE_MEMBER -> {
                ensureForeground("正在更新家庭成员授权...")
                val memberId = intent.getStringExtra(EXTRA_MEMBER_ID).orEmpty()
                if (memberId.isNotBlank()) {
                    serviceScope.launch {
                        val target = db.memberDao().findById(memberId)
                        if (target != null && !target.isAdmin) {
                            db.memberDao().bumpTokenVersion(memberId)
                            db.memberDao().deleteById(memberId)
                            if (target.phone.isNotBlank()) {
                                db.authorizedPhoneDao().deleteByPhone(HearthProtocol.normalizePhone(target.phone))
                            }
                            chatEngine.kickMember(memberId)
                        }
                    }
                }
            }

            ACTION_CLEAR_ROOM_MESSAGES -> {
                ensureForeground("正在清理频道消息记录...")
                val roomId = intent.getStringExtra(EXTRA_ROOM_ID).orEmpty()
                if (roomId.isNotBlank()) serviceScope.launch { chatEngine.clearRoomMessages(roomId) }
            }

            ACTION_CLEAR_ALL_MESSAGES -> {
                ensureForeground("正在清理节点本地消息...")
                serviceScope.launch { chatEngine.clearAllRoomMessages() }
            }

            ACTION_STOP -> {
                ensureForeground("正在停止 HearthChat 节点服务...")
                stopNode()
                stopSelf()
            }

            else -> {
                ensureForeground("HearthChat 节点服务运行中")
            }
        }
        return START_STICKY
    }

    private suspend fun startNodeSuspend(port: Int, familyName: String) {
        nodeLifecycleMutex.withLock {
            runCatching {
                acquireLocks()
                val configDao = db.configDao()
                val existingFamilyName = configDao.getValue(KtorChatEngine.KEY_FAMILY_NAME).orEmpty()
                val resolvedFamilyName = familyName.trim().ifBlank { existingFamilyName }.ifBlank { "我的私密家庭节点" }
                configDao.setValue(ServerConfigEntity(KtorChatEngine.KEY_FAMILY_NAME, resolvedFamilyName))
                configDao.setValue(ServerConfigEntity(KEY_SAVED_PORT, port.toString()))
                configDao.setValue(ServerConfigEntity(KtorChatEngine.KEY_PAIRED, "true"))

                chatEngine.start(port)
                startAutoCleanScheduler()

                val savedDomain = configDao.getValue(KtorChatEngine.KEY_TUNNEL_DOMAIN).orEmpty()
                val extraFallbacks = configDao.getValue(KtorChatEngine.KEY_FALLBACK_DOMAINS).orEmpty()
                    .split(",")
                    .map { it.trim() }
                    .filter { it.isNotBlank() }
                val mergedDomains = HearthProtocol.mergeDomains(savedDomain, extraFallbacks)
                val savedToken = ServerKeystoreBox.unseal(configDao.getValue(KtorChatEngine.KEY_TUNNEL_TOKEN))
                val savedFamilyId = configDao.getValue(KtorChatEngine.KEY_FAMILY_ID).orEmpty()
                val savedAdmin = configDao.getValue(KtorChatEngine.KEY_AUTHORIZED_ADMIN).orEmpty()
                val registrationLocked = configDao.getValue(KtorChatEngine.KEY_REGISTRATION_LOCKED) == "true"
                val adminRole = configDao.getValue(KtorChatEngine.KEY_ADMIN_ROLE).orEmpty().ifBlank { "primary" }
                val standbyFailoverActive = configDao.getValue(KtorChatEngine.KEY_STANDBY_FAILOVER_ACTIVE) == "true"

                _runtimeState.value = _runtimeState.value.copy(
                    running = true,
                    port = port,
                    familyName = resolvedFamilyName,
                    paired = true,
                    registrationLocked = registrationLocked,
                    boundFamilyId = savedFamilyId,
                    authorizedAdminAccount = savedAdmin,
                    savedTunnelDomain = savedDomain,
                    fallbackDomains = mergedDomains,
                    savedTunnelToken = savedToken,
                    onlineCount = chatEngine.onlineMemberIds.value.size,
                    adminRole = adminRole,
                    standbyFailoverActive = standbyFailoverActive,
                    error = null
                )

                val shouldStartTunnelNow = adminRole != "standby" || standbyFailoverActive
                if (shouldStartTunnelNow && savedToken.isNotBlank() && !tunnelManager.state.value.running) {
                    tunnelManager.start(savedToken, savedDomain, TunnelKind.DEDICATED)
                } else if (adminRole == "standby" && !standbyFailoverActive && tunnelManager.state.value.running) {
                    tunnelManager.stop()
                }
                updateNotificationSummary()
            }.onFailure { err ->
                _runtimeState.value = _runtimeState.value.copy(
                    running = false,
                    error = err.message ?: "节点服务启动失败"
                )
            }
        }
    }

    suspend fun saveLocalNodeAccountAndEnsureRunning(
        adminAccount: String,
        displayName: String,
        password: String,
        familyName: String
    ): Result<Unit> {
        ensureForeground("正在初始化本机节点账号...")
        saveLocalNodeAccount(adminAccount, displayName, password, familyName)
        val rt = _runtimeState.value
        return if (rt.running && rt.error.isNullOrBlank()) {
            Result.success(Unit)
        } else {
            Result.failure(IllegalStateException(rt.error ?: "本机家庭节点尚未启动就绪"))
        }
    }

    fun clearRuntimeError() {
        _runtimeState.value = _runtimeState.value.copy(error = null)
    }

    private suspend fun saveLocalNodeAccount(
        adminAccount: String,
        displayName: String,
        password: String,
        familyName: String
    ) {
        provisionMutex.withLock {
            _runtimeState.value = _runtimeState.value.copy(error = null)
            val cleanAccount = HearthProtocol.normalizePhone(adminAccount)
            val cleanName = displayName.trim().ifBlank { cleanAccount.ifBlank { "节点管理员" } }
            if (cleanAccount.length < 3 || password.length < 4) {
                _runtimeState.value = _runtimeState.value.copy(error = "请提供至少 3 位账号与至少 4 位密码")
                return
            }

            val configDao = db.configDao()
            val storedAdmin = HearthProtocol.normalizePhone(configDao.getValue(KtorChatEngine.KEY_AUTHORIZED_ADMIN).orEmpty())
            val existingAdminEntity = db.memberDao().findAdmin()
            val lockedAdminAccount = storedAdmin.ifBlank {
                HearthProtocol.normalizePhone(existingAdminEntity?.phone.orEmpty())
            }
            if (lockedAdminAccount.isNotBlank() && !lockedAdminAccount.equals(cleanAccount, ignoreCase = true)) {
                _runtimeState.value = _runtimeState.value.copy(
                    error = "本机管理端仅支持唯一主管理员账号「$lockedAdminAccount」，不可创建或切换第二个账号"
                )
                return
            }

            if (configDao.getValue(KtorChatEngine.KEY_FAMILY_ID).isNullOrBlank()) {
                configDao.setValue(ServerConfigEntity(KtorChatEngine.KEY_FAMILY_ID, UUID.randomUUID().toString()))
            }
            val boundFamilyId = configDao.getValue(KtorChatEngine.KEY_FAMILY_ID).orEmpty()
            val resolvedFamilyName = familyName.trim()
                .ifBlank { configDao.getValue(KtorChatEngine.KEY_FAMILY_NAME).orEmpty() }
                .ifBlank { "${cleanName}的家庭节点" }

            configDao.setValue(ServerConfigEntity(KtorChatEngine.KEY_PAIRED, "true"))
            configDao.setValue(ServerConfigEntity(KtorChatEngine.KEY_FAMILY_NAME, resolvedFamilyName))
            configDao.setValue(ServerConfigEntity(KtorChatEngine.KEY_AUTHORIZED_ADMIN, cleanAccount))

            val pwdSalt = AuthSecurity.generateSalt()
            val pwdHash = AuthSecurity.hashPin(password, pwdSalt)
            val existingAdmin = db.memberDao().findByPhone(cleanAccount) ?: db.memberDao().findAdmin()
            val adminMemberId = if (existingAdmin != null) {
                db.memberDao().updateAdminAccount(
                    id = existingAdmin.id,
                    phone = cleanAccount,
                    displayName = cleanName,
                    roleLabel = "节点主人",
                    pinHash = pwdHash,
                    salt = pwdSalt
                )
                db.memberDao().setOnlyAdminByAccount(cleanAccount)
                existingAdmin.id
            } else {
                val created = MemberEntity(
                    id = UUID.randomUUID().toString(),
                    displayName = cleanName,
                    roleLabel = "节点主人",
                    pinHash = pwdHash,
                    salt = pwdSalt,
                    createdAt = System.currentTimeMillis(),
                    isAdmin = true,
                    tokenVersion = 1,
                    phone = cleanAccount
                )
                db.memberDao().insert(created)
                created.id
            }

            val localPasscode = AuthSecurity.generatePasscode16()
            val passcodeSalt = AuthSecurity.generateSalt()
            val passcodeHash = AuthSecurity.hashPin(localPasscode, passcodeSalt)
            configDao.setValue(ServerConfigEntity(KtorChatEngine.KEY_ADMIN_PASSCODE_SALT, passcodeSalt))
            configDao.setValue(ServerConfigEntity(KtorChatEngine.KEY_ADMIN_PASSCODE_HASH, passcodeHash))
            db.authorizedPhoneDao().insert(
                AuthorizedPhoneEntity(
                    phone = cleanAccount,
                    note = "本机账号（$cleanName）",
                    passcode = ServerKeystoreBox.seal(localPasscode),
                    passcodeHash = passcodeHash,
                    passcodeSalt = passcodeSalt,
                    syncedToManager = true,
                    createdAt = System.currentTimeMillis(),
                    usedByMemberId = adminMemberId,
                    usedByDisplayName = cleanName
                )
            )

            _runtimeState.value = _runtimeState.value.copy(
                familyName = resolvedFamilyName,
                paired = true,
                boundFamilyId = boundFamilyId,
                authorizedAdminAccount = cleanAccount,
                error = null
            )

            if (!_runtimeState.value.running) {
                startNodeSuspend(_runtimeState.value.port, resolvedFamilyName)
            }
        }
    }

    private suspend fun saveTunnelConfigAndStart(
        tunnelToken: String,
        tunnelDomain: String,
        familyName: String,
        standbySaveOnly: Boolean = false
    ) {
        provisionMutex.withLock {
            val cleanToken = tunnelToken.trim()
            val rawDomain = tunnelDomain.trim()
            if (cleanToken.isBlank()) {
                _runtimeState.value = _runtimeState.value.copy(error = "请输入您自己的 Cloudflare Tunnel Token")
                return
            }
            if (rawDomain.startsWith("http://", ignoreCase = true)) {
                _runtimeState.value = _runtimeState.value.copy(error = "兜底域名仅支持 HTTPS，禁止明文 HTTP")
                return
            }

            val configDao = db.configDao()
            val resolvedDomain = if (rawDomain.isNotBlank()) {
                val candidate = HearthProtocol.resolveHttpsUrl(rawDomain)
                if (!HearthProtocol.isValidDomainUrl(candidate)) {
                    _runtimeState.value = _runtimeState.value.copy(error = "HTTPS 域名格式无效，请检查如 home.example.com")
                    return
                }
                candidate
            } else {
                configDao.getValue(KtorChatEngine.KEY_TUNNEL_DOMAIN).orEmpty()
            }

            val resolvedFamilyName = familyName.trim()
                .ifBlank { configDao.getValue(KtorChatEngine.KEY_FAMILY_NAME).orEmpty() }
                .ifBlank { "我的家庭节点" }
            if (configDao.getValue(KtorChatEngine.KEY_FAMILY_ID).isNullOrBlank()) {
                configDao.setValue(ServerConfigEntity(KtorChatEngine.KEY_FAMILY_ID, UUID.randomUUID().toString()))
            }
            configDao.setValue(ServerConfigEntity(KtorChatEngine.KEY_PAIRED, "true"))
            configDao.setValue(ServerConfigEntity(KtorChatEngine.KEY_FAMILY_NAME, resolvedFamilyName))
            if (resolvedDomain.isNotBlank()) {
                configDao.setValue(ServerConfigEntity(KtorChatEngine.KEY_TUNNEL_DOMAIN, resolvedDomain))
            }
            configDao.setValue(ServerConfigEntity(KtorChatEngine.KEY_TUNNEL_TOKEN, ServerKeystoreBox.seal(cleanToken)))

            val currentFamilyId = configDao.getValue(KtorChatEngine.KEY_FAMILY_ID).orEmpty()
            val extraFallbacks = configDao.getValue(KtorChatEngine.KEY_FALLBACK_DOMAINS).orEmpty()
                .split(",")
                .map { it.trim() }
                .filter { it.isNotBlank() }
            val mergedDomains = HearthProtocol.mergeDomains(resolvedDomain, extraFallbacks)
            configDao.setValue(ServerConfigEntity(KtorChatEngine.KEY_FALLBACK_DOMAINS, mergedDomains.joinToString(",")))

            val adminRole = configDao.getValue(KtorChatEngine.KEY_ADMIN_ROLE).orEmpty().ifBlank { _runtimeState.value.adminRole }
            val standbyFailoverActive = configDao.getValue(KtorChatEngine.KEY_STANDBY_FAILOVER_ACTIVE) == "true"
            val deferStart = standbySaveOnly || (adminRole == "standby" && !standbyFailoverActive)

            val wasRunning = _runtimeState.value.running
            _runtimeState.value = _runtimeState.value.copy(
                paired = true,
                boundFamilyId = currentFamilyId,
                familyName = resolvedFamilyName,
                savedTunnelDomain = resolvedDomain,
                fallbackDomains = mergedDomains,
                savedTunnelToken = cleanToken,
                error = null
            )

            if (!deferStart) {
                if (wasRunning) {
                    tunnelManager.start(cleanToken, resolvedDomain, TunnelKind.DEDICATED)
                    if (resolvedDomain.isNotBlank() || mergedDomains.isNotEmpty()) {
                        chatEngine.broadcastFallbackDomains(resolvedDomain, mergedDomains)
                    }
                } else {
                    startNodeSuspend(_runtimeState.value.port, resolvedFamilyName)
                }
            } else {
                if (!wasRunning) {
                    startNodeSuspend(_runtimeState.value.port, resolvedFamilyName)
                }
                if (tunnelManager.state.value.running) {
                    tunnelManager.stop()
                }
            }
        }
    }

    private suspend fun saveFallbackDomains(primaryRaw: String, rawList: String) {
        provisionMutex.withLock {
            val configDao = db.configDao()
            val existingPrimary = configDao.getValue(KtorChatEngine.KEY_TUNNEL_DOMAIN).orEmpty()
            val resolvedPrimary = if (primaryRaw.isNotBlank()) {
                HearthProtocol.resolveHttpsUrl(primaryRaw)
            } else {
                existingPrimary
            }
            val parsedList = rawList.split(",", "\n", ";")
                .map { it.trim() }
                .filter { it.isNotBlank() }
            if (parsedList.any { it.startsWith("http://", ignoreCase = true) } ||
                resolvedPrimary.startsWith("http://", ignoreCase = true)
            ) {
                _runtimeState.value = _runtimeState.value.copy(error = "兜底域名仅支持 HTTPS，禁止明文 HTTP")
                return
            }
            val merged = HearthProtocol.mergeDomains(resolvedPrimary, parsedList)
            if (resolvedPrimary.isNotBlank()) {
                configDao.setValue(ServerConfigEntity(KtorChatEngine.KEY_TUNNEL_DOMAIN, resolvedPrimary))
            }
            configDao.setValue(ServerConfigEntity(KtorChatEngine.KEY_FALLBACK_DOMAINS, merged.joinToString(",")))
            _runtimeState.value = _runtimeState.value.copy(
                savedTunnelDomain = resolvedPrimary,
                fallbackDomains = merged,
                error = null
            )
            if (_runtimeState.value.running) {
                chatEngine.broadcastFallbackDomains(resolvedPrimary, merged)
            }
        }
    }

    private fun startAutoCleanScheduler() {
        autoCleanJob?.cancel()
        autoCleanJob = serviceScope.launch {
            while (isActive) {
                runCatching { chatEngine.runScheduledAutoClean() }
                runCatching { if (_runtimeState.value.running) wakeLock?.acquire(WAKE_LOCK_TIMEOUT_MS) }
                delay(15 * 60 * 1000L)
            }
        }
    }

    private fun updateNotificationSummary() {
        if (!_runtimeState.value.running) return
        val ts = _runtimeState.value.tsnet
        val tun = _runtimeState.value.tunnel
        val text = buildString {
            append(if (ts.connected) "tsnet已组网(${ts.tailscaleIp})" else "tsnet待组网")
            append(" · ")
            append(if (tun.connected) "隧道兜底在线" else "本地节点运行中")
        }
        runCatching {
            getSystemService(NotificationManager::class.java)?.notify(NOTIFICATION_ID, buildNotification(text))
        }
    }

    private fun stopNode() {
        autoCleanJob?.cancel()
        autoCleanJob = null
        videoRoomManager.clear()
        tsnetManager.stop()
        tunnelManager.stop()
        tunnelManager.shutdownSharedDnsProxy()
        chatEngine.stop()
        releaseLocks()
        isForegroundActive = false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
        _runtimeState.update { it.copy(running = false, onlineCount = 0) }
    }

    private fun acquireLocks() {
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        if (wakeLock == null) {
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "HearthChat::MemberWakeLock").apply {
                setReferenceCounted(false)
                acquire(WAKE_LOCK_TIMEOUT_MS)
            }
        } else {
            wakeLock?.acquire(WAKE_LOCK_TIMEOUT_MS)
        }
        val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        if (wifiLock == null) {
            @Suppress("DEPRECATION")
            wifiLock = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "HearthChat::MemberWifiLock").apply {
                setReferenceCounted(false)
                acquire()
            }
        }
    }

    private fun releaseLocks() {
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
        wifiLock?.let { if (it.isHeld) it.release() }
        wifiLock = null
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(CHANNEL_ID, "HearthChat 成员节点服务", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun buildNotification(content: String): Notification {
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        return builder
            .setContentTitle("HearthChat 节点在线")
            .setContentText(content)
            .setSmallIcon(android.R.drawable.stat_notify_chat)
            .setOngoing(true)
            .build()
    }

    override fun onDestroy() {
        if (serviceInstance === this) serviceInstance = null
        stopNode()
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private suspend fun setAdminRoleInternal(role: String) {
        val configDao = db.configDao()
        configDao.setValue(ServerConfigEntity(KtorChatEngine.KEY_ADMIN_ROLE, role))
        if (role == "primary") {
            configDao.setValue(ServerConfigEntity(KtorChatEngine.KEY_STANDBY_FAILOVER_ACTIVE, "false"))
            _runtimeState.value = _runtimeState.value.copy(adminRole = "primary", standbyFailoverActive = false)
            val token = ServerKeystoreBox.unseal(configDao.getValue(KtorChatEngine.KEY_TUNNEL_TOKEN))
            val domain = configDao.getValue(KtorChatEngine.KEY_TUNNEL_DOMAIN).orEmpty()
            if (token.isNotBlank() && !tunnelManager.state.value.running) {
                tunnelManager.start(token, domain, TunnelKind.DEDICATED)
            }
        } else {
            val failover = configDao.getValue(KtorChatEngine.KEY_STANDBY_FAILOVER_ACTIVE) == "true"
            _runtimeState.value = _runtimeState.value.copy(adminRole = "standby", standbyFailoverActive = failover)
            if (!failover && tunnelManager.state.value.running) {
                tunnelManager.stop()
            }
        }
        updateNotificationSummary()
    }

    suspend fun setStandbyFailoverTunnelActive(active: Boolean) {
        val configDao = db.configDao()
        configDao.setValue(ServerConfigEntity(KtorChatEngine.KEY_STANDBY_FAILOVER_ACTIVE, active.toString()))
        _runtimeState.value = _runtimeState.value.copy(standbyFailoverActive = active)
        if (active) {
            val token = ServerKeystoreBox.unseal(configDao.getValue(KtorChatEngine.KEY_TUNNEL_TOKEN))
            val domain = configDao.getValue(KtorChatEngine.KEY_TUNNEL_DOMAIN).orEmpty()
            if (token.isNotBlank() && !tunnelManager.state.value.running) {
                tunnelManager.start(token, domain, TunnelKind.DEDICATED)
            }
        } else {
            if (tunnelManager.state.value.running) {
                tunnelManager.stop()
            }
        }
        updateNotificationSummary()
    }

    suspend fun syncMemberIdentityForP2p(familyId: String, cipherKey: String) {
        chatEngine.syncMemberIdentityForP2p(familyId, cipherKey)
    }

    suspend fun applyHaMetadataSnapshot(snapshot: AdminMetadataSnapshot) {
        chatEngine.applyMetadataSnapshot(snapshot)
        _runtimeState.value = _runtimeState.value.copy(
            boundFamilyId = snapshot.familyId.ifBlank { _runtimeState.value.boundFamilyId },
            familyName = snapshot.familyName.ifBlank { _runtimeState.value.familyName },
            authorizedAdminAccount = snapshot.authorizedAdminAccount.ifBlank { _runtimeState.value.authorizedAdminAccount },
            registrationLocked = snapshot.registrationLocked,
            savedTunnelDomain = snapshot.primaryDomain.ifBlank { _runtimeState.value.savedTunnelDomain },
            fallbackDomains = HearthProtocol.mergeDomains(snapshot.primaryDomain, snapshot.fallbackDomains),
            lastMetadataSyncAt = snapshot.syncedAt
        )
    }

    suspend fun exportHaMetadataSnapshot(): AdminMetadataSnapshot = chatEngine.exportMetadataSnapshot()

    suspend fun getBufferedMessagesForMigration(): List<MessageDto> = chatEngine.exportAllMessagesForMigration()

    suspend fun clearTemporaryStandbyMessages(): Int = chatEngine.clearTemporaryFailoverMessages()

    fun recordFailbackMigratedCount(count: Int) {
        _runtimeState.value = _runtimeState.value.copy(lastFailbackMigratedCount = count)
    }

    suspend fun getAdminOverviewLocal(): AdminOverviewDto = chatEngine.getAdminOverviewLocal()

    suspend fun listMembersLocal(): List<MemberDto> = chatEngine.listMembersLocal()

    suspend fun listRoomsLocal(): List<RoomDto> = chatEngine.listRoomsLocal()

    suspend fun getRoomAutoCleanMapLocal(): Map<String, Int> =
        db.roomDao().getAll().associate { it.id to it.autoCleanDays }

    suspend fun setRegistrationLockLocal(locked: Boolean): AdminOverviewDto {
        val overview = chatEngine.setRegistrationLockLocal(locked)
        _runtimeState.value = _runtimeState.value.copy(registrationLocked = locked)
        return overview
    }

    suspend fun authorizeMemberPhoneLocal(phone: String, note: String): Result<AdminAuthorizePhoneResponse> =
        chatEngine.authorizeMemberPhoneLocal(phone, note)

    suspend fun revokeAuthorizedPhoneLocal(phone: String): Result<AdminOverviewDto> =
        chatEngine.revokeAuthorizedPhoneLocal(phone)

    suspend fun updateRoomConfigLocal(
        roomId: String,
        visibleToAll: Boolean,
        visibleMemberIds: List<String>,
        aiEnabled: Boolean
    ): Result<RoomDto> = chatEngine.updateRoomConfigLocal(roomId, visibleToAll, visibleMemberIds, aiEnabled)

    suspend fun createPrivateRoomLocal(
        name: String,
        description: String,
        visibleMemberIds: List<String>,
        aiEnabled: Boolean,
        creatorId: String? = null
    ): Result<RoomDto> = chatEngine.createPrivateRoomLocal(name, description, visibleMemberIds, aiEnabled, creatorId)

    suspend fun deletePrivateRoomLocal(roomId: String): Result<Unit> =
        chatEngine.deletePrivateRoomLocal(roomId)

    suspend fun setRoomAutoCleanDaysLocal(roomId: String, days: Int): Result<Unit> =
        chatEngine.setRoomAutoCleanDaysLocal(roomId, days)

    suspend fun resetMemberPinLocal(memberId: String, newPin: String): Result<Unit> =
        chatEngine.resetMemberPinLocal(memberId, newPin)

    suspend fun removeMemberLocal(memberId: String): Result<Unit> =
        chatEngine.removeMemberLocal(memberId)

    suspend fun clearRoomMessagesLocal(roomId: String): Int =
        chatEngine.clearRoomMessages(roomId)

    suspend fun clearAllMessagesLocal(): Int =
        chatEngine.clearAllRoomMessages()

    suspend fun broadcastP2pPacketToPeers(packet: P2pRelayPacket, excludeIp: String = ""): Int {
        val ts = tsnetManager.state.value
        if (!ts.connected) return 0
        val selfIp = ts.tailscaleIp
        var reached = 0
        ts.peers.forEach { peer ->
            if (!peer.online || peer.ip.isBlank()) return@forEach
            if (peer.ip == selfIp || (excludeIp.isNotBlank() && peer.ip == excludeIp)) return@forEach
            val bridge = tsnetManager.openPeerBridge("${peer.ip}:${HearthProtocol.DEFAULT_PORT}") ?: return@forEach
            if (p2pApiClient.relayP2pMessage(bridge, packet).isSuccess) {
                reached++
            }
        }
        return reached
    }

    suspend fun switchTsnetProfile(
        profileId: String,
        hostname: String = "",
        controlUrl: String = ""
    ): Boolean {
        val cleanProfile = tsnetManager.sanitizeProfileId(profileId)
        if (!tsnetManager.hasPersistedProfile(cleanProfile)) return false
        val currentState = tsnetManager.state.value
        if (currentState.profileId == cleanProfile && (currentState.connected || currentState.starting)) {
            return true
        }
        if (!_runtimeState.value.running) {
            startNodeSuspend(_runtimeState.value.port, _runtimeState.value.familyName)
        }
        val configDao = db.configDao()
        val resolvedHost = hostname.trim().ifBlank {
            configDao.getValue("${KEY_TSNET_PROFILE_HOST_PREFIX}$cleanProfile").orEmpty()
        }.ifBlank {
            configDao.getValue(KtorChatEngine.KEY_TSNET_HOSTNAME).orEmpty()
        }
        val resolvedCtrl = controlUrl.trim().ifBlank {
            configDao.getValue("${KEY_TSNET_PROFILE_CTRL_PREFIX}$cleanProfile").orEmpty()
        }
        configDao.setValue(ServerConfigEntity(KEY_ACTIVE_TSNET_PROFILE, cleanProfile))
        if (resolvedHost.isNotBlank()) {
            configDao.setValue(ServerConfigEntity("${KEY_TSNET_PROFILE_HOST_PREFIX}$cleanProfile", resolvedHost))
        }
        val dnsAddr = tunnelManager.ensureSharedDnsProxyAddress()
        tsnetManager.start(
            hostname = resolvedHost,
            authKey = "",
            controlUrl = resolvedCtrl,
            localBackendPort = _runtimeState.value.port,
            listenPort = _runtimeState.value.port,
            localDnsProxyAddr = dnsAddr,
            profileId = cleanProfile
        )
        return true
    }

    fun accessVideoRoomManager(): VideoRoomManager = videoRoomManager
    fun accessTsnetManager(): TsnetMeshManager = tsnetManager
    fun accessAiEngine(): OfflineAiEngine = aiEngine
    fun accessModelDownloadManager(): ModelDownloadManager = modelDownloadManager
    fun accessCreativeEngine(): AiCreativeEngine = creativeEngine
    fun accessChatEngine(): KtorChatEngine = chatEngine

    companion object {
        private const val CHANNEL_ID = "hearth_member_channel"
        private const val NOTIFICATION_ID = 2001
        private const val WAKE_LOCK_TIMEOUT_MS = 6L * 60L * 60L * 1000L
        private const val KEY_SAVED_PORT = "saved_port"
        private const val KEY_ACTIVE_TSNET_PROFILE = "tsnet_active_profile"
        private const val KEY_TSNET_PROFILE_HOST_PREFIX = "tsnet_profile_host_"
        private const val KEY_TSNET_PROFILE_CTRL_PREFIX = "tsnet_profile_ctrl_"

        const val ACTION_START = "com.familychat.core.START"
        const val ACTION_STOP = "com.familychat.core.STOP"
        const val ACTION_JOIN_TSNET = "com.familychat.core.JOIN_TSNET"
        const val ACTION_SWITCH_TSNET_PROFILE = "com.familychat.core.SWITCH_TSNET_PROFILE"
        const val ACTION_STOP_TSNET = "com.familychat.core.STOP_TSNET"
        const val ACTION_RESET_TSNET = "com.familychat.core.RESET_TSNET"
        const val ACTION_SAVE_LOCAL_ADMIN = "com.familychat.core.SAVE_LOCAL_ADMIN"
        const val ACTION_SAVE_TUNNEL_CONFIG = "com.familychat.core.SAVE_TUNNEL_CONFIG"
        const val ACTION_SET_ADMIN_ROLE = "com.familychat.core.SET_ADMIN_ROLE"
        const val ACTION_SAVE_FALLBACK_DOMAINS = "com.familychat.core.SAVE_FALLBACK_DOMAINS"
        const val ACTION_START_TUNNEL = "com.familychat.core.START_TUNNEL"
        const val ACTION_STOP_TUNNEL = "com.familychat.core.STOP_TUNNEL"
        const val ACTION_REMOVE_MEMBER = "com.familychat.core.REMOVE_MEMBER"
        const val ACTION_CLEAR_ROOM_MESSAGES = "com.familychat.core.CLEAR_ROOM_MESSAGES"
        const val ACTION_CLEAR_ALL_MESSAGES = "com.familychat.core.CLEAR_ALL_MESSAGES"

        const val EXTRA_PORT = "extra_port"
        const val EXTRA_FAMILY_NAME = "extra_family_name"
        const val EXTRA_MEMBER_ID = "extra_member_id"
        const val EXTRA_PHONE = "extra_phone"
        const val EXTRA_DISPLAY_NAME = "extra_display_name"
        const val EXTRA_PASSWORD = "extra_password"
        const val EXTRA_TUNNEL_TOKEN = "extra_tunnel_token"
        const val EXTRA_TUNNEL_DOMAIN = "extra_tunnel_domain"
        const val EXTRA_FALLBACK_DOMAINS = "extra_fallback_domains"
        const val EXTRA_STANDBY_SAVE_ONLY = "extra_standby_save_only"
        const val EXTRA_ADMIN_ROLE = "extra_admin_role"
        const val EXTRA_TSNET_AUTH_KEY = "extra_tsnet_auth_key"
        const val EXTRA_TSNET_HOSTNAME = "extra_tsnet_hostname"
        const val EXTRA_TSNET_CONTROL_URL = "extra_tsnet_control_url"
        const val EXTRA_TSNET_PROFILE_ID = "extra_tsnet_profile_id"
        const val EXTRA_ROOM_ID = "extra_room_id"

        @Volatile
        var serviceInstance: HearthMemberService? = null
            private set

        private val _runtimeState = MutableStateFlow(MemberRuntimeState())
        val runtimeState: StateFlow<MemberRuntimeState> = _runtimeState.asStateFlow()

        fun dispatchAction(context: Context, intent: Intent) {
            if (intent.action == ACTION_STOP && serviceInstance == null) {
                return
            }
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            }
        }
    }
}
