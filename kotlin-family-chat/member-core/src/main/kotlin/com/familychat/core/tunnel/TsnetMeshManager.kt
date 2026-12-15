package com.familychat.core.tunnel

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.net.HttpURLConnection
import java.net.Inet6Address
import java.net.NetworkInterface
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

@Serializable
data class TsnetPeerInfo(
    val id: String = "",
    val hostName: String = "",
    val dnsName: String = "",
    val ip: String = "",
    val online: Boolean = false,
    val tags: List<String> = emptyList()
)

@Serializable
data class TsnetBridgeResponse(
    val listenAddr: String = "",
    val target: String = "",
    val error: String = ""
)

@Serializable
private data class TsnetSidecarStatusDto(
    val online: Boolean = false,
    val backendState: String = "",
    val hostname: String = "",
    val ip: String = "",
    val dnsName: String = "",
    val error: String = "",
    val peers: List<TsnetPeerInfo> = emptyList()
)

data class TsnetState(
    val starting: Boolean = false,
    val connected: Boolean = false,
    val binaryMissing: Boolean = false,
    val profileId: String = "default",
    val backendState: String = "未启动",
    val hostname: String = "",
    val tailscaleIp: String = "",
    val dnsName: String = "",
    val controlUrl: String = "",
    val peers: List<TsnetPeerInfo> = emptyList(),
    val error: String? = null,
    val lastLogLine: String = ""
)

/**
 * Manages the embedded Tailscale tsnet Go sidecar (`libhearthtsnet.so`) without Android VpnService.
 * Isolates per-network state under `tsnet_profiles/<profileId>` so a device can seamlessly switch
 * between joined external networks and its own self-hosted network without overwriting Tailnet keys.
 */
class TsnetMeshManager(private val context: Context) {
    private val exceptionHandler = CoroutineExceptionHandler { _, err ->
        _state.update { cur ->
            cur.copy(
                starting = false,
                error = cur.error ?: (err.message ?: "tsnet 后台协程异常")
            )
        }
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + exceptionHandler)
    private val json = Json { ignoreUnknownKeys = true }

    private val _state = MutableStateFlow(TsnetState())
    val state: StateFlow<TsnetState> = _state.asStateFlow()

    private val controlPort = 3491
    private val bridgeCache = ConcurrentHashMap<String, String>()
    private val startStopMutex = Mutex()

    @Volatile
    private var process: Process? = null
    private var logJob: Job? = null
    private var pollJob: Job? = null

    fun sanitizeProfileId(raw: String): String {
        val cleaned = raw.trim().lowercase()
            .replace(Regex("[^a-z0-9_-]"), "_")
            .trim('_')
            .take(48)
        return cleaned.ifBlank { "default" }
    }

    private fun resolveProfileStateDir(profileId: String, allowLegacyMigrate: Boolean = true): File {
        val cleanProfile = sanitizeProfileId(profileId)
        val profilesRoot = File(context.filesDir, "tsnet_profiles").apply { mkdirs() }
        val profileDir = File(profilesRoot, cleanProfile)
        if (allowLegacyMigrate) {
            val legacyDir = File(context.filesDir, "tsnet_state")
            val existingProfiles = profilesRoot.listFiles()?.filter { it.isDirectory && (it.listFiles()?.isNotEmpty() == true) }.orEmpty()
            val profileHasFiles = profileDir.exists() && (profileDir.listFiles()?.isNotEmpty() == true)
            if (!profileHasFiles && existingProfiles.isEmpty() && legacyDir.exists() && (legacyDir.listFiles()?.isNotEmpty() == true)) {
                runCatching {
                    profileDir.mkdirs()
                    legacyDir.copyRecursively(profileDir, overwrite = false)
                    legacyDir.deleteRecursively()
                }
            }
        }
        return profileDir.apply { mkdirs() }
    }

