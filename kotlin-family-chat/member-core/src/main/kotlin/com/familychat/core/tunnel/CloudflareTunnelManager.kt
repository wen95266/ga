package com.familychat.core.tunnel

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.InputStreamReader
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.net.ssl.HttpsURLConnection

enum class TunnelKind(val label: String) {
    NONE("未开启"),
    DEDICATED("专属隧道 (HTTP/2)")
}

data class TunnelRuntimeState(
    val binaryAvailable: Boolean = false,
    val running: Boolean = false,
    val connected: Boolean = false,
    val reconnecting: Boolean = false,
    val reconnectAttempt: Int = 0,
    val kind: TunnelKind = TunnelKind.NONE,
    val publicUrl: String? = null,
    val boundDomain: String = "",
    val protocol: String = "http2",
    val vpnWarning: String? = null,
    val recentLogs: List<String> = emptyList(),
    val error: String? = null
)

/**
 * Embedded Cloudflare Tunnel (cloudflared) supervisor with an in-process localhost
 * DNS proxy (UDP + TCP on 127.0.0.1:<ephemeralPort>) that routes DNS lookups over
 * RFC 8484 DNS-over-HTTPS (DoH), filtered public UDP/TCP:53 resolvers, and
 * Cloudflare Anycast edge discovery fallback—preventing Android VPN Fake-IP DNS and
 * missing /etc/resolv.conf SRV failures.
 */
