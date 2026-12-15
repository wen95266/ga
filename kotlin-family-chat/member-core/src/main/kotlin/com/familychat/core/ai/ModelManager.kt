package com.familychat.core.ai

import android.app.ActivityManager
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

enum class DeviceRamTier(val label: String, val minRamGb: Int) {
    LOW("入门级 (4GB 及以下)", 0),
    MEDIUM("均衡级 (6GB - 8GB)", 6),
    HIGH("旗舰级 (12GB 及以上)", 11)
}

enum class ModelCapability(val label: String) {
    TEXT_CHAT("对话与整理")
}

data class OfflineModelSpec(
    val id: String,
    val name: String,
    val fileName: String,
    val sizeMb: Int,
    val minRamGb: Int,
    val tier: DeviceRamTier,
    val capability: ModelCapability,
    val paramBadge: String,
    val summary: String,
    val highlights: String,
    val downloadUrl: String,
    val expectedSha256: String? = null
)

data class ModelDownloadState(
    val modelId: String? = null,
    val downloading: Boolean = false,
    val progressPercent: Int = 0,
    val downloadedMb: Int = 0,
    val totalMb: Int = 0,
    val error: String? = null
)

object ModelCatalog {
    val models: List<OfflineModelSpec> = listOf(
        OfflineModelSpec(
            id = "gemma-3-1b-int4",
            name = "Gemma-3 1B Int4（轻量极速版）",
            fileName = "gemma3-1b-it-int4.task",
            sizeMb = 554,
            minRamGb = 4,
            tier = DeviceRamTier.LOW,
            capability = ModelCapability.TEXT_CHAT,
            paramBadge = "1B · Int4",
            summary = "体积小、加载快，适合 4GB 入门机日常个人问答、账单提取和频道摘要。",
            highlights = "低内存占用 · 极速冷启动 · 对话与日常整理",
            downloadUrl = "https://huggingface.co/litert-community/Gemma3-1B-IT/resolve/main/gemma3-1b-it-int4.task"
        ),
        OfflineModelSpec(
            id = "qwen2.5-1.5b-int4",
            name = "Qwen2.5 1.5B Int4（中文均衡版）",
            fileName = "Qwen2.5-1.5B-Instruct_multi-prefill-seq_q8_ekv1280.task",
            sizeMb = 980,
            minRamGb = 6,
            tier = DeviceRamTier.MEDIUM,
            capability = ModelCapability.TEXT_CHAT,
            paramBadge = "1.5B · Int4",
            summary = "专为中文语义优化，支持个人对话、作业辅导与家庭日常清单整理。",
            highlights = "中文语义强 · 速度与精度兼顾 · 6-8GB 手机首选",
            downloadUrl = "https://huggingface.co/litert-community/Qwen2.5-1.5B-Instruct/resolve/main/Qwen2.5-1.5B-Instruct_multi-prefill-seq_q8_ekv1280.task"
        ),
        OfflineModelSpec(
            id = "qwen2.5-3b-int4",
            name = "Qwen2.5 3B Int4（旗舰中文版）",
            fileName = "Qwen2.5-3B-Instruct_multi-prefill-seq_q8_ekv1280.task",
            sizeMb = 2100,
            minRamGb = 8,
            tier = DeviceRamTier.HIGH,
            capability = ModelCapability.TEXT_CHAT,
            paramBadge = "3B · Int4",
            summary = "高精度端侧中文理解，适合长对话推理、结构化表单与家庭纪要归纳。",
            highlights = "高推理精度 · 复杂提示词稳定 · 8GB+ 机型",
            downloadUrl = "https://huggingface.co/litert-community/Qwen2.5-3B-Instruct/resolve/main/Qwen2.5-3B-Instruct_multi-prefill-seq_q8_ekv1280.task"
        )
    )

    fun detectDeviceRamGb(context: Context): Pair<Int, Int> {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        am.getMemoryInfo(memInfo)
        val totalGb = (memInfo.totalMem / (1024.0 * 1024.0 * 1024.0)).toInt().coerceAtLeast(1)
        val availGb = (memInfo.availMem / (1024.0 * 1024.0 * 1024.0)).toInt().coerceAtLeast(1)
        return totalGb to availGb
    }

