package com.familychat.core.ui

import android.net.Uri
import com.familychat.core.ai.AiCreativeEngine
import com.familychat.core.ai.ModelDownloadManager
import com.familychat.core.ai.OfflineAiEngine
import com.familychat.core.ai.OfflineModelSpec
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID

internal class MemberAiDelegate(
    private val scope: CoroutineScope,
    private val aiEngine: OfflineAiEngine,
    private val creativeEngine: AiCreativeEngine,
    private val downloadManager: ModelDownloadManager,
    private val uiState: MutableStateFlow<MemberNodeUiState>
) {
    fun sendPersonalAiPrompt(prompt: String) {
        val clean = prompt.trim()
        if (clean.isBlank() || uiState.value.askingPersonalAi) return
        val userTurn = PersonalAiTurn(UUID.randomUUID().toString(), true, clean, System.currentTimeMillis())
        uiState.update { it.copy(personalTurns = it.personalTurns + userTurn, askingPersonalAi = true) }
        scope.launch {
            val reply = aiEngine.askPersonalAi(clean)
            val botTurn = PersonalAiTurn(UUID.randomUUID().toString(), false, reply, System.currentTimeMillis())
            uiState.update { it.copy(personalTurns = it.personalTurns + botTurn, askingPersonalAi = false) }
        }
    }

    fun generatePersonalArtwork(prompt: String) {
        if (uiState.value.generatingArtwork) return
        scope.launch {
            uiState.update { it.copy(generatingArtwork = true, error = null) }
            creativeEngine.generateArtwork(prompt, uiState.value.downloadedModels).onSuccess { asset ->
                uiState.update {
                    it.copy(generatingArtwork = false, notice = "已在本机生成图片「${asset.title}」")
                }
            }.onFailure { err ->
                uiState.update { it.copy(generatingArtwork = false, error = err.message ?: "生成图片失败") }
            }
        }
    }

    fun generatePersonalMusic(prompt: String, bpm: Int = 78, durationSec: Int = 14) {
        if (uiState.value.generatingMusic) return
        scope.launch {
            uiState.update { it.copy(generatingMusic = true, error = null) }
            creativeEngine.generateMusicTrack(prompt, bpm, durationSec, uiState.value.downloadedModels).onSuccess { asset ->
                uiState.update {
                    it.copy(generatingMusic = false, notice = "已在本机合成 AI 音频「${asset.title}」(${asset.durationSec}秒)")
                }
            }.onFailure { err ->
                uiState.update { it.copy(generatingMusic = false, error = err.message ?: "生成音乐失败") }
            }
        }
    }

    fun downloadAiModel(spec: OfflineModelSpec, useCnMirror: Boolean = true) {
        downloadManager.startDownload(spec, useCnMirror = useCnMirror)
    }

    fun cancelAiDownload() {
        downloadManager.cancelDownload(deletePartial = false)
    }

    fun loadTextModel(modelId: String) {
        val file = uiState.value.downloadedModels[modelId] ?: return
        scope.launch {
            uiState.update { it.copy(loading = true, error = null) }
            aiEngine.loadModel(file, modelId).onSuccess {
                uiState.update { it.copy(loading = false, activeTextModelId = modelId, notice = "已加载本地大模型：$modelId") }
            }.onFailure { err ->
                uiState.update { it.copy(loading = false, error = err.message ?: "加载模型失败") }
            }
        }
    }

    fun unloadTextModel() {
        scope.launch {
            aiEngine.unloadModel()
            uiState.update { it.copy(activeTextModelId = null, notice = "已卸载本地对话模型释放内存") }
        }
    }

    fun importCustomModel(uri: Uri) {
        scope.launch {
            downloadManager.importLocalModel(uri).onSuccess { file ->
                uiState.update { it.copy(notice = "已导入本地模型：${file.name}") }
            }.onFailure { err ->
                uiState.update { it.copy(error = err.message ?: "导入模型失败") }
            }
        }
    }

    fun deleteModel(modelId: String) {
        downloadManager.deleteModel(modelId)
    }
}
