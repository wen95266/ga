package com.familychat.core.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.SurfaceTexture
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.net.Uri
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.Matrix
import android.os.Handler
import android.os.HandlerThread
import android.view.Surface
import com.familychat.shared.HearthProtocol
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

data class VideoCompressionResult(
    val outputFile: File,
    val mimeType: String,
    val fileName: String,
    val wasCompressed: Boolean
)

/**
 * Pure Android SDK (`minSdk 26+`) hardware-accelerated video/image compressor and thumbnail helper.
 * Transcodes oversized videos (>12MB) or non-MP4/HEVC clips to H.264/AAC MP4 so both Android
 * MediaPlayer/VideoView and iPhone Safari can play them immediately without external native libs.
 */
object VideoCompressor {

    fun extractVideoThumbnail(file: File, maxEdge: Int = 480): Bitmap? {
        if (!file.exists() || !file.isFile) return null
        val retriever = MediaMetadataRetriever()
        return runCatching {
            retriever.setDataSource(file.absolutePath)
            val frame = retriever.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: retriever.getFrameAtTime(-1L)
                ?: return@runCatching null
            val scale = minOf(maxEdge.toFloat() / frame.width.coerceAtLeast(1), maxEdge.toFloat() / frame.height.coerceAtLeast(1), 1f)
            if (scale < 0.99f) {
                val w = (frame.width * scale).toInt().coerceAtLeast(1)
                val h = (frame.height * scale).toInt().coerceAtLeast(1)
                Bitmap.createScaledBitmap(frame, w, h, true).also {
                    if (it !== frame) frame.recycle()
                }
            } else {
                frame
            }
        }.getOrNull().also {
            runCatching { retriever.release() }
        }
    }

    fun compressImageToJpegBytes(
        context: Context,
        uri: Uri,
        maxEdge: Int = 1600,
        maxBytes: Int = 2 * 1024 * 1024
    ): Result<ByteArray> = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        val origW = bounds.outWidth
        val origH = bounds.outHeight
        require(origW > 0 && origH > 0) { "无法解析所选图片" }