    fun hasPersistedProfile(profileId: String): Boolean {
        if (profileId.isBlank()) return false
        val cleanProfile = sanitizeProfileId(profileId)
        val profileDir = File(File(context.filesDir, "tsnet_profiles"), cleanProfile)
        if (profileDir.exists() && (profileDir.listFiles()?.isNotEmpty() == true)) return true
        val legacyDir = File(context.filesDir, "tsnet_state")
        val profilesRoot = File(context.filesDir, "tsnet_profiles")
        val existingProfiles = profilesRoot.listFiles()?.filter { it.isDirectory && (it.listFiles()?.isNotEmpty() == true) }.orEmpty()
        return existingProfiles.isEmpty() && legacyDir.exists() && (legacyDir.listFiles()?.isNotEmpty() == true)
    }

    fun resolveBinary(): File? {
        val nativeDir = context.applicationInfo.nativeLibraryDir
        val so = File(nativeDir, "libhearthtsnet.so")
        if (so.exists() && so.canExecute()) return so
        val fallback = File(context.filesDir, "bin/hearthtsnet")
        if (fallback.exists() && fallback.canExecute()) return fallback
        return null
    }

    fun start(
        hostname: String,
        authKey: String = "",
        controlUrl: String = "",
        localBackendPort: Int = 3000,
        listenPort: Int = 3000,
        localDnsProxyAddr: String = "",
        profileId: String = "default"
    ) {
        val cleanProfile = sanitizeProfileId(profileId)
        val cleanHost = sanitizeHostname(hostname)
        val cleanKey = authKey.trim()
        val stateDir = resolveProfileStateDir(cleanProfile, allowLegacyMigrate = cleanKey.isBlank())
        val hasPersistedNodeState = stateDir.listFiles()?.isNotEmpty() == true

        if (cleanKey.isBlank() && !hasPersistedNodeState) {
            _state.value = TsnetState(
                profileId = cleanProfile,
                hostname = cleanHost,
                controlUrl = controlUrl.trim(),
                error = "请先输入管理端发放的一次性 Tailscale 授权码完成入网"
            )
            return
        }

        val bin = resolveBinary()
        if (bin == null) {
            _state.value = TsnetState(
                binaryMissing = true,
                profileId = cleanProfile,
                hostname = cleanHost,
                controlUrl = controlUrl.trim(),
                error = "未检测到内置 libhearthtsnet.so，请使用 GitHub Actions 打包构建完整版 APK"
            )
            return
        }

        _state.value = TsnetState(
            starting = true,
            profileId = cleanProfile,
            backendState = "正在握手 Tailscale tsnet...",
            hostname = cleanHost,
            controlUrl = controlUrl.trim()
        )

        scope.launch {
            startStopMutex.withLock {
                stopInternal()
                bridgeCache.clear()

                runCatching {
                    val resolvFile = File(context.filesDir, "tsnet-resolv.conf")
                    resolvFile.writeText(
                        "nameserver 223.5.5.5\nnameserver 119.29.29.29\nnameserver 1.1.1.1\noptions timeout:2 attempts:2\n"
                    )
                    val ifacesFile = writeAndroidInterfacesSnapshot()
                    val defaultIface = resolveActiveDefaultInterface()

                    val cmd = mutableListOf(
                        bin.absolutePath,
                        "-hostname", cleanHost,
                        "-statedir", stateDir.absolutePath,
                        "-local-backend", "127.0.0.1:$localBackendPort",
                        "-listen-port", listenPort.toString(),
                        "-control-addr", "127.0.0.1:$controlPort"
                    )
                    if (cleanKey.isNotBlank()) {
                        cmd += listOf("-authkey", cleanKey)
                    }
                    if (controlUrl.isNotBlank()) {
                        cmd += listOf("-controlurl", controlUrl.trim())
                    }

                    val pb = ProcessBuilder(cmd)
                    pb.redirectErrorStream(true)
                    val env = pb.environment()
                    env["HOME"] = context.filesDir.absolutePath
                    env["TMPDIR"] = context.cacheDir.absolutePath
                    env["SSL_CERT_DIR"] = "/apex/com.android.conscrypt/cacerts:/system/etc/security/cacerts"
                    env["HEARTH_RESOLV_CONF"] = resolvFile.absolutePath
                    env["HEARTH_FORCE_DNS"] = "1"
                    env["HEARTH_DNS_SERVERS"] = "223.5.5.5:53,119.29.29.29:53,1.1.1.1:53,8.8.8.8:53"
                    env["HEARTH_IFACES_FILE"] = ifacesFile.absolutePath
                    if (defaultIface.isNotBlank()) {
                        env["HEARTH_DEFAULT_IFACE"] = defaultIface
                    }
                    if (localDnsProxyAddr.isNotBlank()) {
                        env["HEARTH_LOCAL_DNS_ADDR"] = localDnsProxyAddr
                    }

                    val proc = pb.start()
                    process = proc

                    logJob = scope.launch {
                        runCatching {
                            proc.inputStream.bufferedReader().useLines { lines ->
                                lines.forEach { raw ->
                                    if (!isActive) return@forEach
                                    val line = raw.trim()
                                    if (line.isNotBlank()) {
                                        val clipped = line.take(180)
                                        _state.update { it.copy(lastLogLine = clipped) }
                                    }
                                }
                            }
                        }
                    }

                    pollJob = scope.launch {
                        var tick = 0
                        runCatching {
                            while (isActive && process === proc && proc.isAlive) {
                                if (tick % 3 == 0) {
                                    runCatching { writeAndroidInterfacesSnapshot() }
                                }
                                tick++
                                refreshStatusOnce()
                                delay(2000L)
                            }
                        }
                        if (isActive && process === proc && !proc.isAlive) {
                            withTimeoutOrNull(800L) { logJob?.join() }
                            val exitCode = runCatching { proc.exitValue() }.getOrDefault(-1)
                            _state.update { cur ->
                                val detail = cur.lastLogLine.takeIf { it.isNotBlank() }
                                cur.copy(
                                    starting = false,
                                    connected = false,
                                    backendState = "已退出 ($exitCode)",
                                    error = cur.error ?: (detail ?: "tsnet 组网进程已停止（请检查网络或授权码有效性）")
                                )
                            }
                        }
                    }
                }.onFailure { err ->
                    _state.value = TsnetState(
                        starting = false,
                        connected = false,
                        profileId = cleanProfile,
                        hostname = cleanHost,
                        error = err.message ?: "tsnet 启动失败"
                    )
                }
            }
        }
    }

