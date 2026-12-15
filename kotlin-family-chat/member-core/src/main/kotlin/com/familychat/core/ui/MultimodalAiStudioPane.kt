package com.familychat.core.ui

import android.content.Context
import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.familychat.core.ai.ModelCatalog
import com.familychat.core.data.AiCreativeAssetEntity
import java.io.File

@Composable
internal fun MultimodalAiStudioPane(
    uiState: MemberNodeUiState,
    viewModel: MemberNodeViewModel,
    context: Context
) {
    var subTab by remember { mutableIntStateOf(0) }
    var chatInput by remember { mutableStateOf("") }
    var imgPrompt by remember { mutableStateOf("月夜海边木屋，温暖灯光与治愈星空") }
    var musicPrompt by remember { mutableStateOf("温暖治愈轻快钢琴旋律，夜晚助眠陪伴") }
    var bpm by remember { mutableFloatStateOf(78f) }

    val modelFilePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.importCustomModel(uri)
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color.White)
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            listOf("私人对话", "AI 文生图", "AI 生音乐", "模型仓库 (${uiState.deviceTotalRamGb}GB)").forEachIndexed { idx, label ->
                FilterChip(selected = subTab == idx, onClick = { subTab = idx }, label = { Text(label) })
            }
        }
        HorizontalDivider(color = Hairline)

        when (subTab) {
            0 -> {
                Column(modifier = Modifier.fillMaxSize()) {
                    LazyColumn(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        contentPadding = PaddingValues(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(uiState.personalTurns, key = { it.id }) { turn ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = if (turn.isUser) Arrangement.End else Arrangement.Start
                            ) {
                                Surface(
                                    color = if (turn.isUser) Color(0xFFDCF2F1) else Color.White,
                                    border = BorderStroke(1.dp, Hairline),
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier.widthIn(max = 300.dp)
                                ) {
                                    Text(
                                        text = turn.text,
                                        modifier = Modifier.padding(11.dp),
                                        style = MaterialTheme.typography.bodyMedium
                                    )
                                }
                            }
                        }
                    }
                    Surface(color = Color.White) {
                        Column {
                            HorizontalDivider(color = Hairline)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedTextField(
                                    value = chatInput,
                                    onValueChange = { chatInput = it },
                                    placeholder = { Text("本机私人 AI 对话，全程不传云端...") },
                                    modifier = Modifier.weight(1f),
                                    singleLine = true
                                )
                                Button(
                                    onClick = {
                                        viewModel.sendPersonalAiPrompt(chatInput)
                                        chatInput = ""
                                    },
                                    enabled = !uiState.askingPersonalAi
                                ) {
                                    Text(if (uiState.askingPersonalAi) "思考中" else "提问")
                                }
                            }
                        }
                    }
                }
            }

            1 -> {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = Color.White),
                        border = BorderStroke(1.dp, Hairline),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("本地端侧海报生成（离线 Bitmap 渲染，可直接分享家庭频道）", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                            OutlinedTextField(
                                value = imgPrompt,
                                onValueChange = { imgPrompt = it },
                                label = { Text("画面描述词") },
                                modifier = Modifier.fillMaxWidth()
                            )
                            Button(
                                onClick = { viewModel.generatePersonalArtwork(imgPrompt) },
                                enabled = !uiState.generatingArtwork,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(if (uiState.generatingArtwork) "正在生成画作..." else "立即生成图片并保存本机")
                            }
                        }
                    }
                    uiState.creativeAssets.filter { it.assetType == "image" }.forEach { asset ->
                        CreativeImageCard(asset = asset)
                    }
                }
            }

            2 -> {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = Color.White),
                        border = BorderStroke(1.dp, Hairline),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("本地 AI 生音乐（多轨 WAV 离线合成）", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                            OutlinedTextField(
                                value = musicPrompt,
                                onValueChange = { musicPrompt = it },
                                label = { Text("旋律情绪 / 曲风关键词") },
                                modifier = Modifier.fillMaxWidth()
                            )
                            Text("节奏速度：${bpm.toInt()} BPM", style = MaterialTheme.typography.labelMedium)
                            Slider(value = bpm, onValueChange = { bpm = it }, valueRange = 58f..130f)
                            Button(
                                onClick = { viewModel.generatePersonalMusic(musicPrompt, bpm.toInt(), 14) },
                                enabled = !uiState.generatingMusic,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(if (uiState.generatingMusic) "正在合成音频..." else "生成 AI 原创旋律 WAV")
                            }
                        }
                    }
                    uiState.creativeAssets.filter { it.assetType == "music" }.forEach { asset ->
                        Card(
                            colors = CardDefaults.cardColors(containerColor = Color.White),
                            border = BorderStroke(1.dp, Hairline),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Default.GraphicEq, contentDescription = null, tint = BrandTeal)
                                Spacer(modifier = Modifier.width(10.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(asset.title, fontWeight = FontWeight.SemiBold)
                                    Text("${asset.modelUsed} · ${asset.durationSec}s", style = MaterialTheme.typography.labelSmall, color = MutedInk)
                                }
                                TextButton(onClick = {
                                    runCatching { playAudioBytes(context, File(asset.filePath).readBytes()) {} }
                                }) { Text("试听") }
                            }
                        }
                    }
                }
            }

            else -> {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = BrandTealSoft),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Text(
                                text = "本机内存：${uiState.deviceTotalRamGb}GB · 推荐档位：${uiState.recommendedTierLabel}",
                                fontWeight = FontWeight.Bold,
                                color = BrandTeal
                            )
                            Text(
                                text = "按手机内存下载对应的对话大模型（.task），支持从本地文件导入；文生图与音乐合成为内置轻量端侧引擎，无需额外下载大权重。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MutedInk
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            OutlinedButton(onClick = { modelFilePicker.launch(arrayOf("*/*")) }) {
                                Text("从手机本地导入对话模型 (.task / .bin)")
                            }
                        }
                    }

                    val dl = uiState.modelDownloadState
                    if (dl.downloading) {
                        Card(colors = CardDefaults.cardColors(containerColor = Color.White), border = BorderStroke(1.dp, Hairline)) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Text("正在下载模型 ${dl.modelId} (${dl.downloadedMb}MB / ${dl.totalMb}MB)")
                                Spacer(modifier = Modifier.height(6.dp))
                                LinearProgressIndicator(progress = { dl.progressPercent / 100f }, modifier = Modifier.fillMaxWidth())
                                TextButton(onClick = { viewModel.cancelAiDownload() }) { Text("暂停并保留断点") }
                            }
                        }
                    }

                    ModelCatalog.models.forEach { spec ->
                        val isDownloaded = uiState.downloadedModels.containsKey(spec.id)
                        val isLoaded = uiState.activeTextModelId == spec.id
                        Card(
                            colors = CardDefaults.cardColors(containerColor = Color.White),
                            border = BorderStroke(1.dp, Hairline),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(spec.name, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                                    Text(spec.capability.label, style = MaterialTheme.typography.labelSmall, color = MutedInk)
                                }
                                Text("${spec.paramBadge} · 约 ${spec.sizeMb}MB · 最低 ${spec.minRamGb}GB 内存", style = MaterialTheme.typography.labelSmall, color = MutedInk)
                                Text(spec.summary, style = MaterialTheme.typography.bodySmall, color = MutedInk)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    if (!isDownloaded) {
                                        Button(onClick = { viewModel.downloadAiModel(spec, useCnMirror = true) }, enabled = !dl.downloading) {
                                            Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                                            Spacer(modifier = Modifier.width(4.dp))
                                            Text("国内镜像下载")
                                        }
                                    } else {
                                        Button(onClick = { if (isLoaded) viewModel.unloadTextModel() else viewModel.loadTextModel(spec.id) }) {
                                            Text(if (isLoaded) "已启用（点此卸载）" else "加载启用")
                                        }
                                        IconButton(onClick = { viewModel.deleteModel(spec.id) }) {
                                            Icon(Icons.Default.Delete, contentDescription = "删除模型", tint = MutedInk)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CreativeImageCard(asset: AiCreativeAssetEntity) {
    val bmp = remember(asset.filePath) { BitmapFactory.decodeFile(asset.filePath) }
    Card(
        colors = CardDefaults.cardColors(containerColor = Color.White),
        border = BorderStroke(1.dp, Hairline),
        shape = RoundedCornerShape(12.dp)
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (bmp != null) {
                Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = asset.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(190.dp)
                        .clip(RoundedCornerShape(8.dp))
                )
            }
            Text(asset.prompt, style = MaterialTheme.typography.bodySmall)
            Text(asset.modelUsed, style = MaterialTheme.typography.labelSmall, color = MutedInk)
        }
    }
}