class CloudflareTunnelManager(
    private val context: Context,
    private val scope: CoroutineScope
) {
    private val _state = MutableStateFlow(
        TunnelRuntimeState(
            binaryAvailable = resolveBinary().let { it.exists() && it.canExecute() },
            vpnWarning = detectActiveVpnWarning()
        )
    )
    val state: StateFlow<TunnelRuntimeState> = _state.asStateFlow()

    private var process: Process? = null
    private var logJob: Job? = null
    private var reconnectJob: Job? = null
    private var localDnsProxy: LocalDnsProxy? = null

    @Volatile
    private var shouldStayRunning: Boolean = false
    private var activeToken: String = ""
    private var activeDomain: String = ""
    private var activeKind: TunnelKind = TunnelKind.NONE

    fun resolveBinary(): File {
        return File(context.applicationInfo.nativeLibraryDir, "libcloudflared.so")
    }

    fun refreshVpnStatus() {
        _state.update { it.copy(vpnWarning = detectActiveVpnWarning()) }
    }

    private fun isVpnActive(): Boolean {
        return runCatching {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return false
            val active = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(active) ?: return false
            caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
        }.getOrDefault(false)
    }

    private fun detectActiveVpnWarning(): String? {
        return if (isVpnActive()) {
            "检测到当前手机开启了系统 VPN/代理；若隧道反复重连失败，可尝试切换节点或暂时关闭 VPN"
        } else {
            null
        }
    }

    private fun collectPublicAndPhysicalDnsServers(vpnActive: Boolean): List<String> {
        val collected = LinkedHashSet<String>()
        val publicPreferred = if (vpnActive) {
            listOf("1.1.1.1", "8.8.8.8", "1.0.0.1", "223.5.5.5", "119.29.29.29")
        } else {
            listOf("223.5.5.5", "119.29.29.29", "1.1.1.1", "8.8.8.8", "1.0.0.1")
        }
        publicPreferred.forEach { collected.add(it) }

        // Only append non-VPN physical network public DNS servers (never VPN Fake-IP / private DNS)
        runCatching {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            if (cm != null) {
                @Suppress("DEPRECATION")
                for (network in cm.allNetworks) {
                    val caps = cm.getNetworkCapabilities(network) ?: continue
                    if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) continue
                    val linkProps = cm.getLinkProperties(network) ?: continue
                    for (addr in linkProps.dnsServers) {
                        addSanitizedPublicDns(addr, collected)
                    }
                }
            }
        }
        return collected.toList()
    }

    private fun addSanitizedPublicDns(addr: InetAddress, target: MutableSet<String>) {
        if (addr.isLoopbackAddress || addr.isAnyLocalAddress || addr.isMulticastAddress ||
            addr.isLinkLocalAddress || addr.isSiteLocalAddress
        ) {
            return
        }
        if (isFakeOrSpecialIp(addr)) return
        val raw = addr.hostAddress?.substringBefore('%')?.trim().orEmpty()
        if (raw.isBlank() || raw == "127.0.0.1" || raw == "::1" || raw == "0.0.0.0") {
            return
        }
        if (addr is Inet4Address) {
            target.add(raw)
        }
    }

    private fun prepareResolvConf(dnsIps: List<String>): File {
        val resolvFile = File(context.filesDir, "resolv.conf")
        val content = buildString {
            appendLine("# Generated by HearthServerService for non-root Android DNS")
            dnsIps.forEach { ip ->
                append("nameserver ").appendLine(ip)
            }
            appendLine("options timeout:3 attempts:2")
        }
        resolvFile.writeText(content)
        return resolvFile
    }

    private fun formatDnsHostPorts(dnsIps: List<String>): String {
        return dnsIps.joinToString(",") { ip ->
            when {
                ip.contains(':') && !ip.startsWith("[") && ip.count { it == ':' } == 1 -> ip
                ip.contains(':') -> "[$ip]:53"
                else -> "$ip:53"
            }
        }
    }

    fun start(
        tunnelToken: String,
        customDomain: String = "",
        kind: TunnelKind = TunnelKind.DEDICATED
    ) {
        stopInternal(keepReconnect = false)
        activeToken = tunnelToken.trim()
        activeDomain = customDomain.trim()
        activeKind = kind
        shouldStayRunning = activeToken.isNotBlank() && activeKind != TunnelKind.NONE
        launchProcess(attempt = 0)
    }

    private fun launchProcess(attempt: Int) {
        val vpnActive = isVpnActive()
        val vpnHint = if (vpnActive) {
            "检测到当前手机开启了系统 VPN/代理；若隧道反复重连失败，可尝试切换节点或暂时关闭 VPN"
        } else {
            null
        }
        val binary = resolveBinary()
        if (!binary.exists() || !binary.canExecute()) {
            shouldStayRunning = false
            _state.update { cur ->
                cur.copy(
                    binaryAvailable = false,
                    running = false,
                    connected = false,
                    reconnecting = false,
                    reconnectAttempt = 0,
                    kind = TunnelKind.NONE,
                    vpnWarning = vpnHint,
                    error = if (!binary.exists()) {
                        "未找到内置隧道组件 libcloudflared.so（仅 arm64-v8a 构建版本包含）"
                    } else {
                        "内置隧道组件 libcloudflared.so 缺少可执行权限"
                    }
                )
            }
            return
        }

        val cleanToken = activeToken
        if (cleanToken.isBlank()) {
            shouldStayRunning = false
            _state.update { cur ->
                cur.copy(
                    running = false,
                    connected = false,
                    reconnecting = false,
                    reconnectAttempt = 0,
                    kind = TunnelKind.NONE,
                    vpnWarning = vpnHint,
                    error = "隧道 Token 为空，请先在控制台填写并保存 Cloudflare 隧道 Token 与域名"
                )
            }
            return
        }

        runCatching {
            val dnsIps = collectPublicAndPhysicalDnsServers(vpnActive)
            val proxy = ensureLocalDnsProxy(dnsIps)
            val localProxyAddr = proxy?.localAddressString
            val dnsServerEntries = buildList {
                if (!localProxyAddr.isNullOrBlank()) add(localProxyAddr)
                dnsIps.forEach { add(it) }
            }
            val resolvFile = runCatching { prepareResolvConf(dnsIps) }.getOrNull()
            val dnsHostPorts = formatDnsHostPorts(dnsServerEntries)

            // Alternate IPv4-only vs auto on retries when not on VPN; prefer IPv4 when VPN is active
            val edgeIpVersion = if (vpnActive || attempt % 2 == 1) "4" else "auto"

            val command = listOf(
                binary.absolutePath,
                "tunnel",
                "--no-autoupdate",
                "--protocol",
                "http2",
                "--edge-ip-version",
                edgeIpVersion,
                "run",
                "--token",
                cleanToken
            )

            val pb = ProcessBuilder(command).redirectErrorStream(true)
            pb.environment()["HOME"] = context.filesDir.absolutePath
            pb.environment()["TMPDIR"] = context.cacheDir.absolutePath
            pb.environment()["SSL_CERT_DIR"] = "/apex/com.android.conscrypt/cacerts:/system/etc/security/cacerts"
            pb.environment()["HEARTH_FORCE_DNS"] = "1"
            if (!localProxyAddr.isNullOrBlank()) {
                pb.environment()["HEARTH_LOCAL_DNS_ADDR"] = localProxyAddr
            }
            if (resolvFile != null) {
                pb.environment()["HEARTH_RESOLV_CONF"] = resolvFile.absolutePath
            }
            pb.environment()["HEARTH_DNS_SERVERS"] = dnsHostPorts

            val started = pb.start()
            process = started

            val resolvedUrl = activeDomain.takeIf { it.isNotBlank() }?.let {
                normalizeHttpsDomain(it)
            }

            val dnsSummary = if (!localProxyAddr.isNullOrBlank()) {
                "DoH本地代理 $localProxyAddr"
            } else {
                dnsIps.take(3).joinToString(", ")
            }
            val startLog = if (attempt == 0) {
                "正在以 HTTP/2 (IP:$edgeIpVersion) 启动 Cloudflare Tunnel ($dnsSummary)..."
            } else {
                "正在进行第 $attempt 次重连 (HTTP/2 · IP:$edgeIpVersion · $dnsSummary)..."
            }
            val priorLogs = if (attempt == 0) emptyList() else _state.value.recentLogs

            _state.value = TunnelRuntimeState(
                binaryAvailable = true,
                running = true,
                connected = false,
                reconnecting = false,
                reconnectAttempt = attempt,
                kind = activeKind,
                publicUrl = resolvedUrl,
                boundDomain = activeDomain,
                protocol = "http2",
                vpnWarning = vpnHint,
                recentLogs = (priorLogs + startLog).takeLast(30),
                error = null
            )

            logJob = scope.launch(Dispatchers.IO) {
                var persistentError: String? = null
                var lastRawErrLine: String? = null
                runCatching {
                    BufferedReader(InputStreamReader(started.inputStream)).use { reader ->
                        while (isActive) {
                            val line = reader.readLine() ?: break
                            val isRegistered = line.contains("Registered tunnel connection", ignoreCase = true)
                            val isUnregistered = line.contains("Unregistered tunnel connection", ignoreCase = true)

                            if (isRegistered) {
                                persistentError = null
                                lastRawErrLine = null
                            } else {
                                classifyTunnelLogError(line)?.let { persistentError = it }
                                if (line.contains(" ERR ", ignoreCase = false) ||
                                    line.contains("failed", ignoreCase = true) ||
                                    line.contains("x509:", ignoreCase = true)
                                ) {
                                    lastRawErrLine = line.take(180)
                                }
                            }

                            _state.update { current ->
                                val updatedLogs = (current.recentLogs + line).takeLast(30)
                                current.copy(
                                    connected = when {
                                        isRegistered -> true
                                        isUnregistered -> false
                                        else -> current.connected
                                    },
                                    recentLogs = updatedLogs,
                                    error = if (isRegistered) null else (persistentError ?: current.error)
                                )
                            }
                        }
                    }
                }
                val exitCode = runCatching { started.waitFor() }.getOrDefault(-1)
                val resolvedErr = persistentError ?: lastRawErrLine
                if (shouldStayRunning && isActive) {
                    val nextAttempt = attempt + 1
                    val backoffMs = (3_000L * (1L shl (nextAttempt - 1).coerceAtMost(4))).coerceAtMost(30_000L)
                    _state.update { cur ->
                        cur.copy(
                            running = false,
                            connected = false,
                            reconnecting = true,
                            reconnectAttempt = nextAttempt,
                            kind = TunnelKind.NONE,
                            recentLogs = (cur.recentLogs + "隧道进程退出 (code=$exitCode)，${backoffMs / 1000}s 后自动重连...").takeLast(30),
                            error = resolvedErr ?: "隧道连接断开 (code=$exitCode)，正在第 $nextAttempt 次重连..."
                        )
                    }
                    reconnectJob?.cancel()
                    reconnectJob = scope.launch(Dispatchers.IO) {
                        delay(backoffMs)
                        if (shouldStayRunning && isActive) {
                            launchProcess(nextAttempt)
                        }
                    }
                } else {
                    _state.update { cur ->
                        if (!cur.running) cur else cur.copy(
                            running = false,
                            connected = false,
                            reconnecting = false,
                            kind = TunnelKind.NONE,
                            error = resolvedErr ?: "隧道进程已退出 (code=$exitCode)"
                        )
                    }
                }
            }
        }.onFailure { err ->
            if (shouldStayRunning) {
                val nextAttempt = attempt + 1
                val backoffMs = (3_000L * (1L shl (nextAttempt - 1).coerceAtMost(4))).coerceAtMost(30_000L)
                _state.update { cur ->
                    cur.copy(
                        running = false,
                        connected = false,
                        reconnecting = true,
                        reconnectAttempt = nextAttempt,
                        kind = TunnelKind.NONE,
                        vpnWarning = vpnHint,
                        error = "${err.message ?: "启动失败"}，${backoffMs / 1000}s 后重试"
                    )
                }
                reconnectJob?.cancel()
                reconnectJob = scope.launch(Dispatchers.IO) {
                    delay(backoffMs)
                    if (shouldStayRunning && isActive) {
                        launchProcess(nextAttempt)
                    }
                }
            } else {
                _state.update { cur ->
                    cur.copy(
                        running = false,
                        connected = false,
                        reconnecting = false,
                        kind = TunnelKind.NONE,
                        vpnWarning = vpnHint,
                        error = err.message ?: "启动 Cloudflare Tunnel 失败"
                    )
                }
            }
        }
    }

    fun ensureSharedDnsProxyAddress(): String {
        val vpnActive = isVpnActive()
        val dnsIps = collectPublicAndPhysicalDnsServers(vpnActive)
        return ensureLocalDnsProxy(dnsIps)?.localAddressString.orEmpty()
    }

    @Synchronized
    private fun ensureLocalDnsProxy(fallbackDnsIps: List<String>): LocalDnsProxy? {
        val current = localDnsProxy
        if (current != null && current.isAlive()) {
            current.updateConfig(isVpnActive(), fallbackDnsIps)
            return current
        }
        current?.close()
        return runCatching {
            LocalDnsProxy(
                scope = scope,
                vpnChecker = ::isVpnActive,
                fallbackDnsIps = fallbackDnsIps,
                onWarningLog = ::appendWarningLog
            ).also {
                it.start()
                localDnsProxy = it
            }
        }.getOrNull()
    }

    private fun appendWarningLog(message: String) {
        Log.w("CloudflareTunnel", message)
        _state.update { cur ->
            if (cur.recentLogs.lastOrNull() == message) cur
            else cur.copy(recentLogs = (cur.recentLogs + message).takeLast(30))
        }
    }

    private fun classifyTunnelLogError(line: String): String? {
        return when {
            line.contains("resolv.conf") || line.contains("[::1]:53") || line.contains("127.0.0.1:53") ->
                "内置隧道仍尝试访问本地 /etc/resolv.conf ([::1]:53)。请安装最新 CI 构建的带 Android DNS 补丁版本。"
            line.contains("edge discovery", ignoreCase = true) && line.contains("DNS", ignoreCase = true) ->
                "Cloudflare 边缘节点 DNS 解析受阻，正在通过备用 DoH/公共节点自动重试..."
            line.contains(":7844", ignoreCase = true) &&
                (line.contains("timeout", ignoreCase = true) ||
                    line.contains("connection refused", ignoreCase = true) ||
                    line.contains("dial", ignoreCase = true)) ->
                "无法连接 Cloudflare 边缘端口 7844 (TCP/HTTP2)，当前网络或代理可能拦截了出站 7844 端口。"
            line.contains("Unauthorized", ignoreCase = true) ||
                line.contains("Provided Tunnel token is not valid", ignoreCase = true) ||
                line.contains("failed to parse tunnel token", ignoreCase = true) ->
                "隧道 Token 无效或已被吊销，请核对您的 Cloudflare Tunnel Token 后重新保存。"
            else -> null
        }
    }

    fun stop() {
        stopInternal(keepReconnect = false)
    }

    @Synchronized
    fun shutdownSharedDnsProxy() {
        runCatching { localDnsProxy?.close() }
        localDnsProxy = null
    }

    private fun stopInternal(keepReconnect: Boolean) {
        if (!keepReconnect) {
            shouldStayRunning = false
            reconnectJob?.cancel()
            reconnectJob = null
        }
        logJob?.cancel()
        logJob = null
        process?.let { proc ->
            runCatching {
                proc.destroy()
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    if (!proc.waitFor(800, TimeUnit.MILLISECONDS)) {
                        proc.destroyForcibly()
                    }
                } else if (proc.isAlive) {
                    proc.destroyForcibly()
                }
            }
        }
        process = null
        _state.update { cur ->
            cur.copy(
                running = false,
                connected = false,
                reconnecting = false,
                reconnectAttempt = 0,
                kind = TunnelKind.NONE,
                publicUrl = null,
                vpnWarning = detectActiveVpnWarning()
            )
        }
    }

    private fun normalizeHttpsDomain(domain: String): String {
        val cleaned = domain.trim().removeSuffix("/")
        return when {
            cleaned.startsWith("https://", ignoreCase = true) -> cleaned
            cleaned.startsWith("http://", ignoreCase = true) -> "https://" + cleaned.substring(7)
            else -> "https://$cleaned"
        }
    }

    companion object {
        private fun isFakeOrSpecialIp(addr: InetAddress): Boolean {
            val bytes = addr.address
            if (bytes.size == 4) {
                val b0 = bytes[0].toInt() and 0xFF
                val b1 = bytes[1].toInt() and 0xFF
                // RFC 2544 198.18.0.0/15 (Clash/Mihomo/Sing-box Fake-IP), RFC 6598 100.64.0.0/10, RFC 1918
                if (b0 == 198 && (b1 == 18 || b1 == 19)) return true
                if (b0 == 100 && b1 in 64..127) return true
                if (b0 == 10) return true
                if (b0 == 172 && b1 in 16..31) return true
                if (b0 == 192 && b1 == 168) return true
                if (b0 == 169 && b1 == 254) return true
            } else if (bytes.size == 16) {
                val b0 = bytes[0].toInt() and 0xFF
                // fc00::/7 Unique Local IPv6 (often used by VPN tun DNS)
                if ((b0 and 0xFE) == 0xFC) return true
            }
            return false
        }
    }

    /**
     * Lightweight RFC 1035 / RFC 8484 dual-stack (UDP + TCP) localhost DNS proxy.
     * Routes DNS wire queries over DoH (HTTPS/443), falling back to filtered public UDP/TCP:53
     * resolvers and Android InetAddress + Cloudflare edge discovery fallback.
     */
    private class LocalDnsProxy(
        private val scope: CoroutineScope,
        private val vpnChecker: () -> Boolean,
        @Volatile private var fallbackDnsIps: List<String>,
        private val onWarningLog: (String) -> Unit
    ) {
        private data class DnsQuestion(
            val qname: String,
            val qtype: Int,
            val qclass: Int,
            val questionSection: ByteArray
        )

        private data class CachedDnsReply(
            val wireBytes: ByteArray,
            val expiresAtMs: Long
        )

        private var udpSocket: DatagramSocket? = null
        private var tcpSocket: ServerSocket? = null
        private var udpJob: Job? = null
        private var tcpJob: Job? = null
        @Volatile
        private var closed = false
        @Volatile
        var localPort: Int = 0
            private set

        val localAddressString: String
            get() = if (localPort > 0) "127.0.0.1:$localPort" else ""

        private val cache = ConcurrentHashMap<String, CachedDnsReply>()
        private val querySemaphore = Semaphore(32)
        private val maxCacheEntries = 512

        fun isAlive(): Boolean = !closed && udpSocket?.isClosed == false && localPort > 0

        fun updateConfig(@Suppress("UNUSED_PARAMETER") vpnActive: Boolean, dnsIps: List<String>) {
            fallbackDnsIps = dnsIps
        }

        fun start() {
            val localhost = InetAddress.getByName("127.0.0.1")
            var boundUdp: DatagramSocket? = null
            var boundTcp: ServerSocket? = null
            for (i in 0 until 8) {
                val udp = DatagramSocket(0, localhost)
                val port = udp.localPort
                val tcp = runCatching { ServerSocket(port, 32, localhost) }.getOrNull()
                if (tcp != null) {
                    boundUdp = udp
                    boundTcp = tcp
                    break
                }
                runCatching { udp.close() }
            }
            if (boundUdp == null) {
                boundUdp = DatagramSocket(0, localhost)
            }
            udpSocket = boundUdp
            tcpSocket = boundTcp
            localPort = boundUdp.localPort

            udpJob = scope.launch(Dispatchers.IO) {
                val buf = ByteArray(4096)
                while (!closed && isActive) {
                    val packet = DatagramPacket(buf, buf.size)
                    val received = runCatching {
                        boundUdp.receive(packet)
                        true
                    }.getOrDefault(false)
                    if (!received) {
                        if (closed || boundUdp.isClosed) break
                        continue
                    }
                    val queryCopy = packet.data.copyOfRange(packet.offset, packet.offset + packet.length)
                    val clientAddr = packet.address
                    val clientPort = packet.port
                    scope.launch(Dispatchers.IO) {
                        val reply = querySemaphore.withPermit {
                            resolveWirePacket(queryCopy)
                        } ?: return@launch
                        runCatching {
                            boundUdp.send(DatagramPacket(reply, reply.size, clientAddr, clientPort))
                        }
                    }
                }
            }

            if (boundTcp != null) {
                tcpJob = scope.launch(Dispatchers.IO) {
                    while (!closed && isActive) {
                        val client = runCatching { boundTcp.accept() }.getOrNull()
                        if (client == null) {
                            if (closed || boundTcp.isClosed) break
                            continue
                        }
                        scope.launch(Dispatchers.IO) {
                            querySemaphore.withPermit {
                                handleTcpClient(client)
                            }
                        }
                    }
                }
            }
        }

        private suspend fun handleTcpClient(client: Socket) {
            runCatching {
                client.use { sock ->
                    sock.soTimeout = 5_000
                    val input = DataInputStream(sock.getInputStream())
                    val output = DataOutputStream(sock.getOutputStream())
                    val length = input.readUnsignedShort()
                    if (length < 12 || length > 8192) return
                    val query = ByteArray(length)
                    input.readFully(query)
                    val reply = resolveWirePacket(query) ?: return
                    output.writeShort(reply.size)
                    output.write(reply)
                    output.flush()
                }
            }
        }

        fun close() {
            closed = true
            udpJob?.cancel()
            tcpJob?.cancel()
            runCatching { udpSocket?.close() }
            runCatching { tcpSocket?.close() }
            udpSocket = null
            tcpSocket = null
            localPort = 0
        }

        private suspend fun resolveWirePacket(query: ByteArray): ByteArray? {
            if (query.size < 12) return null
            val q = parseQuestion(query)
            val now = System.currentTimeMillis()
            val cacheKey = q?.let { "${it.qname}:${it.qtype}:${it.qclass}" }

            if (cacheKey != null) {
                val cached = cache[cacheKey]
                if (cached != null && cached.expiresAtMs > now) {
                    return withMatchingTxId(cached.wireBytes, query)
                }
            }

            val vpnActive = vpnChecker()
            val dohEndpoints = if (vpnActive) {
                listOf(
                    "https://1.1.1.1/dns-query",
                    "https://8.8.8.8/dns-query",
                    "https://1.0.0.1/dns-query",
                    "https://dns.alidns.com/dns-query",
                    "https://doh.pub/dns-query"
                )
            } else {
                listOf(
                    "https://dns.alidns.com/dns-query",
                    "https://doh.pub/dns-query",
                    "https://1.1.1.1/dns-query",
                    "https://8.8.8.8/dns-query",
                    "https://1.0.0.1/dns-query"
                )
            }

            // 1. Race DoH (RFC 8484 HTTPS/443) for fast positive answer (RCODE=0 & ANCOUNT>0)
            var response = raceDoH(query, dohEndpoints)

            // 2. Fallback to direct UDP/TCP:53 public resolvers
            if (response == null) {
                response = raceDirectUdpTcpDns(query, fallbackDnsIps)
            }

            // 3. Emergency Android InetAddress + Cloudflare Tunnel Anycast edge fallback
            if (response == null && q != null) {
                response = buildEmergencyFallbackResponse(query, q)
            }

            // 4. Clean empty NOERROR if it's e.g. AAAA when only IPv4 exists
            if (response == null && q != null) {
                response = buildEmptyNoErrorResponse(query, q)
            }

            if (response != null && cacheKey != null && hasPositiveAnswer(response)) {
                if (cache.size >= maxCacheEntries) {
                    cache.entries.removeIf { it.value.expiresAtMs <= now }
                    if (cache.size >= maxCacheEntries) {
                        cache.entries
                            .sortedBy { it.value.expiresAtMs }
                            .take(cache.size - maxCacheEntries + 64)
                            .forEach { cache.remove(it.key) }
                    }
                }
                cache[cacheKey] = CachedDnsReply(
                    wireBytes = response.copyOf(),
                    expiresAtMs = now + 60_000L
                )
            }
            return response?.let { withMatchingTxId(it, query) }
        }

        private suspend fun raceDoH(query: ByteArray, endpoints: List<String>): ByteArray? = coroutineScope {
            val jobs = endpoints.map { endpoint ->
                async(Dispatchers.IO) { queryDoHSingle(endpoint, query) }
            }.toMutableList()

            while (jobs.isNotEmpty()) {
                val (finished, result) = select {
                    jobs.forEach { job ->
                        job.onAwait { res -> job to res }
                    }
                }
                jobs.remove(finished)
                if (result != null && hasPositiveAnswer(result)) {
                    jobs.forEach { it.cancel() }
                    return@coroutineScope result
                }
            }
            null
        }

        private fun queryDoHSingle(endpoint: String, query: ByteArray): ByteArray? {
            return runCatching {
                val conn = (URL(endpoint).openConnection() as HttpsURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 2_500
                    readTimeout = 3_000
                    doOutput = true
                    useCaches = false
                    setRequestProperty("Content-Type", "application/dns-message")
                    setRequestProperty("Accept", "application/dns-message")
                }
                try {
                    conn.outputStream.use { out -> out.write(query) }
                    if (conn.responseCode !in 200..299) return null
                    val bytes = conn.inputStream.use { it.readBytes() }
                    bytes.takeIf { it.size >= 12 }
                } finally {
                    conn.disconnect()
                }
            }.getOrNull()
        }

        private suspend fun raceDirectUdpTcpDns(query: ByteArray, servers: List<String>): ByteArray? = coroutineScope {
            val targets = servers.take(4)
            if (targets.isEmpty()) return@coroutineScope null
            val jobs = targets.flatMap { serverIp ->
                listOf(
                    async(Dispatchers.IO) { queryUdpDnsSingle(serverIp, 53, query) },
                    async(Dispatchers.IO) { queryTcpDnsSingle(serverIp, 53, query) }
                )
            }.toMutableList()

            while (jobs.isNotEmpty()) {
                val (finished, result) = select {
                    jobs.forEach { job ->
                        job.onAwait { res -> job to res }
                    }
                }
                jobs.remove(finished)
                if (result != null && hasPositiveAnswer(result)) {
                    jobs.forEach { it.cancel() }
                    return@coroutineScope result
                }
            }
            null
        }

        private fun queryUdpDnsSingle(ip: String, port: Int, query: ByteArray): ByteArray? {
            return runCatching {
                DatagramSocket().use { sock ->
                    sock.soTimeout = 2_000
                    val addr = InetAddress.getByName(ip)
                    sock.send(DatagramPacket(query, query.size, addr, port))
                    val buf = ByteArray(4096)
                    val resp = DatagramPacket(buf, buf.size)
                    sock.receive(resp)
                    val bytes = buf.copyOfRange(0, resp.length)
                    // If truncated (TC bit 0x02 in byte 2), retry over TCP
                    if (bytes.size >= 12 && (bytes[2].toInt() and 0x02) != 0) {
                        return queryTcpDnsSingle(ip, port, query)
                    }
                    bytes.takeIf { it.size >= 12 }
                }
            }.getOrNull()
        }

        private fun queryTcpDnsSingle(ip: String, port: Int, query: ByteArray): ByteArray? {
            return runCatching {
                Socket().use { sock ->
                    sock.connect(InetSocketAddress(InetAddress.getByName(ip), port), 2_000)
                    sock.soTimeout = 2_500
                    val out = DataOutputStream(sock.getOutputStream())
                    val inp = DataInputStream(sock.getInputStream())
                    out.writeShort(query.size)
                    out.write(query)
                    out.flush()
                    val len = inp.readUnsignedShort()
                    if (len < 12 || len > 8192) return null
                    val bytes = ByteArray(len)
                    inp.readFully(bytes)
                    bytes
                }
            }.getOrNull()
        }

        private fun buildEmergencyFallbackResponse(query: ByteArray, q: DnsQuestion): ByteArray? {
            // QTYPE 33 = SRV
            if (q.qtype == 33 && q.qname.contains("argotunnel.com")) {
                return buildSrvResponse(
                    query = query,
                    questionSection = q.questionSection,
                    records = listOf(
                        Triple(1, 7844, "region1.v2.argotunnel.com"),
                        Triple(2, 7844, "region2.v2.argotunnel.com")
                    )
                )
            }

            // QTYPE 1 = A (IPv4)
            if (q.qtype == 1) {
                val systemIpv4 = runCatching {
                    InetAddress.getAllByName(q.qname)
                        .filterIsInstance<Inet4Address>()
                        .filter { !it.isLoopbackAddress && !isFakeOrSpecialIp(it) }
                        .mapNotNull { it.hostAddress }
                }.getOrDefault(emptyList())

                val resolved = when {
                    systemIpv4.isNotEmpty() -> systemIpv4
                    q.qname == "region1.v2.argotunnel.com" -> {
                        onWarningLog("DoH 与直连 DNS 不可用，已使用内置 Anycast IP 回退解析 ${q.qname}")
                        listOf(
                            "198.41.192.7",
                            "198.41.192.27",
                            "198.41.192.47",
                            "198.41.192.77",
                            "198.41.192.167"
                        )
                    }
                    q.qname == "region2.v2.argotunnel.com" -> {
                        onWarningLog("DoH 与直连 DNS 不可用，已使用内置 Anycast IP 回退解析 ${q.qname}")
                        listOf(
                            "198.41.200.13",
                            "198.41.200.23",
                            "198.41.200.43",
                            "198.41.200.73",
                            "198.41.200.193"
                        )
                    }
                    else -> emptyList()
                }
                if (resolved.isNotEmpty()) {
                    return buildAddressResponse(query, q.questionSection, typeCode = 1, ips = resolved)
                }
            }

            // QTYPE 28 = AAAA (IPv6)
            if (q.qtype == 28) {
                val systemIpv6 = runCatching {
                    InetAddress.getAllByName(q.qname)
                        .filterIsInstance<Inet6Address>()
                        .filter { !it.isLoopbackAddress && !isFakeOrSpecialIp(it) }
                        .mapNotNull { it.hostAddress?.substringBefore('%') }
                }.getOrDefault(emptyList())
                if (systemIpv6.isNotEmpty()) {
                    return buildAddressResponse(query, q.questionSection, typeCode = 28, ips = systemIpv6)
                }
            }
            return null
        }

        private fun buildEmptyNoErrorResponse(query: ByteArray, q: DnsQuestion): ByteArray {
            val out = ByteArrayOutputStream(12 + q.questionSection.size)
            writeHeader(out, query, answerCount = 0)
            out.write(q.questionSection)
            return out.toByteArray()
        }

        private fun buildSrvResponse(
            query: ByteArray,
            questionSection: ByteArray,
            records: List<Triple<Int, Int, String>>
        ): ByteArray {
            val out = ByteArrayOutputStream(256)
            writeHeader(out, query, answerCount = records.size)
            out.write(questionSection)
            for ((priority, port, targetHost) in records) {
                val targetBytes = encodeDnsName(targetHost)
                val rdLength = 6 + targetBytes.size
                // Pointer to QNAME at offset 12 (0xC00C)
                out.write(0xC0)
                out.write(0x0C)
                // TYPE SRV (33)
                out.write(0x00)
                out.write(33)
                // CLASS IN (1)
                out.write(0x00)
                out.write(0x01)
                // TTL 60s
                out.write(0x00)
                out.write(0x00)
                out.write(0x00)
                out.write(60)
                // RDLENGTH
                out.write((rdLength shr 8) and 0xFF)
                out.write(rdLength and 0xFF)
                // Priority
                out.write((priority shr 8) and 0xFF)
                out.write(priority and 0xFF)
                // Weight = 1
                out.write(0x00)
                out.write(0x01)
                // Port
                out.write((port shr 8) and 0xFF)
                out.write(port and 0xFF)
                // Target labels
                out.write(targetBytes)
            }
            return out.toByteArray()
        }

        private fun buildAddressResponse(
            query: ByteArray,
            questionSection: ByteArray,
            typeCode: Int,
            ips: List<String>
        ): ByteArray? {
            val encodedAddrs = ips.mapNotNull { ip ->
                runCatching { InetAddress.getByName(ip).address }.getOrNull()
                    ?.takeIf { (typeCode == 1 && it.size == 4) || (typeCode == 28 && it.size == 16) }
            }
            if (encodedAddrs.isEmpty()) return null

            val out = ByteArrayOutputStream(256)
            writeHeader(out, query, answerCount = encodedAddrs.size)
            out.write(questionSection)
            for (addrBytes in encodedAddrs) {
                out.write(0xC0)
                out.write(0x0C)
                out.write(0x00)
                out.write(typeCode and 0xFF)
                out.write(0x00)
                out.write(0x01)
                out.write(0x00)
                out.write(0x00)
                out.write(0x00)
                out.write(60)
                out.write(0x00)
                out.write(addrBytes.size)
                out.write(addrBytes)
            }
            return out.toByteArray()
        }

        private fun writeHeader(out: ByteArrayOutputStream, query: ByteArray, answerCount: Int) {
            out.write(query[0].toInt() and 0xFF)
            out.write(query[1].toInt() and 0xFF)
            // Flags: QR=1, RD=1, RA=1, RCODE=0 -> 0x8180
            out.write(0x81)
            out.write(0x80)
            // QDCOUNT = 1
            out.write(0x00)
            out.write(0x01)
            // ANCOUNT
            out.write((answerCount shr 8) and 0xFF)
            out.write(answerCount and 0xFF)
            // NSCOUNT = 0, ARCOUNT = 0
            out.write(0x00)
            out.write(0x00)
            out.write(0x00)
            out.write(0x00)
        }

        private fun encodeDnsName(name: String): ByteArray {
            val out = ByteArrayOutputStream(name.length + 2)
            name.trim('.').split('.').filter { it.isNotEmpty() }.forEach { label ->
                val bytes = label.toByteArray(Charsets.US_ASCII)
                out.write(bytes.size and 0x3F)
                out.write(bytes)
            }
            out.write(0x00)
            return out.toByteArray()
        }

        private fun parseQuestion(query: ByteArray): DnsQuestion? {
            if (query.size < 17) return null
            var idx = 12
            val labels = mutableListOf<String>()
            while (idx < query.size) {
                val len = query[idx].toInt() and 0xFF
                if (len == 0) {
                    idx += 1
                    break
                }
                if ((len and 0xC0) != 0 || idx + 1 + len >= query.size) return null
                labels += String(query, idx + 1, len, Charsets.US_ASCII)
                idx += 1 + len
            }
            if (idx + 4 > query.size) return null
            val qtype = ((query[idx].toInt() and 0xFF) shl 8) or (query[idx + 1].toInt() and 0xFF)
            val qclass = ((query[idx + 2].toInt() and 0xFF) shl 8) or (query[idx + 3].toInt() and 0xFF)
            val qEnd = idx + 4
            return DnsQuestion(
                qname = labels.joinToString(".").lowercase(),
                qtype = qtype,
                qclass = qclass,
                questionSection = query.copyOfRange(12, qEnd)
            )
        }

        private fun hasPositiveAnswer(wire: ByteArray): Boolean {
            if (wire.size < 12) return false
            val rcode = wire[3].toInt() and 0x0F
            val ancount = ((wire[6].toInt() and 0xFF) shl 8) or (wire[7].toInt() and 0xFF)
            return rcode == 0 && ancount > 0
        }

        private fun withMatchingTxId(wire: ByteArray, query: ByteArray): ByteArray {
            if (wire.size < 2 || query.size < 2) return wire
            val copy = wire.copyOf()
            copy[0] = query[0]
            copy[1] = query[1]
            return copy
        }
    }
}