    private fun resolveActiveDefaultInterface(): String {
        return runCatching {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return@runCatching ""
            val active = cm.activeNetwork ?: return@runCatching ""
            cm.getLinkProperties(active)?.interfaceName.orEmpty().trim()
        }.getOrDefault("")
    }

    private fun writeAndroidInterfacesSnapshot(): File {
        val target = File(context.filesDir, "tsnet-ifaces.txt")
        val tmp = File(context.filesDir, "tsnet-ifaces.txt.tmp")
        data class IfaceEntry(
            val index: Int,
            val name: String,
            val mtu: Int,
            val flags: String,
            val cidrs: LinkedHashSet<String>
        )
        val byName = LinkedHashMap<String, IfaceEntry>()
        var nextSyntheticIndex = 2

        runCatching {
            val enumIfaces = NetworkInterface.getNetworkInterfaces()
            while (enumIfaces != null && enumIfaces.hasMoreElements()) {
                val ni = enumIfaces.nextElement()
                val idx = runCatching { ni.index }.getOrDefault(0)
                if (idx <= 0) continue
                if (idx >= nextSyntheticIndex) nextSyntheticIndex = idx + 1
                val name = ni.name.orEmpty().replace("|", "_").replace(",", "_").trim()
                    .ifBlank { "eth$idx" }
                val mtu = runCatching { ni.mtu }.getOrDefault(1500).takeIf { it > 0 } ?: 1500
                val isUp = runCatching { ni.isUp }.getOrDefault(true)
                val isLoop = runCatching { ni.isLoopback }.getOrDefault(name == "lo")
                val isP2p = runCatching { ni.isPointToPoint }.getOrDefault(false)
                val isMcast = runCatching { ni.supportsMulticast() }.getOrDefault(!isLoop)

                val flags = buildString {
                    if (isUp) append('U')
                    if (!isLoop && !isP2p) append('B')
                    if (isLoop) append('L')
                    if (isP2p) append('P')
                    if (isMcast) append('M')
                    if (isUp) append('R')
                }
                val cidrs = LinkedHashSet<String>()
                runCatching {
                    ni.interfaceAddresses.orEmpty().forEach { ia ->
                        val addr = ia.address ?: return@forEach
                        val host = addr.hostAddress?.substringBefore('%')?.trim().orEmpty()
                        if (host.isBlank()) return@forEach
                        val maxPrefix = if (addr is Inet6Address) 128 else 32
                        val prefix = ia.networkPrefixLength.toInt().coerceIn(0, maxPrefix)
                        cidrs.add("$host/$prefix")
                    }
                }
                byName[name] = IfaceEntry(idx, name, mtu, flags, cidrs)
            }
        }

        // Supplement with ConnectivityManager LinkProperties in case SELinux blocks NetworkInterface.getNetworkInterfaces()
        runCatching {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            if (cm != null) {
                @Suppress("DEPRECATION")
                for (network in cm.allNetworks) {
                    val lp = cm.getLinkProperties(network) ?: continue
                    val ifName = lp.interfaceName?.replace("|", "_")?.replace(",", "_")?.trim().orEmpty()
                    if (ifName.isBlank()) continue
                    val caps = cm.getNetworkCapabilities(network)
                    val isVpn = caps?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
                    val entry = byName.getOrPut(ifName) {
                        val idx = nextSyntheticIndex++
                        val mtuVal = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                            lp.mtu.takeIf { it > 0 } ?: 1500
                        } else {
                            1500
                        }
                        val flags = if (isVpn) "UPMR" else "UBMR"
                        IfaceEntry(idx, ifName, mtuVal, flags, LinkedHashSet())
                    }
                    lp.linkAddresses.forEach { la ->
                        val host = la.address?.hostAddress?.substringBefore('%')?.trim().orEmpty()
                        if (host.isBlank()) return@forEach
                        val maxPrefix = if (la.address is Inet6Address) 128 else 32
                        val prefix = la.prefixLength.coerceIn(0, maxPrefix)
                        entry.cidrs.add("$host/$prefix")
                    }
                }
            }
        }

