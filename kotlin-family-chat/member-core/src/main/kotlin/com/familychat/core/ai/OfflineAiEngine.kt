package com.familychat.core.ai

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.util.Base64
import com.familychat.core.data.HearthNodeDatabase
import com.familychat.core.data.ServerConfigEntity
import com.familychat.shared.HearthProtocol
import com.google.mediapipe.tasks.genai.llminference.LlmInference
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.ByteArrayInputStream
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

@Serializable
data class FormRowItem(
    val item: String,
    val category: String,
    val amountOrValue: String,
    val dateOrOwner: String,
    val notes: String
)

data class FormExtractionResult(
    val formType: String,
    val title: String,
    val rows: List<FormRowItem>,
    val csvContent: String,
    val ocrRawText: String,
    val modelUsed: String
)

private data class OcrLineBox(
    val text: String,
    val left: Int,
    val centerY: Int,
    val height: Int
)

/**
 * Shared offline OCR (Google ML Kit Chinese with 2D layout reconstruction) +
 * local LLM inference engine (personal standalone chat, live AI anchor/danmaku replies,
 * and channel AI assistants).
 */
class OfflineAiEngine(context: Context) {
    private val appContext = context.applicationContext
    private val db by lazy { HearthNodeDatabase.getInstance(appContext) }
    private val json = Json {
        ignoreUnknownKeys = true
        prettyPrint = true
    }

    private val modelMutex = Mutex()
    private val closeScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var loadedModelPath: String? = null

    @Volatile
    private var loadedModelId: String? = null
    private var llmInference: LlmInference? = null

    private val textRecognizer by lazy {
        TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
    }

    val activeModelPath: String?
        get() = loadedModelPath

    val activeModelId: String?
        get() = loadedModelId