        var sampleSize = 1
        while (origW / sampleSize > maxEdge * 2 || origH / sampleSize > maxEdge * 2) {
            sampleSize *= 2
        }
        val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
        val rawBmp = context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, decodeOpts)
        } ?: error("读取图片失败")

        val scale = minOf(maxEdge.toFloat() / rawBmp.width.coerceAtLeast(1), maxEdge.toFloat() / rawBmp.height.coerceAtLeast(1), 1f)
        val scaled = if (scale < 0.99f) {
            val w = (rawBmp.width * scale).toInt().coerceAtLeast(1)
            val h = (rawBmp.height * scale).toInt().coerceAtLeast(1)
            Bitmap.createScaledBitmap(rawBmp, w, h, true).also {
                if (it !== rawBmp) rawBmp.recycle()
            }
        } else {
            rawBmp
        }
        try {
            var quality = 86
            var resultBytes: ByteArray
            while (true) {
                val baos = ByteArrayOutputStream()
                scaled.compress(Bitmap.CompressFormat.JPEG, quality, baos)
                resultBytes = baos.toByteArray()
                if (resultBytes.size <= maxBytes || quality <= 45) break
                quality -= 12
            }
            resultBytes
        } finally {
            scaled.recycle()
        }
    }

    fun copyUriToTempFile(context: Context, uri: Uri, destFile: File): Result<Long> = runCatching {
        destFile.parentFile?.mkdirs()
        context.contentResolver.openInputStream(uri)?.use { inp ->
            FileOutputStream(destFile).use { out ->
                val buf = ByteArray(64 * 1024)
                var total = 0L
                while (true) {
                    val n = inp.read(buf)
                    if (n <= 0) break
                    out.write(buf, 0, n)
                    total += n
                }
                total
            }
        } ?: error("无法打开所选文件")
    }.onFailure {
        runCatching { destFile.delete() }
    }

    fun compressVideoIfNeeded(
        inputFile: File,
        outputFile: File,
        originalFileName: String,
        originalMimeType: String,
        targetMaxBytes: Long = 14L * 1024L * 1024L,
        onProgress: (Int) -> Unit = {}
    ): Result<VideoCompressionResult> {
        val baseName = originalFileName.substringBeforeLast('.').ifBlank { "video" }
        val normalizedExt = originalFileName.substringAfterLast('.', "").lowercase()
        val inferredMime = HearthProtocol.inferMediaMimeType(originalFileName, originalMimeType)

        val extractor = MediaExtractor()
        var videoTrackIndex = -1
        var audioTrackIndex = -1
        var videoFormat: MediaFormat? = null
        var audioFormat: MediaFormat? = null
        try {
            extractor.setDataSource(inputFile.absolutePath)
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME).orEmpty()
                if (videoTrackIndex < 0 && mime.startsWith("video/")) {
                    videoTrackIndex = i
                    videoFormat = fmt
                } else if (audioTrackIndex < 0 && mime.startsWith("audio/")) {
                    audioTrackIndex = i
                    audioFormat = fmt
                }
            }
        } catch (err: Exception) {
            runCatching { extractor.release() }
            return if (inputFile.length() <= HearthProtocol.MEDIA_MAX_RAW_BYTES) {
                Result.success(VideoCompressionResult(inputFile, inferredMime, originalFileName, false))
            } else {
                Result.failure(err)
            }
        }

        val vFmt = videoFormat
        if (videoTrackIndex < 0 || vFmt == null) {
            runCatching { extractor.release() }
            return if (inputFile.length() <= HearthProtocol.MEDIA_MAX_RAW_BYTES) {
                Result.success(VideoCompressionResult(inputFile, inferredMime, originalFileName, false))
            } else {
                Result.failure(IllegalArgumentException("未检测到可压缩的视频轨道，且文件超过 96MB 上限"))
            }
        }

        val vMime = vFmt.getString(MediaFormat.KEY_MIME).orEmpty()
        val aMime = audioFormat?.getString(MediaFormat.KEY_MIME).orEmpty()
        val alreadyStandardSmall = inputFile.length() <= HearthProtocol.MEDIA_COMPRESS_THRESHOLD_BYTES &&
            vMime == MediaFormat.MIMETYPE_VIDEO_AVC &&
            (audioFormat == null || aMime == MediaFormat.MIMETYPE_AUDIO_AAC) &&
            normalizedExt in setOf("mp4", "m4v")

        if (alreadyStandardSmall) {
            runCatching { extractor.release() }
            return Result.success(
                VideoCompressionResult(
                    outputFile = inputFile,
                    mimeType = "video/mp4",
                    fileName = "$baseName.mp4",
                    wasCompressed = false
                )
            )
        }

        val srcWidth = vFmt.getInteger(MediaFormat.KEY_WIDTH)
        val srcHeight = vFmt.getInteger(MediaFormat.KEY_HEIGHT)
        var durationUs = if (vFmt.containsKey(MediaFormat.KEY_DURATION)) vFmt.getLong(MediaFormat.KEY_DURATION) else 0L
        var rotation = if (vFmt.containsKey(MediaFormat.KEY_ROTATION)) vFmt.getInteger(MediaFormat.KEY_ROTATION) else 0

        val retriever = MediaMetadataRetriever()
        runCatching {
            retriever.setDataSource(inputFile.absolutePath)
            if (rotation == 0) {
                rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            }
            if (durationUs <= 0L) {
                val ms = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                durationUs = ms * 1000L
            }
        }
        runCatching { retriever.release() }

        val durationSec = (durationUs / 1_000_000.0).coerceAtLeast(1.0)
        val maxEdge = when {
            durationSec > 180.0 || inputFile.length() > 80L * 1024L * 1024L -> 720
            else -> 960
        }
        val scale = minOf(maxEdge.toFloat() / srcWidth.coerceAtLeast(1), maxEdge.toFloat() / srcHeight.coerceAtLeast(1), 1f)
        val encW = ((srcWidth * scale).toInt() and 1.inv()).coerceAtLeast(16)
        val encH = ((srcHeight * scale).toInt() and 1.inv()).coerceAtLeast(16)
        val encFps = if (vFmt.containsKey(MediaFormat.KEY_FRAME_RATE)) {
            runCatching { vFmt.getInteger(MediaFormat.KEY_FRAME_RATE) }.getOrNull()?.coerceIn(15, 30) ?: 24
        } else 24

        val audioPassthrough = audioFormat != null && aMime == MediaFormat.MIMETYPE_AUDIO_AAC
        val audioBitrate = if (audioPassthrough) 128_000L else 0L
        val targetVideoBitrate = (((targetMaxBytes * 8.0 * 0.85) / durationSec).toLong() - audioBitrate)
            .coerceIn(520_000L, 1_800_000L)
            .toInt()

        runCatching { extractor.release() }

        val transcodeAttempt = runCatching {
            transcodeVideoInternal(
                inputFile = inputFile,
                outputFile = outputFile,
                videoTrackIndex = videoTrackIndex,
                audioTrackIndex = if (audioPassthrough) audioTrackIndex else -1,
                audioFormat = if (audioPassthrough) audioFormat else null,
                srcVideoFormat = vFmt,
                encWidth = encW,
                encHeight = encH,
                encBitrate = targetVideoBitrate,
                encFps = encFps,
                rotationDegrees = rotation,
                durationUs = durationUs,
                onProgress = onProgress
            )
        }

        if (transcodeAttempt.isSuccess && outputFile.exists() && outputFile.length() > 0L &&
            outputFile.length() <= HearthProtocol.MEDIA_MAX_RAW_BYTES
        ) {
            val useCompressed = outputFile.length() < inputFile.length() ||
                vMime != MediaFormat.MIMETYPE_VIDEO_AVC ||
                normalizedExt !in setOf("mp4", "m4v")
            return if (useCompressed) {
                Result.success(
                    VideoCompressionResult(
                        outputFile = outputFile,
                        mimeType = "video/mp4",
                        fileName = "$baseName.mp4",
                        wasCompressed = true
                    )
                )
            } else {
                runCatching { outputFile.delete() }
                Result.success(
                    VideoCompressionResult(
                        outputFile = inputFile,
                        mimeType = inferredMime,
                        fileName = originalFileName,
                        wasCompressed = false
                    )
                )
            }
        }

        runCatching { outputFile.delete() }
        return if (inputFile.length() <= HearthProtocol.MEDIA_MAX_RAW_BYTES) {
            Result.success(
                VideoCompressionResult(
                    outputFile = inputFile,
                    mimeType = inferredMime,
                    fileName = originalFileName,
                    wasCompressed = false
                )
            )
        } else {
            Result.failure(
                transcodeAttempt.exceptionOrNull()
                    ?: IllegalStateException("视频压缩失败且原文件超过 96MB 上限")
            )
        }
    }

    private fun transcodeVideoInternal(
        inputFile: File,
        outputFile: File,
        videoTrackIndex: Int,
        audioTrackIndex: Int,
        audioFormat: MediaFormat?,
        srcVideoFormat: MediaFormat,
        encWidth: Int,
        encHeight: Int,
        encBitrate: Int,
        encFps: Int,
        rotationDegrees: Int,
        durationUs: Long,
        onProgress: (Int) -> Unit
    ) {
        outputFile.parentFile?.mkdirs()
        if (outputFile.exists()) outputFile.delete()

        val videoExtractor = MediaExtractor()
        var decoder: MediaCodec? = null
        var encoder: MediaCodec? = null
        var muxer: MediaMuxer? = null
        var inputSurface: CodecInputSurface? = null
        var outputSurface: OutputSurface? = null
        var muxerStarted = false

        try {
            videoExtractor.setDataSource(inputFile.absolutePath)
            videoExtractor.selectTrack(videoTrackIndex)

            fun buildAvcFormat(includeBaselineProfile: Boolean): MediaFormat =
                MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, encWidth, encHeight).apply {
                    setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                    setInteger(MediaFormat.KEY_BIT_RATE, encBitrate)
                    setInteger(MediaFormat.KEY_FRAME_RATE, encFps)
                    setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2)
                    if (includeBaselineProfile) {
                        setInteger(MediaFormat.KEY_PROFILE, MediaCodecInfo.CodecProfileLevel.AVCProfileBaseline)
                    }
                }

            encoder = run {
                val firstCodec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
                val configured = runCatching {
                    firstCodec.configure(buildAvcFormat(includeBaselineProfile = true), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                }
                if (configured.isSuccess) {
                    firstCodec
                } else {
                    runCatching { firstCodec.release() }
                    MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC).apply {
                        configure(buildAvcFormat(includeBaselineProfile = false), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                    }
                }
            }
            inputSurface = CodecInputSurface(encoder.createInputSurface())
            encoder.start()

            inputSurface.makeCurrent()
            outputSurface = OutputSurface()

            val srcMime = srcVideoFormat.getString(MediaFormat.KEY_MIME) ?: MediaFormat.MIMETYPE_VIDEO_AVC
            decoder = MediaCodec.createDecoderByType(srcMime)
            decoder.configure(srcVideoFormat, outputSurface.surface, null, 0)
            decoder.start()

            muxer = MediaMuxer(outputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4).apply {
                if (rotationDegrees != 0) setOrientationHint(rotationDegrees)
            }

            var muxVideoTrack = -1
            var muxAudioTrack = -1
            val bufferInfo = MediaCodec.BufferInfo()
            val timeoutUs = 10_000L
            var inputDone = false
            var decoderDone = false
            var encoderDone = false
            var lastReportedPct = -1
            var encodedFrameCount = 0
            var lastVideoPtsUs = -1L
            var lastActivityMs = System.currentTimeMillis()

            while (!encoderDone) {
                if (System.currentTimeMillis() - lastActivityMs > 25_000L) {
                    throw IllegalStateException("视频编码响应超时")
                }
                if (!inputDone) {
                    val inIdx = decoder.dequeueInputBuffer(timeoutUs)
                    if (inIdx >= 0) {
                        val inBuf = decoder.getInputBuffer(inIdx)
                        val sampleSize = if (inBuf != null) videoExtractor.readSampleData(inBuf, 0) else -1
                        if (sampleSize < 0) {
                            decoder.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            val pts = videoExtractor.sampleTime.coerceAtLeast(0L)
                            decoder.queueInputBuffer(inIdx, 0, sampleSize, pts, 0)
                            videoExtractor.advance()
                        }
                        lastActivityMs = System.currentTimeMillis()
                    }
                }

                var encoderOutputAvailable = true
                while (!decoderDone || encoderOutputAvailable) {
                    val encStatus = encoder.dequeueOutputBuffer(bufferInfo, timeoutUs)
                    if (encStatus == MediaCodec.INFO_TRY_AGAIN_LATER) {
                        encoderOutputAvailable = false
                        break
                    } else if (encStatus == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        lastActivityMs = System.currentTimeMillis()
                        if (!muxerStarted) {
                            muxVideoTrack = muxer.addTrack(encoder.outputFormat)
                            if (audioTrackIndex >= 0 && audioFormat != null) {
                                muxAudioTrack = muxer.addTrack(audioFormat)
                            }
                            muxer.start()
                            muxerStarted = true
                        }
                    } else if (encStatus >= 0) {
                        lastActivityMs = System.currentTimeMillis()
                        val encodedData = encoder.getOutputBuffer(encStatus)
                        if (encodedData != null && bufferInfo.size > 0 &&
                            (bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && muxerStarted
                        ) {
                            if (bufferInfo.presentationTimeUs <= lastVideoPtsUs) {
                                bufferInfo.presentationTimeUs = lastVideoPtsUs + 1L
                            }
                            lastVideoPtsUs = bufferInfo.presentationTimeUs
                            encodedData.position(bufferInfo.offset)
                            encodedData.limit(bufferInfo.offset + bufferInfo.size)
                            muxer.writeSampleData(muxVideoTrack, encodedData, bufferInfo)
                            encodedFrameCount++
                            val pct = if (durationUs > 0L) {
                                ((bufferInfo.presentationTimeUs * 90L) / durationUs).toInt().coerceIn(0, 90)
                            } else {
                                (encodedFrameCount / 4).coerceIn(1, 88)
                            }
                            if (pct != lastReportedPct) {
                                lastReportedPct = pct
                                onProgress(pct)
                            }
                        }
                        val eos = (bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                        encoder.releaseOutputBuffer(encStatus, false)
                        if (eos) {
                            encoderDone = true
                            break
                        }
                    }
                }

                if (encoderDone) break

                if (!decoderDone) {
                    val decStatus = decoder.dequeueOutputBuffer(bufferInfo, timeoutUs)
                    if (decStatus == MediaCodec.INFO_TRY_AGAIN_LATER) {
                        continue
                    } else if (decStatus == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        lastActivityMs = System.currentTimeMillis()
                    } else if (decStatus >= 0) {
                        lastActivityMs = System.currentTimeMillis()
                        val doRender = bufferInfo.size > 0
                        decoder.releaseOutputBuffer(decStatus, doRender)
                        if (doRender) {
                            if (outputSurface.awaitNewImage()) {
                                outputSurface.drawImage()
                                inputSurface.setPresentationTime(bufferInfo.presentationTimeUs * 1000L)
                                inputSurface.swapBuffers()
                            }
                        }
                        if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            decoderDone = true
                            encoder.signalEndOfInputStream()
                        }
                    }
                }
            }

            if (muxerStarted && muxAudioTrack >= 0 && audioTrackIndex >= 0) {
                val audioExtractor = MediaExtractor()
                try {
                    audioExtractor.setDataSource(inputFile.absolutePath)
                    audioExtractor.selectTrack(audioTrackIndex)
                    val maxAudioBuf = audioFormat?.getIntegerOrNull(MediaFormat.KEY_MAX_INPUT_SIZE)
                        ?.coerceAtLeast(128 * 1024) ?: (256 * 1024)
                    val aBuf = ByteBuffer.allocate(maxAudioBuf)
                    val aInfo = MediaCodec.BufferInfo()
                    var lastAudioPtsUs = -1L
                    while (true) {
                        aInfo.offset = 0
                        val size = audioExtractor.readSampleData(aBuf, 0)
                        if (size < 0) break
                        if (size > 0) {
                            val rawPts = audioExtractor.sampleTime.coerceAtLeast(0L)
                            val monoPts = if (rawPts <= lastAudioPtsUs) lastAudioPtsUs + 1L else rawPts
                            lastAudioPtsUs = monoPts
                            aInfo.size = size
                            aInfo.presentationTimeUs = monoPts
                            val sampleFlags = audioExtractor.sampleFlags
                            aInfo.flags = if ((sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) {
                                MediaCodec.BUFFER_FLAG_KEY_FRAME
                            } else 0
                            muxer.writeSampleData(muxAudioTrack, aBuf, aInfo)
                        }
                        audioExtractor.advance()
                    }
                } finally {
                    runCatching { audioExtractor.release() }
                }
            }
            onProgress(100)
        } finally {
            runCatching { outputSurface?.release() }
            runCatching { inputSurface?.release() }
            runCatching { decoder?.stop() }
            runCatching { decoder?.release() }
            runCatching { encoder?.stop() }
            runCatching { encoder?.release() }
            runCatching { videoExtractor.release() }
            if (muxerStarted) {
                runCatching { muxer?.stop() }
            }
            runCatching { muxer?.release() }
        }
    }

    private fun MediaFormat.getIntegerOrNull(key: String): Int? =
        if (containsKey(key)) runCatching { getInteger(key) }.getOrNull() else null
}

