package com.familychat.admin.network

import com.familychat.admin.BuildConfig
import com.familychat.shared.ErrorResponse
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets

@Serializable
data class AdminOtpVerifyRequest(
    val passcode: String,
    val deviceLabel: String = ""
)

@Serializable
data class AdminOtpVerifyResponse(
    val ok: Boolean = false,
    val expiresAt: Long? = null,
    val error: String = ""
)

/**
 * Strictly one-time passcode (OTP) activation client for `:admin-app`.
 * The license portal validates ONLY the single-use authorization passcode once per phone.
 * Customer Tailscale keys, OAuth secrets, Tunnel tokens, domains, and member rosters stay
 * 100% on the customer's own devices and are never uploaded.
 */
object ManagerPortalClient {
    val DEFAULT_MANAGER_URL: String =
        BuildConfig.MANAGEMENT_PORTAL_URL.trim().removeSuffix("/").ifBlank { "https://v0v0.cc.cd" }

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    suspend fun verifyOneTimePasscode(
        oneTimePasscode: String,
        deviceLabel: String = "",
        managerUrl: String = DEFAULT_MANAGER_URL
    ): Result<AdminOtpVerifyResponse> = withContext(Dispatchers.IO) {
        runCatching {
            val baseUrl = normalizeHttpsUrl(managerUrl.ifBlank { DEFAULT_MANAGER_URL })
            val cleanPasscode = oneTimePasscode.trim()
            require(cleanPasscode.length >= 6) { "请输入有效的管理端一次性授权口令" }

            val payload = json.encodeToString(
                AdminOtpVerifyRequest(
                    passcode = cleanPasscode,
                    deviceLabel = deviceLabel.trim()
                )
            )
            val (code, body) = executeRequest(
                method = "POST",
                urlString = "$baseUrl/api/external/backend/activate",
                jsonBody = payload
            )
            if (code !in 200..299) {
                val parsedErr = runCatching { json.decodeFromString<AdminOtpVerifyResponse>(body).error }
                    .getOrNull()?.takeIf { it.isNotBlank() }
                    ?: parseError(body)
                    ?: "一次性授权口令校验失败 ($code)"
                throw IllegalStateException(parsedErr)
            }
            val resp = json.decodeFromString<AdminOtpVerifyResponse>(body)
            if (!resp.ok) {
                throw IllegalStateException(resp.error.ifBlank { "一次性授权口令无效或已被使用" })
            }
            resp
        }
    }

    private fun normalizeHttpsUrl(raw: String): String {
        val trimmed = raw.trim().removeSuffix("/")
        if (trimmed.isBlank()) throw IllegalStateException("授权服务地址不能为空")
        if (trimmed.startsWith("http://", ignoreCase = true)) {
            throw IllegalStateException("授权服务仅支持 HTTPS 安全连接")
        }
        return if (trimmed.startsWith("https://", ignoreCase = true)) trimmed else "https://$trimmed"
    }

    private fun parseError(body: String): String? {
        if (body.isBlank()) return null
        return runCatching { json.decodeFromString<ErrorResponse>(body).error }
            .getOrNull()
            ?.takeIf { it.isNotBlank() }
    }

    private fun executeRequest(
        method: String,
        urlString: String,
        jsonBody: String? = null
    ): Pair<Int, String> {
        val conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 10_000
            readTimeout = 15_000
            setRequestProperty("Accept", "application/json")
            if (jsonBody != null) {
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
            }
        }
        return try {
            if (jsonBody != null) {
                conn.outputStream.use { out ->
                    out.write(jsonBody.toByteArray(StandardCharsets.UTF_8))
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
