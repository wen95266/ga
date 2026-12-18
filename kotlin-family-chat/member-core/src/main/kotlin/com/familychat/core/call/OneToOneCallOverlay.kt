package com.familychat.core.call

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioManager
import android.view.View
import android.webkit.JavascriptInterface
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.VideocamOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.yield
import org.json.JSONObject

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun WebRtcCallOverlay(
    call: ActiveCallUiState,
    signalEvents: SharedFlow<CallSignalEvent>,
    onAcceptIncoming: () -> Unit,
    onCallStageReady: (String) -> Unit = {},
    onHangup: () -> Unit,
    onSendAcceptReady: (String, String) -> Unit = { _, _ -> },
    onSendOffer: (String, String, String) -> Unit,
    onSendAnswer: (String, String, String) -> Unit,
    onSendIce: (String, String, String) -> Unit,
    onSendMediaFrame: (String, String, String, String) -> Unit = { _, _, _, _ -> }
) {
    val context = LocalContext.current
    var micMuted by remember(call.callId) { mutableStateOf(false) }
    var camOff by remember(call.callId) { mutableStateOf(call.mediaType == "audio") }
    var webViewRef by remember(call.callId) { mutableStateOf<WebView?>(null) }
    var pageLoaded by remember(call.callId) { mutableStateOf(false) }
    var stagePrepared by remember(call.callId) { mutableStateOf(false) }
    var stageNotified by remember(call.callId) { mutableStateOf(false) }
    var collectorAttached by remember(call.callId) { mutableStateOf(false) }
    var callerOfferStarted by remember(call.callId) { mutableStateOf(false) }
    var callStatusText by remember(call.callId) { mutableStateOf<String?>(null) }
    var mediaError by remember(call.callId) { mutableStateOf<String?>(null) }
    val pendingJsQueue = remember(call.callId) { mutableListOf<String>() }

    fun flushPendingJs(wv: WebView) {
        val buffered = synchronized(pendingJsQueue) {
            if (pendingJsQueue.isEmpty()) emptyList() else pendingJsQueue.toList().also { pendingJsQueue.clear() }
        }
        if (buffered.isEmpty()) return
        wv.post {
            buffered.forEach { script ->
                runCatching { wv.evaluateJavascript(script, null) }
            }
        }
    }

    fun dispatchJs(script: String) {
        val wv = webViewRef
        if (pageLoaded && wv != null) {
            flushPendingJs(wv)
            wv.post { runCatching { wv.evaluateJavascript(script, null) } }
        } else {
            synchronized(pendingJsQueue) { pendingJsQueue.add(script) }
        }
    }

    LaunchedEffect(pageLoaded, webViewRef) {
        val wv = webViewRef ?: return@LaunchedEffect
        if (!pageLoaded) return@LaunchedEffect
        flushPendingJs(wv)
    }

    LaunchedEffect(call.callId, call.accepted, pageLoaded, collectorAttached) {
        if (call.accepted) {
            if (!stagePrepared) {
                stagePrepared = true
                val mediaQuoted = JSONObject.quote(call.mediaType)
                if (!call.isIncoming) {
                    dispatchJs("window.hearthPrepareCallerPreview($mediaQuoted);")
                } else {
                    dispatchJs("window.hearthNotifyCalleeReady($mediaQuoted);")
                }
            }
            if (pageLoaded && collectorAttached && !stageNotified) {
                stageNotified = true
                yield()
                onCallStageReady(call.callId)
            }
        }
    }

    LaunchedEffect(signalEvents, call.callId) {
        collectorAttached = true
        signalEvents.collect { evt ->
            when (evt) {
                is CallSignalEvent.RemoteAccept -> if (evt.callId == call.callId) {
                    if (!call.isIncoming && !callerOfferStarted) {
                        callerOfferStarted = true
                        val mediaQuoted = JSONObject.quote(call.mediaType)
                        dispatchJs("window.hearthStartCaller($mediaQuoted);")
                    }
                }
                is CallSignalEvent.RemoteOffer -> if (evt.callId == call.callId) {
                    val escaped = JSONObject.quote(evt.sdp)
                    val mediaQuoted = JSONObject.quote(evt.mediaType)
                    dispatchJs("window.hearthHandleOffer($escaped, $mediaQuoted);")
                }
                is CallSignalEvent.RemoteAnswer -> if (evt.callId == call.callId) {
                    val escaped = JSONObject.quote(evt.sdp)
                    dispatchJs("window.hearthHandleAnswer($escaped);")
                }
                is CallSignalEvent.RemoteIce -> if (evt.callId == call.callId) {
                    val escaped = JSONObject.quote(evt.candidateJson)
                    dispatchJs("window.hearthHandleIce($escaped);")
                }
                is CallSignalEvent.RemoteMediaFrame -> if (evt.callId == call.callId) {
                    val kindQuoted = JSONObject.quote(evt.kind)
                    val payloadQuoted = JSONObject.quote(evt.payload)
                    dispatchJs("window.hearthHandleMediaFrame($kindQuoted, $payloadQuoted);")
                }
                is CallSignalEvent.RemoteHangup -> if (evt.callId == call.callId) {
                    dispatchJs("window.hearthCloseCall();")
                }
            }
        }
    }

    DisposableEffect(call.callId, call.accepted) {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        val prevMode = am?.mode ?: AudioManager.MODE_NORMAL
        @Suppress("DEPRECATION")
        val prevSpeaker = am?.isSpeakerphoneOn ?: false
        if (call.accepted && am != null) {
            runCatching {
                am.mode = AudioManager.MODE_IN_COMMUNICATION
                @Suppress("DEPRECATION")
                am.isSpeakerphoneOn = (call.mediaType == "video")
            }
        }
        onDispose {
            if (call.accepted && am != null) {
                runCatching {
                    @Suppress("DEPRECATION")
                    am.isSpeakerphoneOn = prevSpeaker
                    am.mode = prevMode
                }
            }
        }
    }

    DisposableEffect(call.callId) {
        onDispose {
            val wv = webViewRef
            webViewRef = null
            pageLoaded = false
            synchronized(pendingJsQueue) { pendingJsQueue.clear() }
            if (wv != null) {
                runCatching {
                    wv.evaluateJavascript("window.hearthCloseCall();", null)
                    wv.stopLoading()
                    wv.removeAllViews()
                    wv.destroy()
                }
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF090D16))
    ) {
        if (call.accepted) {
            AndroidView(
                factory = { ctx ->
                    WebView(ctx).apply {
                        setBackgroundColor(android.graphics.Color.parseColor("#090D16"))
                        setLayerType(View.LAYER_TYPE_NONE, null)
                        settings.javaScriptEnabled = true
                        settings.mediaPlaybackRequiresUserGesture = false
                        settings.domStorageEnabled = true
                        webViewClient = object : WebViewClient() {
                            override fun onPageFinished(view: WebView?, url: String?) {
                                pageLoaded = true
                            }
                        }
                        webChromeClient = object : WebChromeClient() {
                            override fun onPermissionRequest(request: PermissionRequest) {
                                this@apply.post {
                                    grantPermittedWebRtcResources(this@apply, request)
                                }
                            }
                        }
                        addJavascriptInterface(
                            object {
                                @JavascriptInterface
                                fun onCalleeMediaReady() {
                                    onSendAcceptReady(call.callId, call.peerMemberId)
                                }

                                @JavascriptInterface
                                fun postOffer(sdp: String, mediaType: String) {
                                    onSendOffer(call.callId, call.peerMemberId, sdp)
                                }

                                @JavascriptInterface
                                fun postAnswer(sdp: String) {
                                    onSendAnswer(call.callId, call.peerMemberId, sdp)
                                }

                                @JavascriptInterface
                                fun postIce(candidateJson: String) {
                                    onSendIce(call.callId, call.peerMemberId, candidateJson)
                                }

                                @JavascriptInterface
                                fun postMediaFrame(kind: String, payload: String) {
                                    onSendMediaFrame(call.callId, call.peerMemberId, kind, payload)
                                }

                                @JavascriptInterface
                                fun onStatusChanged(status: String) {
                                    this@apply.post { callStatusText = status.takeIf { it.isNotBlank() } }
                                }

                                @JavascriptInterface
                                fun onMediaError(msg: String) {
                                    this@apply.post { mediaError = msg.takeIf { it.isNotBlank() } }
                                }
                            },
                            "HearthNativeCall"
                        )
                        loadDataWithBaseURL("https://hearthchat.local/", WEBRTC_CALL_HTML, "text/html", "utf-8", null)
                        webViewRef = this
                    }
                },
                modifier = Modifier.fillMaxSize()
            )
        }

        Surface(
            color = Color(0xAA0F172A),
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 36.dp, start = 20.dp, end = 20.dp)
                .fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = call.peerName.ifBlank { "家庭成员" },
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = Color.White
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = when {
                        !call.accepted && call.isIncoming -> if (call.mediaType == "video") "邀请你进行视频通话..." else "邀请你进行语音通话..."
                        !call.accepted -> "正在呼叫对方..."
                        !callStatusText.isNullOrBlank() -> callStatusText.orEmpty()
                        call.mediaType == "video" -> "WebRTC 端到端加密视频通话中"
                        else -> "WebRTC 端到端加密语音通话中"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFF94E2D5)
                )
                if (!mediaError.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = mediaError.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFFFCA5A5)
                    )
                }
            }
        }

        Row(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 42.dp, start = 24.dp, end = 24.dp),
            horizontalArrangement = Arrangement.spacedBy(20.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (call.isIncoming && !call.accepted) {
                Button(
                    onClick = onAcceptIncoming,
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0F6E63)),
                    modifier = Modifier.size(64.dp)
                ) {
                    Icon(Icons.Default.Call, contentDescription = "接听", tint = Color.White)
                }
            } else {
                IconButton(
                    onClick = {
                        micMuted = !micMuted
                        webViewRef?.let { wv -> wv.post { runCatching { wv.evaluateJavascript("window.hearthSetMuted($micMuted);", null) } } }
                    },
                    modifier = Modifier
                        .size(54.dp)
                        .clip(CircleShape)
                        .background(if (micMuted) Color(0xFFDC2626) else Color(0xFF1E293B))
                ) {
                    Icon(
                        if (micMuted) Icons.Default.MicOff else Icons.Default.Mic,
                        contentDescription = "静音",
                        tint = Color.White
                    )
                }

                if (call.mediaType == "video") {
                    IconButton(
                        onClick = {
                            camOff = !camOff
                            webViewRef?.let { wv -> wv.post { runCatching { wv.evaluateJavascript("window.hearthSetCameraOff($camOff);", null) } } }
                        },
                        modifier = Modifier
                            .size(54.dp)
                            .clip(CircleShape)
                            .background(if (camOff) Color(0xFFDC2626) else Color(0xFF1E293B))
                    ) {
                        Icon(
                            if (camOff) Icons.Default.VideocamOff else Icons.Default.Videocam,
                            contentDescription = "开关摄像头",
                            tint = Color.White
                        )
                    }
                }
            }

            IconButton(
                onClick = onHangup,
                modifier = Modifier
                    .size(64.dp)
                    .clip(CircleShape)
                    .background(Color(0xFFDC2626))
            ) {
                Icon(Icons.Default.CallEnd, contentDescription = "挂断", tint = Color.White)
            }
        }
    }
}
