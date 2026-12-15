package com.familychat.admin.network

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

@Serializable
data class TailscaleOAuthTokenResponse(
    @SerialName("access_token") val accessToken: String = "",
    @SerialName("expires_in") val expiresIn: Long = 0L,
    val error: String = ""
)

@Serializable
data class TailscaleDevice(
    val id: String = "",
    val name: String = "",
    val hostname: String = "",
    val addresses: List<String> = emptyList(),
    val online: Boolean = false,
    val lastSeen: String = "",
    val os: String = "",
    val tags: List<String> = emptyList(),
    val authorized: Boolean = true
) {
    val primaryIp: String
        get() = addresses.firstOrNull { it.startsWith("100.") } ?: addresses.firstOrNull().orEmpty()
}

@Serializable
private data class TailscaleDevicesResponse(
    val devices: List<TailscaleDevice> = emptyList()
)

@Serializable
data class MintedAuthKeyResult(
    val id: String = "",
    val key: String = "",
    val created: String = "",
    val expires: String = ""
)

@Serializable
private data class CreateKeyRequest(
    val capabilities: CreateKeyCapabilities,
    val expirySeconds: Long,
    val description: String
)

@Serializable
private data class CreateKeyCapabilities(
    val devices: CreateKeyDeviceCaps
)

@Serializable
private data class CreateKeyDeviceCaps(
    val create: CreateKeyCreateRule
)

@Serializable
private data class CreateKeyCreateRule(
    val reusable: Boolean = false,
    val ephemeral: Boolean = false,
    val preauthorized: Boolean = true,
    val tags: List<String> = listOf("tag:hearth-member")
)

/**
 * Tailscale Admin API v2 client for Primary & Standby `:admin-app` consoles:
 * - Exchanges OAuth Client ID/Secret or uses direct API Key
 * - Pushes HearthChat ACL policy (`tag:hearth-admin` & `tag:hearth-member`)
 * - Mints strictly single-use preauthorized AuthKeys (`reusable = false`)
 * - Lists active Tailnet devices & kicks unauthorized/removed members immediately
 */
object TailscaleAdminClient {
    private const val DEFAULT_API_BASE = "https://api.tailscale.com"

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val tokenMutex = Mutex()
    @Volatile
    private var cachedOAuthToken: String = ""
    @Volatile
    private var cachedOAuthKeyHash: String = ""
    @Volatile
    private var cachedOAuthExpiresAt: Long = 0L

    fun invalidateOAuthCache() {
        cachedOAuthToken = ""
        cachedOAuthKeyHash = ""
        cachedOAuthExpiresAt = 0L
    }

    fun resolveApiBase(controlUrl: String): String {
        val clean = controlUrl.trim().removeSuffix("/")
        if (clean.isBlank()) return DEFAULT_API_BASE
        return if (clean.startsWith("https://", ignoreCase = true) || clean.startsWith("http://", ignoreCase = true)) {
            clean
        } else {
            "https://$clean"
        }
    }