    fun recommendedTier(totalRamGb: Int): DeviceRamTier = when {
        totalRamGb >= 11 -> DeviceRamTier.HIGH
        totalRamGb >= 6 -> DeviceRamTier.MEDIUM
        else -> DeviceRamTier.LOW
    }
}

class ModelDownloadManager(
    private val context: Context,
    private val scope: CoroutineScope
) {
    private val modelsDir: File
        get() = File(context.getExternalFilesDir(null) ?: context.filesDir, "offline_models")
            .apply { mkdirs() }

    private val _downloadState = MutableStateFlow(ModelDownloadState())
    val downloadState: StateFlow<ModelDownloadState> = _downloadState.asStateFlow()

    private val _downloadedFiles = MutableStateFlow<Map<String, File>>(emptyMap())
    val downloadedFiles: StateFlow<Map<String, File>> = _downloadedFiles.asStateFlow()

    private var activeJob: Job? = null
    @Volatile
    private var deletePartialOnCancel: Boolean = false

    init {
        refreshDownloadedModels()
    }

    fun refreshDownloadedModels() {
        val map = linkedMapOf<String, File>()
        ModelCatalog.models.forEach { spec ->
            val target = File(modelsDir, spec.fileName)
            if (target.exists() && target.length() > 1024L * 1024L) {
                map[spec.id] = target
            }
        }
        listOf("custom-local-model.task", "custom-local-model.bin")
            .map { File(modelsDir, it) }
            .firstOrNull { it.exists() && it.length() > 1024L * 1024L }
            ?.let { map["custom-local"] = it }
        _downloadedFiles.value = map
    }

    fun startDownload(
        spec: OfflineModelSpec,
        useCnMirror: Boolean = true,
        customMirrorUrl: String? = null
    ) {
        if (_downloadState.value.downloading) return
        val sourceUrl = customMirrorUrl?.takeIf { it.isNotBlank() }
            ?: if (useCnMirror) {
                spec.downloadUrl.replaceFirst("https://huggingface.co", "https://hf-mirror.com")
            } else {
                spec.downloadUrl
            }
        deletePartialOnCancel = false
        activeJob = scope.launch(Dispatchers.IO) {
            val partFile = File(modelsDir, "${spec.fileName}.part")
            val etagFile = File(modelsDir, "${spec.fileName}.etag")
            val finalFile = File(modelsDir, spec.fileName)
            var lastKnownTotalMb = spec.sizeMb
            var lastKnownDownloadedMb = if (partFile.exists()) (partFile.length() / (1024L * 1024L)).toInt() else 0
            try {
                _downloadState.value = ModelDownloadState(
                    modelId = spec.id,
                    downloading = true,
                    progressPercent = 0,
                    downloadedMb = lastKnownDownloadedMb,
                    totalMb = spec.sizeMb
                )

                var existingBytes = if (partFile.exists()) partFile.length() else 0L
                val savedEtag = if (etagFile.exists()) {
                    runCatching { etagFile.readText().trim().takeIf { it.isNotBlank() } }.getOrNull()
                } else null
                var connection = openConnectionWithRedirects(sourceUrl, existingBytes)
                val serverEtag = connection.getHeaderField("ETag")?.trim()?.takeIf { it.isNotBlank() }

                if (existingBytes > 0L && connection.responseCode == 206 &&
                    savedEtag != null && serverEtag != null && savedEtag != serverEtag
                ) {
                    connection.disconnect()
                    partFile.delete()
                    etagFile.delete()
                    existingBytes = 0L
                    connection = openConnectionWithRedirects(sourceUrl, 0L)
                }

                var isResumed = false
                var contentLength = -1L
                try {
                    val responseCode = connection.responseCode
                    isResumed = responseCode == 206 && existingBytes > 0L
                    if (responseCode == 416) {
                        partFile.delete()
                        etagFile.delete()
                        throw IllegalStateException("断点续传位置异常（HTTP 416），已清理缓存，请重新下载")
                    }
                    if (responseCode !in 200..299) {
                        throw IllegalStateException("模型源返回 HTTP $responseCode，可切换镜像或导入本地模型")
                    }

                    val freshEtag = connection.getHeaderField("ETag")?.trim()?.takeIf { it.isNotBlank() }
                    if (freshEtag != null) {
                        runCatching { etagFile.writeText(freshEtag) }
                    }
                    if (!isResumed && partFile.exists()) {
                        partFile.delete()
                    }

                    contentLength = connection.contentLengthLong
                    val totalBytes = when {
                        isResumed && contentLength > 0 -> existingBytes + contentLength
                        contentLength > 0 -> contentLength
                        else -> spec.sizeMb.toLong() * 1024L * 1024L
                    }
                    lastKnownTotalMb = (totalBytes / (1024L * 1024L)).toInt().coerceAtLeast(1)

                    connection.inputStream.use { input ->
                        FileOutputStream(partFile, isResumed).use { output ->
                            val buffer = ByteArray(64 * 1024)
                            var copied = if (isResumed) existingBytes else 0L
                            var checkedHeader = isResumed
                            var lastReportedPct = -1
                            var lastReportMs = 0L
                            while (isActive) {
                                val read = input.read(buffer)
                                if (read == -1) break
                                if (!checkedHeader) {
                                    checkedHeader = true
                                    validateInitialMagicBytes(buffer, read, spec.fileName)
                                }
                                output.write(buffer, 0, read)
                                copied += read
                                val nowMs = System.currentTimeMillis()
                                val pct = ((copied * 100) / totalBytes).toInt().coerceIn(0, 99)
                                if (pct != lastReportedPct || nowMs - lastReportMs >= 250L) {
                                    lastReportedPct = pct
                                    lastReportMs = nowMs
                                    lastKnownDownloadedMb = (copied / (1024L * 1024L)).toInt()
                                    _downloadState.value = _downloadState.value.copy(
                                        progressPercent = pct,
                                        downloadedMb = lastKnownDownloadedMb,
                                        totalMb = lastKnownTotalMb
                                    )
                                }
                            }
                            if (!isActive) throw CancellationException("下载已取消")
                        }
                    }
                } finally {
                    connection.disconnect()
                }

                val actualSize = partFile.length()
                if (actualSize <= 1024L * 1024L) {
                    partFile.delete()
                    etagFile.delete()
                    throw IllegalStateException("下载文件体积异常（小于 1MB）")
                }
                if (contentLength > 0L) {
                    val expectedTotal = if (isResumed) existingBytes + contentLength else contentLength
                    if (actualSize < (expectedTotal * 0.98).toLong()) {
                        throw IllegalStateException("下载未完整结束（已下载 ${actualSize / (1024 * 1024)}MB），请重试续传")
                    }
                }
                val expectedHash = spec.expectedSha256?.trim()?.lowercase()?.takeIf { it.isNotBlank() }
                if (expectedHash != null && !computeSha256(partFile).equals(expectedHash, ignoreCase = true)) {
                    partFile.delete()
                    etagFile.delete()
                    throw IllegalStateException("模型 SHA-256 校验失败")
                }

                if (finalFile.exists()) finalFile.delete()
                if (!partFile.renameTo(finalFile)) {
                    partFile.copyTo(finalFile, overwrite = true)
                    partFile.delete()
                }
                etagFile.delete()
                refreshDownloadedModels()
                _downloadState.value = ModelDownloadState(modelId = spec.id, progressPercent = 100)
            } catch (_: CancellationException) {
                if (deletePartialOnCancel) {
                    partFile.delete()
                    etagFile.delete()
                    _downloadState.value = ModelDownloadState(error = "已取消下载")
                } else {
                    _downloadState.value = ModelDownloadState(
                        modelId = spec.id,
                        downloadedMb = lastKnownDownloadedMb,
                        totalMb = lastKnownTotalMb,
                        error = "已暂停下载（保留断点，可继续续传）"
                    )
                }
                deletePartialOnCancel = false
            } catch (e: Exception) {
                _downloadState.value = ModelDownloadState(error = (e.message ?: "模型下载失败") + "（保留断点）")
            }
        }
    }

    private fun validateInitialMagicBytes(buffer: ByteArray, read: Int, fileName: String) {
        if (read <= 0) return
        val head = String(buffer, 0, read.coerceAtMost(64), Charsets.UTF_8).trimStart().lowercase()
        if (head.startsWith("<!doc") || head.startsWith("<html") || head.startsWith("<head") || head.startsWith("<?xml")) {
            throw IllegalStateException("模型下载源返回网页错误而非模型二进制文件，请切换镜像重试")
        }
        if (fileName.endsWith(".task", ignoreCase = true) && read >= 2) {
            if (buffer[0] != 'P'.code.toByte() || buffer[1] != 'K'.code.toByte()) {
                throw IllegalStateException("下载内容不是有效的 .task 模型包格式")
            }
        }
    }

    private fun computeSha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buf)
                if (read == -1) break
                digest.update(buf, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun openConnectionWithRedirects(initialUrl: String, rangeStart: Long): HttpURLConnection {
        var currentUrl = initialUrl
        repeat(6) {
            val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000
                readTimeout = 30_000
                instanceFollowRedirects = false
                if (rangeStart > 0L) {
                    setRequestProperty("Range", "bytes=$rangeStart-")
                }
            }
            conn.connect()
            val code = conn.responseCode
            if (code in listOf(301, 302, 303, 307, 308)) {
                val location = conn.getHeaderField("Location")
                conn.disconnect()
                if (location.isNullOrBlank()) throw IllegalStateException("重定向缺少 Location")
                currentUrl = URL(URL(currentUrl), location).toString()
            } else {
                return conn
            }
        }
        throw IllegalStateException("模型下载重定向次数过多")
    }

    fun cancelDownload(deletePartial: Boolean = false) {
        deletePartialOnCancel = deletePartial
        activeJob?.cancel()
        activeJob = null
    }

    suspend fun importLocalModel(uri: Uri): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val displayName = resolveDisplayName(uri).orEmpty().trim().lowercase()
            val targetName = when {
                displayName.endsWith(".task") -> "custom-local-model.task"
                displayName.endsWith(".bin") -> "custom-local-model.bin"
                displayName.isBlank() -> "custom-local-model.task"
                else -> error("端侧离线推理仅支持 MediaPipe .task / .bin 模型，不支持 ${displayName.substringAfterLast('.', "该")} 格式")
            }
            val tempDest = File(modelsDir, "$targetName.importing")
            if (tempDest.exists()) tempDest.delete()
            try {
                context.contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(tempDest).use { output ->
                        input.copyTo(output, bufferSize = 64 * 1024)
                    }
                } ?: error("无法读取选择的模型文件")
                if (tempDest.length() <= 1024L * 1024L) {
                    error("所选模型文件体积过小（不足 1MB），请确认文件完整")
                }
                listOf("custom-local-model.task", "custom-local-model.bin", "custom-local-model.onnx")
                    .forEach { File(modelsDir, it).delete() }
                val dest = File(modelsDir, targetName)
                if (!tempDest.renameTo(dest)) {
                    tempDest.copyTo(dest, overwrite = true)
                    tempDest.delete()
                }
                refreshDownloadedModels()
                dest
            } catch (t: Throwable) {
                runCatching { tempDest.delete() }
                throw t
            }
        }
    }

    private fun resolveDisplayName(uri: Uri): String? {
        return runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) cursor.getString(idx) else null
                } else null
            }
        }.getOrNull() ?: uri.lastPathSegment
    }

    fun deleteModel(modelId: String) {
        val file = _downloadedFiles.value[modelId] ?: return
        runCatching { file.delete() }
        refreshDownloadedModels()
    }
}