private class CodecInputSurface(private var surface: Surface?) {
    private var eglDisplay: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
    private var eglSurface: EGLSurface = EGL14.EGL_NO_SURFACE

    init {
        eglDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        require(eglDisplay !== EGL14.EGL_NO_DISPLAY) { "Unable to get EGL14 display" }
        val version = IntArray(2)
        require(EGL14.eglInitialize(eglDisplay, version, 0, version, 1)) { "Unable to initialize EGL14" }

        val attribList = intArrayOf(
            EGL14.EGL_RED_SIZE, 8,
            EGL14.EGL_GREEN_SIZE, 8,
            EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            0x3142, 1, // EGL_RECORDABLE_ANDROID
            EGL14.EGL_NONE
        )
        val configs = arrayOfNulls<EGLConfig>(1)
        val numConfigs = IntArray(1)
        require(EGL14.eglChooseConfig(eglDisplay, attribList, 0, configs, 0, configs.size, numConfigs, 0)) {
            "Unable to find recordable EGLConfig"
        }
        val contextAttribs = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE)
        eglContext = EGL14.eglCreateContext(eglDisplay, configs[0], EGL14.EGL_NO_CONTEXT, contextAttribs, 0)
        require(eglContext !== EGL14.EGL_NO_CONTEXT) { "Failed to create EGLContext" }
        val surfaceAttribs = intArrayOf(EGL14.EGL_NONE)
        eglSurface = EGL14.eglCreateWindowSurface(eglDisplay, configs[0], surface, surfaceAttribs, 0)
        require(eglSurface !== EGL14.EGL_NO_SURFACE) { "Failed to create EGLWindowSurface" }
    }

    fun makeCurrent() {
        EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)
    }

    fun swapBuffers(): Boolean = EGL14.eglSwapBuffers(eglDisplay, eglSurface)

    fun setPresentationTime(nsecs: Long) {
        EGLExt.eglPresentationTimeANDROID(eglDisplay, eglSurface, nsecs)
    }

    fun release() {
        if (eglDisplay !== EGL14.EGL_NO_DISPLAY) {
            EGL14.eglMakeCurrent(eglDisplay, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            EGL14.eglDestroySurface(eglDisplay, eglSurface)
            EGL14.eglDestroyContext(eglDisplay, eglContext)
            EGL14.eglReleaseThread()
            EGL14.eglTerminate(eglDisplay)
        }
        surface?.release()
        surface = null
        eglDisplay = EGL14.EGL_NO_DISPLAY
        eglContext = EGL14.EGL_NO_CONTEXT
        eglSurface = EGL14.EGL_NO_SURFACE
    }
}