    suspend fun resolveBearer(
        apiKey: String,
        clientId: String,
        clientSecret: String,
        controlUrl: String = ""
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanApiKey = apiKey.trim()
            if (cleanApiKey.isNotBlank()) {
                return@runCatching cleanApiKey
            }
            val cid = clientId.trim()
            val csec = clientSecret.trim()
            require(cid.isNotBlank() && csec.isNotBlank()) {
                "请先填写 Tailscale OAuth Client ID / Secret 或 API Key"
            }
            tokenMutex.withLock {
                val cacheSig = "$cid:$csec:${controlUrl.trim()}"
                val now = System.currentTimeMillis()
                if (cachedOAuthToken.isNotBlank() && cachedOAuthKeyHash == cacheSig && now < cachedOAuthExpiresAt - 30_000L) {
                    return@withLock cachedOAuthToken
                }

                val base = resolveApiBase(controlUrl)
                val form = "client_id=${urlEnc(cid)}&client_secret=${urlEnc(csec)}"
                val (code, body) = execute(
                    method = "POST",
                    urlString = "$base/api/v2/oauth/token",
                    bearer = null,
                    contentType = "application/x-www-form-urlencoded",
                    bodyText = form
                )
                if (code !in 200..299) {
                    invalidateOAuthCache()
                    throw IllegalStateException("Tailscale OAuth 换取令牌失败 ($code): ${body.take(180)}")
                }
                val resp = json.decodeFromString<TailscaleOAuthTokenResponse>(body)
                require(resp.accessToken.isNotBlank()) {
                    resp.error.ifBlank { "Tailscale OAuth 未返回有效访问令牌" }
                }
                cachedOAuthToken = resp.accessToken
                cachedOAuthKeyHash = cacheSig
                cachedOAuthExpiresAt = System.currentTimeMillis() + (resp.expiresIn.coerceAtLeast(300L) * 1000L)
                resp.accessToken
            }
        }
    }

    suspend fun pushHearthAclPolicy(
        tailnet: String,
        bearer: String,
        controlUrl: String = ""
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val tn = urlEnc(tailnet.trim().ifBlank { "-" })
            val base = resolveApiBase(controlUrl)
            val aclJson = """
                {
                  "tagOwners": {
                    "tag:hearth-admin": ["autogroup:admin", "tag:hearth-admin"],
                    "tag:hearth-member": ["autogroup:admin", "tag:hearth-admin"]
                  },
                  "acls": [
                    {
                      "action": "accept",
                      "src": ["tag:hearth-admin", "tag:hearth-member"],
                      "dst": ["tag:hearth-admin:*", "tag:hearth-member:*"]
                    },
                    {
                      "action": "accept",
                      "src": ["autogroup:member"],
                      "dst": ["tag:hearth-admin:*", "tag:hearth-member:*"]
                    }
                  ],
                  "autoApprovers": {
                    "exitNode": ["tag:hearth-admin"]
                  }
                }
            """.trimIndent()
            val (code, body) = execute(
                method = "POST",
                urlString = "$base/api/v2/tailnet/$tn/acl",
                bearer = bearer,
                contentType = "application/json",
                bodyText = aclJson
            )
            if (code !in 200..299) {
                if (code == 401 || code == 403) invalidateOAuthCache()
                throw IllegalStateException("ACL 规则下发失败 ($code): ${body.take(200)}")
            }
        }
    }

    suspend fun mintSingleUseMemberAuthKey(
        tailnet: String,
        bearer: String,
        expiryHours: Int = 24,
        description: String = "HearthChat Member One-Time Key",
        controlUrl: String = "",
        tags: List<String> = listOf("tag:hearth-member")
    ): Result<MintedAuthKeyResult> = withContext(Dispatchers.IO) {
        runCatching {
            val tn = urlEnc(tailnet.trim().ifBlank { "-" })
            val base = resolveApiBase(controlUrl)
            val resolvedTags = tags.map { it.trim() }.filter { it.isNotBlank() }.ifEmpty { listOf("tag:hearth-member") }
            val payload = json.encodeToString(
                CreateKeyRequest(
                    capabilities = CreateKeyCapabilities(
                        devices = CreateKeyDeviceCaps(
                            create = CreateKeyCreateRule(
                                reusable = false,
                                ephemeral = false,
                                preauthorized = true,
                                tags = resolvedTags
                            )
                        )
                    ),
                    expirySeconds = expiryHours.coerceIn(1, 24 * 30) * 3600L,
                    description = description.take(50)
                )
            )
            val (code, body) = execute(
                method = "POST",
                urlString = "$base/api/v2/tailnet/$tn/keys",
                bearer = bearer,
                contentType = "application/json",
                bodyText = payload
            )
            if (code !in 200..299) {
                if (code == 401 || code == 403) invalidateOAuthCache()
                throw IllegalStateException("签发一次性 AuthKey 失败 ($code): ${body.take(200)}")
            }
            val res = json.decodeFromString<MintedAuthKeyResult>(body)
            require(res.key.isNotBlank()) { "Tailscale 未返回可用的 AuthKey，请确认 OAuth Scope 含 auth_keys 写入权限" }
            res
        }
    }

    suspend fun listDevices(
        tailnet: String,
        bearer: String,
        controlUrl: String = ""
    ): Result<List<TailscaleDevice>> = withContext(Dispatchers.IO) {
        runCatching {
            val tn = urlEnc(tailnet.trim().ifBlank { "-" })
            val base = resolveApiBase(controlUrl)
            val (code, body) = execute(
                method = "GET",
                urlString = "$base/api/v2/tailnet/$tn/devices",
                bearer = bearer
            )
            if (code !in 200..299) {
                if (code == 401 || code == 403) invalidateOAuthCache()
                throw IllegalStateException("获取组网成员设备失败 ($code): ${body.take(180)}")
            }
            json.decodeFromString<TailscaleDevicesResponse>(body).devices
        }
    }

    suspend fun deleteDevice(
        deviceId: String,
        bearer: String,
        controlUrl: String = ""
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val id = urlEnc(deviceId.trim())
            require(id.isNotBlank()) { "设备 ID 不能为空" }
            val base = resolveApiBase(controlUrl)
            val (code, body) = execute(
                method = "DELETE",
                urlString = "$base/api/v2/device/$id",
                bearer = bearer
            )
            if (code !in 200..299) {
                if (code == 401 || code == 403) invalidateOAuthCache()
                throw IllegalStateException("踢出设备失败 ($code): ${body.take(180)}")
            }
        }
    }

    private fun urlEnc(raw: String): String = URLEncoder.encode(raw, StandardCharsets.UTF_8.name())

    private fun execute(
        method: String,
        urlString: String,
        bearer: String?,
        contentType: String = "application/json",
        bodyText: String? = null
    ): Pair<Int, String> {
        val conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 12_000
            readTimeout = 20_000
            setRequestProperty("Accept", "application/json")
            if (!bearer.isNullOrBlank()) {
                setRequestProperty("Authorization", "Bearer $bearer")
            }
            if (bodyText != null) {
                doOutput = true
                setRequestProperty("Content-Type", contentType)
            }
        }
        return try {
            if (bodyText != null) {
                conn.outputStream.use { out ->
                    out.write(bodyText.toByteArray(StandardCharsets.UTF_8))
                }
            }
            val code = conn.responseCode
            val stream: InputStream? = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader(StandardCharsets.UTF_8)?.use { it.readText() }.orEmpty()
            code to body
        } finally {
            conn.disconnect()
        }
    }
}
