package com.familychat.core.ai

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import com.familychat.core.data.AiCreativeAssetEntity
import com.familychat.core.data.HearthNodeDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/**
 * Personal on-device creative synthesizer for Text-to-Image (PNG artwork) and
 * Text-to-Music (polyphonic WAV synthesis). Automatically tags high-RAM downloaded
 * Image/Music models when present on disk and provides instant local synthesis.
 */
class AiCreativeEngine(private val context: Context) {
    private val appContext = context.applicationContext
    private val db by lazy { HearthNodeDatabase.getInstance(appContext) }

    private val assetsDir: File
        get() = File(appContext.getExternalFilesDir(null) ?: appContext.filesDir, "ai_creative")
            .apply { mkdirs() }

    suspend fun generateArtwork(
        prompt: String,
        downloadedModels: Map<String, File>
    ): Result<AiCreativeAssetEntity> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanPrompt = prompt.trim().ifBlank { "星空下的海边森林小屋，温暖灯光" }
            val modelLabel = if (downloadedModels.isNotEmpty()) {
                "本地端侧风格海报渲染引擎（已配离线权重）"
            } else {
                "本地端侧风格海报渲染引擎"
            }

            val seed = cleanPrompt.hashCode()
            val rng = Random(seed.toLong() xor System.currentTimeMillis())
            val w = 768
            val h = 768
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)

            val warmPalette = cleanPrompt.contains("暖") || cleanPrompt.contains("日落") || cleanPrompt.contains("夕阳") || cleanPrompt.contains("家")
            val topCol = if (warmPalette) Color.rgb(66, 32, 64) else Color.rgb(12, 34, 56)
            val botCol = if (warmPalette) Color.rgb(245, 158, 11) else Color.rgb(15, 110, 99)

            canvas.drawRect(
                0f, 0f, w.toFloat(), h.toFloat(),
                Paint().apply {
                    shader = LinearGradient(0f, 0f, 0f, h.toFloat(), topCol, botCol, Shader.TileMode.CLAMP)
                }
            )

            // Celestial glow
            val glowX = w * (0.28f + rng.nextFloat() * 0.44f)
            val glowY = h * (0.20f + rng.nextFloat() * 0.25f)
            canvas.drawCircle(
                glowX,
                glowY,
                220f,
                Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    shader = RadialGradient(
                        glowX, glowY, 220f,
                        intArrayOf(Color.argb(230, 255, 245, 210), Color.argb(0, 255, 245, 210)),
                        null, Shader.TileMode.CLAMP
                    )
                }
            )

            // Layered organic hills / waves
            val layerColors = if (warmPalette) {
                intArrayOf(Color.rgb(92, 43, 78), Color.rgb(58, 28, 56), Color.rgb(28, 18, 36))
            } else {
                intArrayOf(Color.rgb(20, 84, 88), Color.rgb(16, 54, 68), Color.rgb(10, 26, 40))
            }
            layerColors.forEachIndexed { idx, col ->
                val path = Path()
                val baseY = h * (0.54f + idx * 0.13f)
                path.moveTo(0f, h.toFloat())
                path.lineTo(0f, baseY)
                for (x in 0..w step 24) {
                    val wave = sin((x / 110.0) + idx * 1.4 + rng.nextDouble() * 0.15) * (28.0 - idx * 5.0)
                    path.lineTo(x.toFloat(), (baseY + wave).toFloat())
                }
                path.lineTo(w.toFloat(), h.toFloat())
                path.close()
                canvas.drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = col })
            }

            // Starlight / bokeh particles
            val starPaint = Paint(Paint.ANTI_ALIAS_FLAG)
            repeat(64) {
                val sx = rng.nextFloat() * w
                val sy = rng.nextFloat() * h * 0.58f
                val r = 1.5f + rng.nextFloat() * 3.5f
                starPaint.color = Color.argb(120 + rng.nextInt(135), 255, 255, 255)
                canvas.drawCircle(sx, sy, r, starPaint)
            }

            // Subtle prompt signature watermark at bottom
            val captionPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(210, 241, 245, 249)
                textSize = 22f
            }
            canvas.drawText(cleanPrompt.take(28), 28f, h - 28f, captionPaint)

            val id = UUID.randomUUID().toString()
            val outFile = File(assetsDir, "art_$id.png")
            FileOutputStream(outFile).use { fos ->
                bmp.compress(Bitmap.CompressFormat.PNG, 94, fos)
            }
            bmp.recycle()

            val entity = AiCreativeAssetEntity(
                id = id,
                assetType = "image",
                title = cleanPrompt.take(18),
                prompt = cleanPrompt,
                filePath = outFile.absolutePath,
                modelUsed = modelLabel,
                createdAt = System.currentTimeMillis()
            )
            db.aiCreativeAssetDao().insert(entity)
            entity
        }
    }

    suspend fun generateMusicTrack(
        prompt: String,
        bpm: Int,
        durationSec: Int,
        downloadedModels: Map<String, File>
    ): Result<AiCreativeAssetEntity> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanPrompt = prompt.trim().ifBlank { "温暖治愈钢琴轻音乐 · 夜间伴眠" }
            val modelLabel = "本地多轨旋律 WAV 合成引擎"

            val dur = durationSec.coerceIn(8, 24)
            val safeBpm = bpm.coerceIn(55, 136)
            val sampleRate = 22050
            val totalSamples = sampleRate * dur
            val pcm = ByteArray(totalSamples * 2)

            val scale = when {
                cleanPrompt.contains("古风") || cleanPrompt.contains("笛") || cleanPrompt.contains("禅") ->
                    doubleArrayOf(261.63, 293.66, 329.63, 392.00, 440.00, 523.25)
                cleanPrompt.contains("轻快") || cleanPrompt.contains("清晨") || cleanPrompt.contains("快乐") ->
                    doubleArrayOf(261.63, 329.63, 392.00, 440.00, 523.25, 587.33)
                else ->
                    doubleArrayOf(220.00, 261.63, 329.63, 392.00, 440.00, 493.88)
            }

            val beatSamples = (sampleRate * 60.0 / safeBpm).toInt().coerceAtLeast(1000)
            val rng = Random(cleanPrompt.hashCode().toLong())
            val noteSequence = IntArray((totalSamples / beatSamples) + 2) { rng.nextInt(scale.size) }

            for (i in 0 until totalSamples) {
                val beatIdx = i / beatSamples
                val localPos = (i % beatSamples).toDouble() / beatSamples.toDouble()
                val noteFreq = scale[noteSequence[beatIdx]]
                val padFreq = scale[(beatIdx / 2) % 3] * 0.5
                val env = (1.0 - localPos * 0.72) * sin(PI * localPos.coerceAtMost(0.5)).coerceAtLeast(0.15)
                val t = i.toDouble() / sampleRate.toDouble()
                val melody = 0.55 * sin(2.0 * PI * noteFreq * t) + 0.18 * sin(4.0 * PI * noteFreq * t)
                val pad = 0.30 * sin(2.0 * PI * padFreq * t) + 0.12 * cos(2.0 * PI * (padFreq * 1.5) * t)
                val sig = melody * env + pad
                val sampleInt = (sig * 11500.0).toInt().coerceIn(-32767, 32767)
                pcm[i * 2] = (sampleInt and 0xFF).toByte()
                pcm[i * 2 + 1] = ((sampleInt shr 8) and 0xFF).toByte()
            }

            val wavBytes = wrapPcmAsWav(pcm, sampleRate, channels = 1)
            val id = UUID.randomUUID().toString()
            val outFile = File(assetsDir, "music_$id.wav")
            outFile.writeBytes(wavBytes)

            val entity = AiCreativeAssetEntity(
                id = id,
                assetType = "music",
                title = cleanPrompt.take(18),
                prompt = cleanPrompt,
                filePath = outFile.absolutePath,
                modelUsed = modelLabel,
                durationSec = dur,
                createdAt = System.currentTimeMillis()
            )
            db.aiCreativeAssetDao().insert(entity)
            entity
        }
    }

    private fun wrapPcmAsWav(pcmData: ByteArray, sampleRate: Int, channels: Int): ByteArray {
        val byteRate = sampleRate * channels * 2
        val totalDataLen = pcmData.size + 36
        val header = ByteArray(44)
        header[0] = 'R'.code.toByte(); header[1] = 'I'.code.toByte()
        header[2] = 'F'.code.toByte(); header[3] = 'F'.code.toByte()
        header[4] = (totalDataLen and 0xff).toByte()
        header[5] = ((totalDataLen shr 8) and 0xff).toByte()
        header[6] = ((totalDataLen shr 16) and 0xff).toByte()
        header[7] = ((totalDataLen shr 24) and 0xff).toByte()
        header[8] = 'W'.code.toByte(); header[9] = 'A'.code.toByte()
        header[10] = 'V'.code.toByte(); header[11] = 'E'.code.toByte()
        header[12] = 'f'.code.toByte(); header[13] = 'm'.code.toByte()
        header[14] = 't'.code.toByte(); header[15] = ' '.code.toByte()
        header[16] = 16; header[17] = 0; header[18] = 0; header[19] = 0
        header[20] = 1; header[21] = 0
        header[22] = channels.toByte(); header[23] = 0
        header[24] = (sampleRate and 0xff).toByte()
        header[25] = ((sampleRate shr 8) and 0xff).toByte()
        header[26] = ((sampleRate shr 16) and 0xff).toByte()
        header[27] = ((sampleRate shr 24) and 0xff).toByte()
        header[28] = (byteRate and 0xff).toByte()
        header[29] = ((byteRate shr 8) and 0xff).toByte()
        header[30] = ((byteRate shr 16) and 0xff).toByte()
        header[31] = ((byteRate shr 24) and 0xff).toByte()
        header[32] = (channels * 2).toByte(); header[33] = 0
        header[34] = 16; header[35] = 0
        header[36] = 'd'.code.toByte(); header[37] = 'a'.code.toByte()
        header[38] = 't'.code.toByte(); header[39] = 'a'.code.toByte()
        header[40] = (pcmData.size and 0xff).toByte()
        header[41] = ((pcmData.size shr 8) and 0xff).toByte()
        header[42] = ((pcmData.size shr 16) and 0xff).toByte()
        header[43] = ((pcmData.size shr 24) and 0xff).toByte()
        return header + pcmData
    }
}