private class OutputSurface : SurfaceTexture.OnFrameAvailableListener {
    private val textureRender = TextureRender()
    private val callbackThread = HandlerThread("HearthVideoTex").apply { start() }
    private val callbackHandler = Handler(callbackThread.looper)
    private var surfaceTexture: SurfaceTexture? = null
    var surface: Surface? = null
        private set
    private val frameSyncObject = Object()
    private var frameAvailable = false

    init {
        textureRender.surfaceCreated()
        surfaceTexture = SurfaceTexture(textureRender.textureId).also { st ->
            st.setOnFrameAvailableListener(this, callbackHandler)
            surface = Surface(st)
        }
    }

    override fun onFrameAvailable(st: SurfaceTexture?) {
        synchronized(frameSyncObject) {
            frameAvailable = true
            frameSyncObject.notifyAll()
        }
    }

    fun awaitNewImage(): Boolean {
        val timeoutMs = 2500L
        val start = System.currentTimeMillis()
        synchronized(frameSyncObject) {
            while (!frameAvailable) {
                val remaining = timeoutMs - (System.currentTimeMillis() - start)
                if (remaining <= 0L) return false
                try {
                    frameSyncObject.wait(remaining)
                } catch (_: InterruptedException) {
                    return false
                }
            }
            frameAvailable = false
        }
        surfaceTexture?.updateTexImage()
        return true
    }