        if (!byName.containsKey("lo")) {
            byName["lo"] = IfaceEntry(1, "lo", 65536, "ULR", linkedSetOf("127.0.0.1/8"))
        } else {
            val lo = byName["lo"]!!
            if (lo.cidrs.isEmpty()) lo.cidrs.add("127.0.0.1/8")
        }

        val lines = byName.values.sortedBy { it.index }.map { e ->
            "${e.index}|${e.name}|${e.mtu}|${e.flags}|${e.cidrs.joinToString(",")}"
        }
        tmp.writeText(lines.joinToString("\n") + "\n")
        if (!tmp.renameTo(target)) {
            target.writeText(tmp.readText())
            runCatching { tmp.delete() }
        }
        return target
    }

    private suspend fun refreshStatusOnce() = withContext(Dispatchers.IO) {
        runCatching {
            val conn = (URL("http://127.0.0.1:$controlPort/status").openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 1200
                readTimeout = 1500
            }
            try {
                if (conn.responseCode == 200) {
                    val body = conn.inputStream.bufferedReader().use { it.readText() }
                    val dto = json.decodeFromString<TsnetSidecarStatusDto>(body)
                    _state.update { cur ->
                        cur.copy(
                            starting = !dto.online && dto.error.isBlank(),
                            connected = dto.online,
                            backendState = dto.backendState.ifBlank { if (dto.online) "Running" else "Connecting" },
                            hostname = dto.hostname.ifBlank { cur.hostname },
                            tailscaleIp = dto.ip,
                            dnsName = dto.dnsName,
                            peers = dto.peers,
                            error = dto.error.takeIf { it.isNotBlank() }
                        )
                    }
                }
            } finally {
                conn.disconnect()
            }
        }
    }

    /**
     * Opens (or reuses) a zero-auth loopback TCP bridge (`127.0.0.1:<ephemeralPort>`)
     * that dials [peerTarget] (e.g. `100.64.0.2:3000` or `home-node.tailnet.ts.net:3000`)
     * directly through the embedded tsnet WireGuard netstack.
     */
    suspend fun openPeerBridge(peerTarget: String): String? = withContext(Dispatchers.IO) {
        val cleanTarget = peerTarget.trim()
            .removePrefix("http://")
            .removePrefix("https://")
            .substringBefore("/")
        if (cleanTarget.isBlank()) return@withContext null
        val targetWithPort = if (cleanTarget.contains(":")) cleanTarget else "$cleanTarget:3000"

        bridgeCache[targetWithPort]?.let { cached ->
            return@withContext "http://$cached"
        }
        val current = _state.value
        if (!current.connected) return@withContext null

        runCatching {
            val encoded = java.net.URLEncoder.encode(targetWithPort, "UTF-8")
            val conn = (URL("http://127.0.0.1:$controlPort/bridge?target=$encoded").openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 2000
                readTimeout = 3000
            }
            try {
                if (conn.responseCode !in 200..299) return@runCatching null
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                val parsed = json.decodeFromString<TsnetBridgeResponse>(body)
                if (parsed.listenAddr.isBlank()) return@runCatching null
                bridgeCache[targetWithPort] = parsed.listenAddr
                "http://${parsed.listenAddr}"
            } finally {
                conn.disconnect()
            }
        }.getOrNull()
    }

    fun hasSystemVpnActive(): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
    }

    fun resetIdentityAndStop(profileId: String = "") {
        val targetProfile = sanitizeProfileId(profileId.ifBlank { _state.value.profileId })
        val shouldStopActive = _state.value.profileId.equals(targetProfile, ignoreCase = true)
        if (shouldStopActive) {
            scope.launch {
                startStopMutex.withLock {
                    stopInternal()
                    bridgeCache.clear()
                    runCatching {
                        File(File(context.filesDir, "tsnet_profiles"), targetProfile).deleteRecursively()
                    }
                    _state.value = TsnetState(profileId = targetProfile, hostname = _state.value.hostname)
                }
            }
        } else {
            runCatching {
                File(File(context.filesDir, "tsnet_profiles"), targetProfile).deleteRecursively()
            }
        }
    }

    fun stop() {
        scope.launch {
            startStopMutex.withLock {
                stopInternal()
                bridgeCache.clear()
                _state.value = TsnetState(
                    profileId = _state.value.profileId,
                    hostname = _state.value.hostname
                )
            }
        }
    }

    private fun stopInternal() {
        pollJob?.cancel()
        pollJob = null
        logJob?.cancel()
        logJob = null
        val p = process
        process = null
        if (p != null) {
            runCatching {
                p.destroy()
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !p.waitFor(800, TimeUnit.MILLISECONDS)) {
                    p.destroyForcibly()
                }
            }
        }
    }

    private fun sanitizeHostname(raw: String): String {
        val cleaned = raw.trim().lowercase()
            .replace(Regex("[^a-z0-9-]"), "-")
            .trim('-')
            .take(32)
        return cleaned.ifBlank {
            val model = (Build.MODEL ?: "android").lowercase().replace(Regex("[^a-z0-9-]"), "-").trim('-')
            "hearth-${model.take(18).ifBlank { "node" }}"
        }
    }
}