    suspend fun loadModel(modelFile: File, modelId: String? = null): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching<Unit> {
            modelMutex.withLock<Unit> {
                val resolvedId = modelId ?: inferModelIdFromFileName(modelFile.name)
                if (loadedModelPath == modelFile.absolutePath && llmInference != null) {
                    loadedModelId = resolvedId
                    runCatching {
                        db.configDao().setValue(ServerConfigEntity(KEY_AI_LAST_MODEL_ID, resolvedId))
                    }
                    return@withLock Unit
                }
                runCatching { llmInference?.close() }
                llmInference = null
                loadedModelPath = null
                loadedModelId = null
                val options = LlmInference.LlmInferenceOptions.builder()
                    .setModelPath(modelFile.absolutePath)
                    .setMaxTokens(2048)
                    .setPreferredBackend(LlmInference.Backend.CPU)
                    .build()
                llmInference = LlmInference.createFromOptions(appContext, options)
                loadedModelPath = modelFile.absolutePath
                loadedModelId = resolvedId
                runCatching {
                    db.configDao().setValue(ServerConfigEntity(KEY_AI_LAST_MODEL_ID, resolvedId))
                }
                Unit
            }
        }
    }

    suspend fun autoLoadSavedOrAvailableModel(): String? = withContext(Dispatchers.IO) {
        if (llmInference != null && loadedModelPath != null) {
            return@withContext loadedModelId
        }
        val configDao = db.configDao()
        val savedId = configDao.getValue(KEY_AI_LAST_MODEL_ID)
        if (savedId != null && savedId.isBlank()) {
            return@withContext null
        }

        val modelsDir = File(appContext.getExternalFilesDir(null) ?: appContext.filesDir, "offline_models")
        if (!modelsDir.exists()) return@withContext null

        val targetPair: Pair<String, File>? = if (!savedId.isNullOrBlank()) {
            findModelFileForId(modelsDir, savedId)?.let { savedId to it }
        } else {
            val preferredOrder = listOf(
                "qwen2.5-3b-int4",
                "qwen2.5-1.5b-int4",
                "gemma-3-1b-int4",
                "custom-local"
            )
            preferredOrder.firstNotNullOfOrNull { id ->
                findModelFileForId(modelsDir, id)?.let { id to it }
            }
        }

        val (resolvedId, file) = targetPair ?: return@withContext null
        val loaded = loadModel(file, resolvedId).isSuccess
        if (loaded) {
            if (savedId == null) {
                runCatching {
                    configDao.setValue(ServerConfigEntity(KEY_AI_LAST_MODEL_ID, resolvedId))
                }
            }
            resolvedId
        } else {
            null
        }
    }

    private fun findModelFileForId(modelsDir: File, modelId: String): File? {
        if (modelId == "custom-local") {
            return listOf("custom-local-model.task", "custom-local-model.bin")
                .map { File(modelsDir, it) }
                .firstOrNull { it.exists() && it.length() > 1024L * 1024L }
        }
        val spec = ModelCatalog.models.find { it.id == modelId } ?: return null
        if (spec.capability != ModelCapability.TEXT_CHAT) return null
        val target = File(modelsDir, spec.fileName)
        return target.takeIf { it.exists() && it.length() > 1024L * 1024L }
    }

    private fun inferModelIdFromFileName(fileName: String): String {
        val lower = fileName.lowercase()
        return ModelCatalog.models.find { it.fileName.equals(fileName, ignoreCase = true) }?.id
            ?: when {
                lower.contains("qwen") -> "qwen-local"
                lower.contains("gemma") -> "gemma-local"
                else -> "custom-local"
            }
    }

    suspend fun unloadModel() = withContext(Dispatchers.IO) {
        modelMutex.withLock {
            runCatching { llmInference?.close() }
            llmInference = null
            loadedModelPath = null
            loadedModelId = null
            runCatching {
                db.configDao().setValue(ServerConfigEntity(KEY_AI_LAST_MODEL_ID, ""))
            }
        }
    }

    fun close() {
        closeScope.launch {
            runCatching { unloadModel() }
            runCatching { textRecognizer.close() }
        }
    }

    /**
     * Standalone personal AI assistant (runs purely on this device for the member).
     */
    suspend fun askPersonalAi(
        prompt: String,
        systemPrompt: String = "你是成员端内置的本地私人 AI 助手。所有推理均在用户自己手机离线运行，不上传任何云端。请用清晰、自然、友好的中文回答。"
    ): String = withContext(Dispatchers.IO) {
        val clean = prompt.trim()
        if (clean.isBlank()) return@withContext "请输入你想咨询的问题或灵感提示。"
        runCatching { autoLoadSavedOrAvailableModel() }

        val modelReply = modelMutex.withLock {
            val activeLlm = llmInference ?: return@withLock null
            val formatted = formatChatPrompt(
                modelIdOrPath = loadedModelId ?: loadedModelPath.orEmpty(),
                systemPrompt = systemPrompt,
                userMessage = clean.take(1500)
            )
            runCatching { activeLlm.generateResponse(formatted) }
                .getOrNull()
                ?.let { cleanModelReply(it, "personal") }
                ?.takeIf { it.isNotBlank() }
        }
        if (modelReply != null) return@withContext modelReply

        // Smart local fallback when no LLM weights are loaded yet
        trySolveMathOrEquationLine(clean)?.let {
            return@withContext "【本地公式验算】\n$it\n\n提示：在「AI 工坊 · 模型仓库」下载并加载 Qwen2.5 或 Gemma3 对话模型后，即可进行完整自由对话与创作。"
        }
        "已在本机收到你的提问：「${clean.take(80)}」。当前尚未加载对话大模型权重，请前往「AI 工坊 -> 下载/加载对话模型」后即可开启全功能本地私人 AI 对话。"
    }

    suspend fun getChannelPrompt(channelKey: String): String {
        val key = promptConfigKey(channelKey) ?: return defaultPromptForChannel(channelKey, channelKey)
        val saved = runCatching { db.configDao().getValue(key) }.getOrNull()?.trim()
        return if (!saved.isNullOrBlank()) saved else defaultPromptForChannel(channelKey, channelKey)
    }

    suspend fun saveChannelPrompt(channelKey: String, promptText: String) {
        val key = promptConfigKey(channelKey) ?: return
        db.configDao().setValue(ServerConfigEntity(key, promptText.trim()))
    }

    suspend fun resetChannelPrompt(channelKey: String) {
        val key = promptConfigKey(channelKey) ?: return
        db.configDao().setValue(ServerConfigEntity(key, ""))
    }

    suspend fun recognizeImageOffline(imageUri: Uri): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val image = InputImage.fromFilePath(appContext, imageUri)
            processInputImage(image)
        }
    }

    suspend fun recognizeBitmapOffline(bitmap: Bitmap): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val prepared = prepareBitmapForOcr(bitmap)
            try {
                val image = InputImage.fromBitmap(prepared, 0)
                processInputImage(image)
            } finally {
                if (prepared !== bitmap) {
                    runCatching { prepared.recycle() }
                }
            }
        }
    }

    private fun prepareBitmapForOcr(source: Bitmap): Bitmap {
        val w = source.width
        val h = source.height
        val minDim = min(w, h)
        val maxDim = max(w, h)
        if (minDim in 1..959 && maxDim < 1600) {
            val scale = min(1600f / maxDim.toFloat(), 2.0f)
            val targetW = (w * scale).roundToInt().coerceAtLeast(w)
            val targetH = (h * scale).roundToInt().coerceAtLeast(h)
            if (targetW > w && targetH > h) {
                return runCatching { Bitmap.createScaledBitmap(source, targetW, targetH, true) }
                    .getOrDefault(source)
            }
        }
        return source
    }

    private fun decodeOrientedBitmap(imageBase64: String): Bitmap? {
        val bytes = runCatching { Base64.decode(imageBase64, Base64.NO_WRAP) }.getOrNull() ?: return null
        if (bytes.isEmpty()) return null
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
        val orientation = runCatching {
            ExifInterface(ByteArrayInputStream(bytes))
                .getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

        val rotationDegrees = when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90f
            ExifInterface.ORIENTATION_ROTATE_180 -> 180f
            ExifInterface.ORIENTATION_ROTATE_270 -> 270f
            else -> 0f
        }
        if (rotationDegrees == 0f) return bitmap

        val matrix = Matrix().apply { postRotate(rotationDegrees) }
        val rotated = runCatching {
            Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        }.getOrNull()
        return if (rotated != null && rotated !== bitmap) {
            runCatching { bitmap.recycle() }
            rotated
        } else {
            bitmap
        }
    }

    private suspend fun processInputImage(image: InputImage): String {
        val visionText = suspendCancellableCoroutine<Text> { cont ->
            textRecognizer.process(image)
                .addOnSuccessListener { result -> cont.resume(result) }
                .addOnFailureListener { exc -> cont.resumeWithException(exc) }
        }
        return formatVisionTextWithLayout(visionText)
    }

    private fun formatVisionTextWithLayout(visionText: Text): String {
        val boxes = mutableListOf<OcrLineBox>()
        for (block in visionText.textBlocks) {
            for (line in block.lines) {
                val clean = line.text.trim()
                val rect = line.boundingBox
                if (clean.isNotEmpty() && rect != null) {
                    boxes += OcrLineBox(
                        text = clean,
                        left = rect.left,
                        centerY = rect.centerY(),
                        height = rect.height().coerceAtLeast(12)
                    )
                }
            }
        }
        if (boxes.size <= 1) {
            return visionText.text.trim()
        }

        val sortedHeights = boxes.map { it.height }.sorted()
        val medianHeight = sortedHeights[sortedHeights.size / 2].toFloat().coerceAtLeast(14f)
        val rowTolerance = (medianHeight * 0.58f).coerceAtLeast(10f)

        val sortedByY = boxes.sortedBy { it.centerY }
        val rows = mutableListOf<MutableList<OcrLineBox>>()
        var currentRow = mutableListOf(sortedByY.first())
        var currentAvgY = sortedByY.first().centerY.toFloat()

        for (idx in 1 until sortedByY.size) {
            val item = sortedByY[idx]
            if (abs(item.centerY - currentAvgY) <= rowTolerance) {
                currentRow += item
                currentAvgY = currentRow.map { it.centerY }.average().toFloat()
            } else {
                rows += currentRow
                currentRow = mutableListOf(item)
                currentAvgY = item.centerY.toFloat()
            }
        }
        rows += currentRow

        return rows.joinToString("\n") { row ->
            val ordered = row.sortedBy { it.left }
            if (ordered.size == 1) {
                ordered.first().text
            } else {
                val sb = StringBuilder()
                for (i in ordered.indices) {
                    if (i > 0) {
                        val prev = ordered[i - 1]
                        val curr = ordered[i]
                        val avgCharWidth = (medianHeight * 0.72f)
                        val estPrevRight = prev.left + (prev.text.length * avgCharWidth)
                        val gap = curr.left - estPrevRight
                        if (gap > medianHeight * 0.9f) {
                            sb.append(" | ")
                        } else {
                            sb.append(" ")
                        }
                    }
                    sb.append(ordered[i].text)
                }
                sb.toString().trim()
            }
        }
    }

    suspend fun processChannelMessage(
        channelKey: String,
        channelName: String,
        captionOrText: String,
        imageBase64: String?,
        recentContext: List<String> = emptyList()
    ): String? = withContext(Dispatchers.IO) {
        runCatching { autoLoadSavedOrAvailableModel() }

        val cleanText = captionOrText.trim()
        var ocrText = ""
        if (!imageBase64.isNullOrBlank()) {
            val bitmap = decodeOrientedBitmap(imageBase64)
            if (bitmap != null) {
                ocrText = recognizeBitmapOffline(bitmap).getOrDefault("").trim()
                runCatching { bitmap.recycle() }
            }
        }

        val combinedSource = buildString {
            if (recentContext.isNotEmpty()) {
                appendLine("【近期对话上下文（供指代追问参考）】")
                recentContext.takeLast(4).forEach { ctx ->
                    appendLine(ctx.take(220))
                }
                appendLine()
            }
            if (ocrText.isNotBlank()) {
                appendLine("【图片 OCR 识别内容（已按行保留排版）】")
                appendLine(ocrText)
            }
            if (cleanText.isNotBlank()) {
                if (isNotEmpty()) appendLine()
                appendLine("【成员文字输入】")
                appendLine(cleanText)
            }
        }.trim()

        if (ocrText.isBlank() && cleanText.isBlank()) {
            return@withContext when (channelKey) {
                HearthProtocol.CHANNEL_KEY_HOMEWORK ->
                    "已收到作业图片，但未识别到清晰文字或数字。建议将作业拍正拍亮、放大单题后再试，或直接把题目打字发出来。"
                HearthProtocol.CHANNEL_KEY_TABLE ->
                    "已收到图片，但未识别到可整理的表格文字或数字。建议拍清晰正视图或直接粘贴文本，我将自动整理成规范表格。"
                else -> null
            }
        }

        val customSystemPrompt = getChannelPrompt(channelKey).ifBlank {
            defaultPromptForChannel(channelKey, channelName)
        }

        val activeResponse = modelMutex.withLock {
            val activeLlm = llmInference ?: return@withLock null
            val userPayload = buildChannelUserPayload(channelKey, combinedSource)
            val formattedPrompt = formatChatPrompt(
                modelIdOrPath = loadedModelId ?: loadedModelPath.orEmpty(),
                systemPrompt = customSystemPrompt,
                userMessage = userPayload
            )
            runCatching { activeLlm.generateResponse(formattedPrompt) }
                .getOrNull()
                ?.let { cleanModelReply(it, channelKey) }
                ?.takeIf { it.isNotBlank() }
        }

        if (activeResponse != null) {
            return@withContext activeResponse
        }

        val rawBody = when {
            ocrText.isNotBlank() && cleanText.isNotBlank() -> "$ocrText\n$cleanText"
            ocrText.isNotBlank() -> ocrText
            else -> cleanText
        }

        return@withContext when (channelKey) {
            HearthProtocol.CHANNEL_KEY_HOMEWORK ->
                buildOfflineHomeworkTutoring(rawBody, hasImage = !imageBase64.isNullOrBlank(), ocrText = ocrText)
            HearthProtocol.CHANNEL_KEY_TABLE ->
                buildOfflineMarkdownTable(rawBody, hasImage = !imageBase64.isNullOrBlank())
            HearthProtocol.CHANNEL_KEY_TASKS ->
                buildOfflineTaskChecklist(rawBody)
            else -> buildString {
                appendLine("【AI 助手整理】")
                if (ocrText.isNotBlank()) {
                    appendLine("已识别图片文字：")
                    appendLine(ocrText)
                } else {
                    appendLine("已收到内容：${cleanText.take(280)}")
                }
                append("提示：当前未加载本地大模型。在「AI 工坊」下载并加载 Qwen2.5 中文模型后，即可进行深度语义解答。")
            }
        }
    }

    private fun buildChannelUserPayload(channelKey: String, combinedSource: String): String {
        val clipped = combinedSource.take(1500)
        return when (channelKey) {
            HearthProtocol.CHANNEL_KEY_TABLE -> buildString {
                appendLine("示例格式参考：")
                appendLine("输入：买苹果 15元 爸爸，交电费 120元")
                appendLine("输出：")
                appendLine("| 项目 | 分类 | 金额(元) | 经手人 |")
                appendLine("| --- | --- | --- | --- |")
                appendLine("| 买苹果 | 食材水果 | 15.00 | 爸爸 |")
                appendLine("| 交电费 | 家庭缴费 | 120.00 | - |")
                appendLine("共 2 条记录，合计 ¥135.00。")
                appendLine()
                appendLine("现在请严格按上述标准 Markdown 表格直接整理下面内容（不要用 ``` 代码块包裹）：")
                append(clipped)
            }
            HearthProtocol.CHANNEL_KEY_HOMEWORK -> buildString {
                appendLine("请认真解答并辅导下面这道/这些作业题（如果有算式请算出准确答案，如果有错题请指出错因）：")
                append(clipped)
            }
            else -> clipped
        }
    }

    private fun formatChatPrompt(
        modelIdOrPath: String,
        systemPrompt: String,
        userMessage: String
    ): String {
        val lower = modelIdOrPath.lowercase()
        return when {
            lower.contains("qwen") -> buildString {
                append("<|im_start|>system\n")
                append(systemPrompt.trim())
                append("\n<|im_end|>\n<|im_start|>user\n")
                append(userMessage.trim())
                append("\n<|im_end|>\n<|im_start|>assistant\n")
            }
            lower.contains("gemma") -> buildString {
                append("<start_of_turn>user\n")
                append(systemPrompt.trim())
                append("\n\n")
                append(userMessage.trim())
                append("<end_of_turn>\n<start_of_turn>model\n")
            }
            else -> buildString {
                appendLine("【指令要求】")
                appendLine(systemPrompt.trim())
                appendLine()
                appendLine("【用户输入】")
                appendLine(userMessage.trim())
                appendLine()
                append("【助手回复】")
            }
        }
    }

    private fun cleanModelReply(raw: String, channelKey: String): String {
        var cleaned = raw
            .replace("<|im_end|>", "")
            .replace("<|endoftext|>", "")
            .replace("<end_of_turn>", "")
            .replace("<eos>", "")
            .trim()
        if (channelKey == HearthProtocol.CHANNEL_KEY_TABLE || cleaned.contains("```")) {
            cleaned = cleaned.replace(Regex("```(?:markdown|md|table|csv)?\\s*\\n?", RegexOption.IGNORE_CASE), "")
                .replace("```", "")
                .trim()
        }
        return cleaned
    }

    private fun buildOfflineHomeworkTutoring(
        content: String,
        hasImage: Boolean,
        ocrText: String
    ): String {
        val rawLines = content.lines().map { it.trim() }.filter { it.isNotBlank() }
        val questionReports = mutableListOf<String>()
        rawLines.forEachIndexed { idx, line ->
            val solved = trySolveMathOrEquationLine(line)
            if (solved != null) {
                val label = if (rawLines.size > 1) "第 ${idx + 1} 题" else "题目"
                questionReports += "**$label**：`$line`\n$solved"
            }
        }
        if (questionReports.isNotEmpty()) {
            return buildString {
                appendLine("【作业核对与分步解答】")
                questionReports.forEachIndexed { i, block ->
                    if (i > 0) appendLine()
                    appendLine(block)
                }
                appendLine()
                append("【辅导小贴士】计算后记得把得数代回原式验算一遍，重点核对运算顺序、进位退位与单位名称。")
            }.trim()
        }

        val preview = rawLines.take(6).joinToString("\n")
        val normalized = normalizeMathText(content)
        val numbers = Regex("\\d+(?:\\.\\d+)?").findAll(normalized).map { it.value }.toList()
        val isWordProblem = numbers.size >= 2 && Regex("[共一共多少剩还倍每平均各买花元角分米厘米千克]").containsMatchIn(content)
        val isEnglish = Regex("[a-zA-Z]{3,}").containsMatchIn(content) && !content.contains("http", ignoreCase = true)

        return buildString {
            appendLine("【题目识别】")
            if (hasImage && ocrText.isNotBlank()) {
                appendLine("已识别照片内容（若与原题有出入，建议补充打字发题）：")
            }
            appendLine(preview.ifBlank { content.take(240) })
            appendLine()
            appendLine("【思路拆解与辅导步骤】")
            when {
                isWordProblem -> {
                    appendLine("1. **提取到的关键数据**：${numbers.take(6).joinToString("、")}")
                    val opHint = buildString {
                        if (Regex("一共|合起来|总数|比.*多|增加").containsMatchIn(content)) append("出现“一共/合计/比…多”通常考虑**加法**；")
                        if (Regex("还剩|少多少|差|找回|比.*少").containsMatchIn(content)) append("出现“还剩/找回/比…少”通常考虑**减法**；")
                        if (Regex("每.*有|倍|一共.*元").containsMatchIn(content)) append("看到“每份数×份数”或“几倍”通常考虑**乘法**；")
                        if (Regex("平均|分成|每个多少|能买几").containsMatchIn(content)) append("看到“平均分/每个多少”通常考虑**除法**。")
                    }.ifBlank { "先分清已知条件和要求的问题，再对照四则关系列式。" }
                    appendLine("2. **数量关系分析**：$opHint")
                    appendLine("3. **书写检查**：先写完整算式和单位，再写“答：……”并代回原题检查数值是否合理。")
                }
                isEnglish -> {
                    val words = Regex("[a-zA-Z]{2,}").findAll(content).map { it.value }.distinct().take(6).toList()
                    appendLine("1. **核心词提取**：${words.joinToString(" / ")}")
                    appendLine("2. **解题切入**：先划出主语和谓语动词，确认时间词决定时态（现在/过去/将来），再检查单复数与固定搭配。")
                    appendLine("3. **大声朗读核对**：把选填后的完整句子读一遍，看语序和搭配是否通顺。")
                }
                else -> {
                    appendLine("1. **审题定位**：让孩子先用笔圈出题干里的关键限制词（如“不正确”、“至少”、“按顺序”等）。")
                    appendLine("2. **分段作答**：长题干先拆成“背景信息 + 具体问题”两部分，避免漏答第二问。")
                    appendLine("3. **对照复核**：写完后逐字核对错别字、标点或步骤完整性。")
                }
            }
            appendLine()
            append("提示：当前处于轻量离线规则模式，如需全自动应用题/阅读理解辅导，请在「AI 工坊」下载并启用 Qwen2.5 模型。")
        }
    }

    private fun normalizeMathText(raw: String): String {
        val sb = StringBuilder(raw.length)
        for (ch in raw) {
            when (ch) {
                in '０'..'９' -> sb.append(('0'.code + (ch.code - '０'.code)).toChar())
                '＋' -> sb.append('+')
                '－', '—', '–' -> sb.append('-')
                '×', '✕', '✖', '＊', '·' -> sb.append('*')
                '÷', '／' -> sb.append('/')
                '＝' -> sb.append('=')
                '（' -> sb.append('(')
                '）' -> sb.append(')')
                '．' -> sb.append('.')
                '？' -> sb.append('?')
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    private fun trySolveMathOrEquationLine(rawLine: String): String? {
        val norm = normalizeMathText(rawLine)
            .replace(Regex("^\\s*(?:\\d+[.、)）]|[(（]\\d+[)）]|[①-⑩])\\s*"), "")
            .trim()
        if (norm.isBlank()) return null
        if (norm.contains('=') && Regex("[a-zA-Z]").containsMatchIn(norm)) {
            solveSimpleLinearEquation(norm)?.let { return it }
        }
        val eqIdx = norm.indexOf('=')
        if (eqIdx > 0) {
            val lhs = norm.substring(0, eqIdx).trim()
            val rhsRaw = norm.substring(eqIdx + 1).replace(Regex("[?_＿\\s]+"), "").trim()
            val lhsVal = evaluateArithmetic(lhs)
            if (lhsVal != null) {
                val formatted = formatNumber(lhsVal)
                if (rhsRaw.isEmpty()) {
                    return "1. **计算过程**：`$lhs` 按先乘除后加减（有括号先算括号内）计算。\n2. **正确答案**：**$formatted**"
                }
                val studentVal = rhsRaw.toDoubleOrNull()
                if (studentVal != null) {
                    return if (abs(studentVal - lhsVal) < 1e-4) {
                        "✅ **作答正确**：`$lhs = $formatted`，答案一致！"
                    } else {
                        val diff = formatNumber(abs(studentVal - lhsVal))
                        "❌ **核对有误**：填了 **$rhsRaw**，正确答案应为 **$formatted**（相差 $diff）。"
                    }
                }
            }
        }
        val candidate = norm.removeSuffix("?").trim()
        if (Regex("[+\\-*/]").containsMatchIn(candidate) && Regex("\\d").containsMatchIn(candidate)) {
            val value = evaluateArithmetic(candidate)
            if (value != null) {
                return "1. **运算顺序**：先算括号内，再算乘除，最后算加减。\n2. **计算结果**：`$candidate =` **${formatNumber(value)}**"
            }
        }
        return null
    }

    private fun solveSimpleLinearEquation(eq: String): String? {
        val parts = eq.split('=')
        if (parts.size != 2) return null
        val lhs = parts[0].replace(" ", "")
        val rhs = parts[1].replace(" ", "").toDoubleOrNull() ?: return null
        val varMatch = Regex("([a-zA-Z])").find(lhs) ?: return null
        val varChar = varMatch.groupValues[1]
        val cleaned = lhs.replace("*", "")
        val linearRegex = Regex("^([+-]?\\d*(?:\\.\\d+)?)$varChar([+-]\\d+(?:\\.\\d+)?)?$")
        val m = linearRegex.matchEntire(cleaned) ?: return null
        val aStr = m.groupValues[1]
        val a = when (aStr) {
            "", "+" -> 1.0
            "-" -> -1.0
            else -> aStr.toDoubleOrNull() ?: return null
        }
        if (abs(a) < 1e-9) return null
        val bStr = m.groupValues[2]
        val b = if (bStr.isBlank()) 0.0 else (bStr.toDoubleOrNull() ?: return null)
        val xVal = (rhs - b) / a
        val xFmt = formatNumber(xVal)
        return "1. **移项求解**：`$varChar =` **$xFmt**。"
    }

    private fun evaluateArithmetic(exprRaw: String): Double? {
        val expr = exprRaw.replace(" ", "")
        if (expr.isEmpty() || !expr.all { it in "0123456789.+-*/()%" }) return null
        return ArithmeticParser(expr).parse()
    }

    private class ArithmeticParser(private val expr: String) {
        private var pos = 0

        fun parse(): Double? {
            val value = parseExpression() ?: return null
            return if (pos == expr.length && value.isFinite()) value else null
        }

        private fun peek(): Char? = expr.getOrNull(pos)

        private fun parseExpression(): Double? {
            var left = parseTerm() ?: return null
            while (true) {
                when (peek()) {
                    '+' -> { pos++; left += parseTerm() ?: return null }
                    '-' -> { pos++; left -= parseTerm() ?: return null }
                    else -> return left
                }
            }
        }

        private fun parseTerm(): Double? {
            var left = parseFactor() ?: return null
            while (true) {
                when (peek()) {
                    '*' -> { pos++; left *= parseFactor() ?: return null }
                    '/' -> {
                        pos++
                        val divisor = parseFactor() ?: return null
                        if (abs(divisor) < 1e-9) return null
                        left /= divisor
                    }
                    else -> return left
                }
            }
        }

        private fun parseFactor(): Double? {
            val ch = peek() ?: return null
            if (ch == '+') { pos++; return parseFactor() }
            if (ch == '-') { pos++; return -(parseFactor() ?: return null) }
            if (ch == '(') {
                pos++
                val inner = parseExpression() ?: return null
                if (peek() != ')') return null
                pos++
                if (peek() == '%') { pos++; return inner / 100.0 }
                return inner
            }
            val start = pos
            while (peek()?.let { it.isDigit() || it == '.' } == true) pos++
            if (pos == start) return null
            var num = expr.substring(start, pos).toDoubleOrNull() ?: return null
            if (peek() == '%') { pos++; num /= 100.0 }
            return num
        }
    }

    private fun formatNumber(value: Double): String {
        val rounded = value.roundToInt().toDouble()
        return if (abs(value - rounded) < 1e-6) {
            rounded.toLong().toString()
        } else {
            "%.4f".format(value).trimEnd('0').trimEnd('.')
        }
    }

    private fun buildOfflineMarkdownTable(rawBody: String, hasImage: Boolean): String {
        val lines = rawBody.lines().map { it.trim() }.filter { it.isNotBlank() }
        if (lines.isEmpty()) return "未检测到可整理的数据内容。"

        val splitRows = lines.mapNotNull { line ->
            if (Regex("^\\|?[\\s:\\-|]+\\|?$").matches(line) && line.contains('-')) return@mapNotNull null
            val cells = when {
                line.contains('|') -> line.trim().removePrefix("|").removeSuffix("|").split('|').map { it.trim() }
                line.contains('\t') -> line.split('\t').map { it.trim() }
                Regex("\\s{2,}|,|，").containsMatchIn(line) -> {
                    val bySpace = line.split(Regex("\\s{2,}")).map { it.trim() }.filter { it.isNotEmpty() }
                    if (bySpace.size >= 2) bySpace else line.split(Regex("[,，]")).map { it.trim() }.filter { it.isNotEmpty() }
                }
                else -> emptyList()
            }.filter { it.isNotEmpty() }
            cells.takeIf { it.size >= 2 }
        }

        if (splitRows.size >= max(2, lines.size / 2)) {
            val colCount = splitRows.maxOf { it.size }.coerceIn(2, 8)
            val firstRow = splitRows.first()
            val firstRowLooksLikeHeader = firstRow.none { cell ->
                Regex("^(?:¥|￥)?\\d+(?:\\.\\d+)?(?:元|块|斤|个|分)?$").matches(cell)
            } && splitRows.size >= 2
            val headers = if (firstRowLooksLikeHeader) {
                List(colCount) { idx -> firstRow.getOrNull(idx)?.ifBlank { "列${idx + 1}" } ?: "列${idx + 1}" }
            } else {
                List(colCount) { idx -> inferColumnHeader(splitRows.mapNotNull { it.getOrNull(idx) }, idx) }
            }
            val dataRows = (if (firstRowLooksLikeHeader) splitRows.drop(1) else splitRows).map { r ->
                List(colCount) { idx -> r.getOrNull(idx)?.ifBlank { "-" } ?: "-" }
            }
            return renderMarkdownTableWithSummary(headers, dataRows, hasImage)
        }

        val extracted = heuristicExtract(rawBody, "BILL")
        val headers = listOf("序号", "项目内容", "分类", "金额/数值", "日期/对象")
        val rows = extracted.mapIndexed { idx, r ->
            listOf("${idx + 1}", r.item, r.category, r.amountOrValue, r.dateOrOwner)
        }
        return renderMarkdownTableWithSummary(headers, rows, hasImage)
    }

    private fun inferColumnHeader(samples: List<String>, colIdx: Int): String {
        val joined = samples.joinToString(" ")
        return when {
            samples.all { Regex("^\\d{1,3}$").matches(it) } && colIdx == 0 -> "序号"
            Regex("¥|￥|\\d+\\.\\d+|元|块").containsMatchIn(joined) -> "金额/数值"
            Regex("\\d{4}[-/.]\\d{1,2}|\\d{1,2}月\\d{1,2}|周[一二三四五六日天]|今天|明天").containsMatchIn(joined) -> "日期/时间"
            colIdx == 0 -> "项目"
            else -> "列${colIdx + 1}"
        }
    }

    private fun renderMarkdownTableWithSummary(
        headers: List<String>,
        rows: List<List<String>>,
        hasImage: Boolean
    ): String {
        val amountVals = mutableListOf<Double>()
        rows.forEach { row ->
            row.forEach { cell ->
                val m = Regex("^(?:¥|￥)?\\s*(\\d+(?:\\.\\d{1,2})?)\\s*(?:元|块)?$").matchEntire(cell.trim())
                if (m != null) {
                    m.groupValues[1].toDoubleOrNull()?.let { amountVals += it }
                }
            }
        }
        return buildString {
            appendLine(if (hasImage) "已从图片中提取并整理为规范表格：" else "已为您整理为结构化表格：")
            appendLine()
            appendLine("| ${headers.joinToString(" | ") { it.replace("|", "/") }} |")
            appendLine("| ${headers.joinToString(" | ") { "---" }} |")
            rows.forEach { r ->
                appendLine("| ${r.joinToString(" | ") { it.replace("|", "/").ifBlank { "-" } }} |")
            }
            appendLine()
            if (amountVals.isNotEmpty()) {
                append("共整理 ${rows.size} 行记录，合计：¥${"%.2f".format(amountVals.sum())}。")
            } else {
                append("共整理 ${rows.size} 行记录。")
            }
        }
    }

    private fun buildOfflineTaskChecklist(rawBody: String): String {
        val lines = rawBody.lines().map { it.trim() }.filter { it.isNotBlank() }
        return buildString {
            appendLine("【家庭任务清单】")
            lines.forEachIndexed { idx, line ->
                appendLine("${idx + 1}. [ ] $line")
            }
        }.trim()
    }

    suspend fun extractStructuredForm(
        rawInputText: String,
        formTypeHint: String,
        modelDisplayName: String
    ): FormExtractionResult = withContext(Dispatchers.IO) {
        runCatching { autoLoadSavedOrAvailableModel() }
        var usedModel = false
        val parsedRows = modelMutex.withLock {
            val activeLlm = llmInference
            if (activeLlm != null) {
                usedModel = true
                val sysPrompt = "请把输入内容整理为纯 JSON 数组，每个对象包含 item, category, amountOrValue, dateOrOwner, notes。"
                val formatted = formatChatPrompt(
                    modelIdOrPath = loadedModelId ?: loadedModelPath.orEmpty(),
                    systemPrompt = sysPrompt,
                    userMessage = rawInputText.take(1500)
                )
                val rawResponse = runCatching { activeLlm.generateResponse(formatted) }.getOrNull()
                parseJsonRows(rawResponse) ?: heuristicExtract(rawInputText, formTypeHint)
            } else {
                heuristicExtract(rawInputText, formTypeHint)
            }
        }

        val title = when (formTypeHint) {
            "BILL" -> "家庭账单支出明细表"
            "TODO" -> "家庭采购与待办表单"
            else -> "家庭聊天事项整理表"
        }

        FormExtractionResult(
            formType = formTypeHint,
            title = title,
            rows = parsedRows,
            csvContent = toCsv(parsedRows),
            ocrRawText = rawInputText,
            modelUsed = if (usedModel) modelDisplayName else "离线 OCR + 本地规则解析"
        )
    }

    fun rowsToJson(rows: List<FormRowItem>): String = json.encodeToString(rows)

    private fun parseJsonRows(raw: String?): List<FormRowItem>? {
        if (raw.isNullOrBlank()) return null
        val start = raw.indexOf('[')
        val end = raw.lastIndexOf(']')
        if (start < 0 || end <= start) return null
        val slice = raw.substring(start, end + 1)
        return runCatching { json.decodeFromString<List<FormRowItem>>(slice) }
            .getOrNull()
            ?.takeIf { it.isNotEmpty() }
    }

    private fun heuristicExtract(text: String, formTypeHint: String): List<FormRowItem> {
        val amountRegex = Regex("(?:(?:¥|￥|RMB|\\$)\\s*(\\d+(?:\\.\\d{1,2})?)|(\\d+(?:\\.\\d{1,2})?)\\s*(?:元|块))")
        val dateRegex = Regex("(\\d{4}[-/.]\\d{1,2}[-/.]\\d{1,2}|\\d{1,2}月\\d{1,2}日?|今天|明天|今晚|周[一二三四五六日天])")
        val lines = text.lines().map { it.trim() }.filter { it.isNotBlank() }
        val rows = lines.mapNotNull { line ->
            val amountMatch = amountRegex.find(line)
            val dateMatch = dateRegex.find(line)
            if (formTypeHint == "BILL" && amountMatch == null && line.length < 3) return@mapNotNull null
            val capturedAmount = amountMatch?.let { m -> m.groupValues[1].ifBlank { m.groupValues[2] } }?.takeIf { it.isNotBlank() }
            val amountText = capturedAmount?.let { "¥$it" } ?: "-"
            val itemText = if (amountMatch != null) {
                line.removeRange(amountMatch.range).replace(Regex("[:：]\\s*$"), "").trim().ifBlank { line }
            } else line
            FormRowItem(
                item = itemText.take(36),
                category = if (formTypeHint == "BILL") "日常消费" else "家庭事项",
                amountOrValue = amountText,
                dateOrOwner = dateMatch?.value ?: "待确认",
                notes = "离线识别"
            )
        }
        return rows.ifEmpty {
            listOf(FormRowItem(text.take(36).ifBlank { "空记录" }, "待归档", "-", "今天", "已保存原始文本"))
        }
    }

    private fun toCsv(rows: List<FormRowItem>): String {
        val header = "项目/商户,分类,金额/数值,日期/负责人,备注"
        val body = rows.joinToString("\n") { r ->
            listOf(r.item, r.category, r.amountOrValue, r.dateOrOwner, r.notes)
                .joinToString(",") { cell -> "\"${cell.replace("\"", "\"\"")}\"" }
        }
        return "$header\n$body"
    }

    companion object {
        const val KEY_AI_LAST_MODEL_ID = "ai_last_loaded_model_id"
        const val KEY_PROMPT_HOMEWORK = "ai_prompt_homework"
        const val KEY_PROMPT_TABLE = "ai_prompt_table"
        const val KEY_PROMPT_TASKS = "ai_prompt_tasks"

        fun promptConfigKey(channelKey: String): String? = when (channelKey) {
            HearthProtocol.CHANNEL_KEY_HOMEWORK -> KEY_PROMPT_HOMEWORK
            HearthProtocol.CHANNEL_KEY_TABLE -> KEY_PROMPT_TABLE
            HearthProtocol.CHANNEL_KEY_TASKS -> KEY_PROMPT_TASKS
            else -> null
        }

        fun defaultPromptForChannel(channelKey: String, channelName: String): String = when (channelKey) {
            HearthProtocol.CHANNEL_KEY_HOMEWORK -> "你是一位耐心严谨的作业辅导老师，先准确算出答案再分步用大白话讲解。"
            HearthProtocol.CHANNEL_KEY_TABLE -> "你是表格整理助手，直接输出标准 Markdown 表格（不要用 ``` 代码块包裹）。"
            HearthProtocol.CHANNEL_KEY_TASKS -> "你是家庭待办整理助手，将内容拆解为清晰的任务清单。"
            else -> "你是「$channelName」频道的私密智能助手，用简洁友好的中文回复。"
        }

        @Volatile
        private var INSTANCE: OfflineAiEngine? = null

        fun getInstance(context: Context): OfflineAiEngine {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: OfflineAiEngine(context.applicationContext).also { INSTANCE = it }
            }
        }
    }
}