    fun drawImage() {
        val st = surfaceTexture ?: return
        textureRender.drawFrame(st)
    }

    fun release() {
        runCatching { surface?.release() }
        surface = null
        runCatching { surfaceTexture?.release() }
        surfaceTexture = null
        runCatching { callbackThread.quitSafely() }
    }
}

private class TextureRender {
    var textureId: Int = -1
        private set
    private var program = 0
    private var mvpMatrixHandle = 0
    private var stMatrixHandle = 0
    private var posHandle = 0
    private var texHandle = 0
    private val mvpMatrix = FloatArray(16)
    private val stMatrix = FloatArray(16)

    private val triangleVerticesData = floatArrayOf(
        -1.0f, -1.0f, 0f, 0f, 0f,
         1.0f, -1.0f, 0f, 1f, 0f,
        -1.0f,  1.0f, 0f, 0f, 1f,
         1.0f,  1.0f, 0f, 1f, 1f
    )
    private val triangleVertices: FloatBuffer =
        ByteBuffer.allocateDirect(triangleVerticesData.size * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
            .apply {
                put(triangleVerticesData)
                position(0)
            }

    fun surfaceCreated() {
        program = createProgram(VERTEX_SHADER, FRAGMENT_SHADER)
        posHandle = GLES20.glGetAttribLocation(program, "aPosition")
        texHandle = GLES20.glGetAttribLocation(program, "aTextureCoord")
        mvpMatrixHandle = GLES20.glGetUniformLocation(program, "uMVPMatrix")
        stMatrixHandle = GLES20.glGetUniformLocation(program, "uSTMatrix")

        val textures = IntArray(1)
        GLES20.glGenTextures(1, textures, 0)
        textureId = textures[0]
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, textureId)
        GLES20.glTexParameterf(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR.toFloat())
        GLES20.glTexParameterf(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR.toFloat())
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
    }

    fun drawFrame(st: SurfaceTexture) {
        st.getTransformMatrix(stMatrix)
        GLES20.glClearColor(0f, 0f, 0f, 1f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        GLES20.glUseProgram(program)

        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, textureId)

        triangleVertices.position(0)
        GLES20.glVertexAttribPointer(posHandle, 3, GLES20.GL_FLOAT, false, 20, triangleVertices)
        GLES20.glEnableVertexAttribArray(posHandle)

        triangleVertices.position(3)
        GLES20.glVertexAttribPointer(texHandle, 2, GLES20.GL_FLOAT, false, 20, triangleVertices)
        GLES20.glEnableVertexAttribArray(texHandle)

        Matrix.setIdentityM(mvpMatrix, 0)
        GLES20.glUniformMatrix4fv(mvpMatrixHandle, 1, false, mvpMatrix, 0)
        GLES20.glUniformMatrix4fv(stMatrixHandle, 1, false, stMatrix, 0)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GLES20.glFinish()
    }

    private fun createProgram(vertexSource: String, fragmentSource: String): Int {
        val vs = loadShader(GLES20.GL_VERTEX_SHADER, vertexSource)
        val fs = loadShader(GLES20.GL_FRAGMENT_SHADER, fragmentSource)
        val prog = GLES20.glCreateProgram()
        GLES20.glAttachShader(prog, vs)
        GLES20.glAttachShader(prog, fs)
        GLES20.glLinkProgram(prog)
        return prog
    }

    private fun loadShader(type: Int, source: String): Int {
        val shader = GLES20.glCreateShader(type)
        GLES20.glShaderSource(shader, source)
        GLES20.glCompileShader(shader)
        return shader
    }

    companion object {
        private const val VERTEX_SHADER = """
            uniform mat4 uMVPMatrix;
            uniform mat4 uSTMatrix;
            attribute vec4 aPosition;
            attribute vec4 aTextureCoord;
            varying vec2 vTextureCoord;
            void main() {
              gl_Position = uMVPMatrix * aPosition;
              vTextureCoord = (uSTMatrix * aTextureCoord).xy;
            }
        """

        private const val FRAGMENT_SHADER = """
            #extension GL_OES_EGL_image_external : require
            precision mediump float;
            varying vec2 vTextureCoord;
            uniform samplerExternalOES sTexture;
            void main() {
              gl_FragColor = texture2D(sTexture, vTextureCoord);
            }
        """
    }
}
