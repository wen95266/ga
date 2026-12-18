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
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.familychat.shared.VideoRoomParticipantDto
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.yield
import org.json.JSONArray
import org.json.JSONObject

/**
 * Multi-party N-way WebRTC Mesh Video Chat stage rendered inline inside the Multi-Party Video tab.
 * Syncs connected participants from `VideoRoomStateDto` and coordinates glare-free peer connections.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun MultiPartyVideoRoomStage(
    myMemberId: String,
    myDisplayName: String,
    participants: List<VideoRoomParticipantDto>,
    micMuted: Boolean,
    camOff: Boolean,
    signalEvents: SharedFlow<CallSignalEvent>,
    onRoomStageReady: () -> Unit = {},
    onRoomStageDisposed: () -> Unit = {},
    onSendRoomOffer: (targetMemberId: String, sdp: String, mediaType: String) -> Unit,
    onSendRoomAnswer: (targetMemberId: String, sdp: String) -> Unit,
    onSendRoomIce: (targetMemberId: String, candidateJson: String) -> Unit,
    onSendRoomMediaFrame: (targetMemberId: String, kind: String, payload: String) -> Unit = { _, _, _ -> },
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var pageLoaded by remember { mutableStateOf(false) }
    var stageNotified by remember { mutableStateOf(false) }
    var collectorAttached by remember { mutableStateOf(false) }
    var mediaError by remember(myMemberId) { mutableStateOf<String?>(null) }
    val pendingJsQueue = remember { mutableListOf<String>() }

    fun flushRoomJs(wv: WebView) {
        val buffered = synchronized(pendingJsQueue) {
            if (pendingJsQueue.isEmpty()) emptyList() else pendingJsQueue.toList().also { pendingJsQueue.clear() }
        }
        wv.post {
            runCatching {
                wv.evaluateJavascript(
                    "if(window.hearthSetSelf)window.hearthSetSelf(${JSONObject.quote(myMemberId)}, ${JSONObject.quote(myDisplayName)});",
                    null
                )
            }
            buffered.forEach { script ->
                runCatching { wv.evaluateJavascript(script, null) }
            }
        }
    }

    fun dispatchJs(script: String) {
        val wv = webViewRef
        if (pageLoaded && wv != null) {
            flushRoomJs(wv)
            wv.post { runCatching { wv.evaluateJavascript(script, null) } }
        } else {
            synchronized(pendingJsQueue) { pendingJsQueue.add(script) }
        }
    }

    LaunchedEffect(pageLoaded, webViewRef, collectorAttached) {
        val wv = webViewRef ?: return@LaunchedEffect
        if (!pageLoaded || !collectorAttached) return@LaunchedEffect
        flushRoomJs(wv)
        if (!stageNotified) {
            stageNotified = true
            yield()
            onRoomStageReady()
        }
    }

    val participantsJson = remember(participants) {
        val arr = JSONArray()
        participants.forEach { p ->
            arr.put(
                JSONObject().apply {
                    put("memberId", p.memberId)
                    put("displayName", p.displayName)
                    put("micMuted", p.micMuted)
                    put("camOff", p.camOff)
                    put("joinedAt", p.joinedAt)
                }
            )
        }
        arr.toString()
    }

    LaunchedEffect(webViewRef, pageLoaded, myMemberId, participantsJson) {
        if (webViewRef != null && pageLoaded) {
            dispatchJs(
                "window.hearthSyncRoom(${JSONObject.quote(myMemberId)}, ${JSONObject.quote(myDisplayName)}, ${JSONObject.quote(participantsJson)});"
            )
        }
    }

    LaunchedEffect(webViewRef, pageLoaded, micMuted) {
        if (webViewRef != null && pageLoaded) {
            dispatchJs("window.hearthRoomSetMuted($micMuted);")
        }
    }

    LaunchedEffect(webViewRef, pageLoaded, camOff) {
        if (webViewRef != null && pageLoaded) {
            dispatchJs("window.hearthRoomSetCameraOff($camOff);")
        }
    }

    LaunchedEffect(signalEvents) {
        collectorAttached = true
        signalEvents.collect { evt ->
            when (evt) {
                is CallSignalEvent.RemoteOffer -> if (evt.callId == "family-video-room") {
                    dispatchJs(
                        "window.hearthRoomOffer(${JSONObject.quote(evt.fromMemberId)}, ${JSONObject.quote(evt.sdp)});"
                    )
                }
                is CallSignalEvent.RemoteAnswer -> if (evt.callId == "family-video-room") {
                    dispatchJs(
                        "window.hearthRoomAnswer(${JSONObject.quote(evt.fromMemberId)}, ${JSONObject.quote(evt.sdp)});"
                    )
                }
                is CallSignalEvent.RemoteIce -> if (evt.callId == "family-video-room") {
                    dispatchJs(
                        "window.hearthRoomIce(${JSONObject.quote(evt.fromMemberId)}, ${JSONObject.quote(evt.candidateJson)});"
                    )
                }
                is CallSignalEvent.RemoteMediaFrame -> if (evt.callId == "family-video-room") {
                    dispatchJs(
                        "window.hearthRoomMediaFrame(${JSONObject.quote(evt.fromMemberId)}, ${JSONObject.quote(evt.kind)}, ${JSONObject.quote(evt.payload)});"
                    )
                }
                is CallSignalEvent.RemoteAccept,
                is CallSignalEvent.RemoteHangup -> Unit
            }
        }
    }

    DisposableEffect(Unit) {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        val prevMode = am?.mode ?: AudioManager.MODE_NORMAL
        @Suppress("DEPRECATION")
        val prevSpeaker = am?.isSpeakerphoneOn ?: false
        if (am != null) {
            runCatching {
                am.mode = AudioManager.MODE_IN_COMMUNICATION
                @Suppress("DEPRECATION")
                am.isSpeakerphoneOn = true
            }
        }
        onDispose {
            if (am != null) {
                runCatching {
                    @Suppress("DEPRECATION")
                    am.isSpeakerphoneOn = prevSpeaker
                    am.mode = prevMode
                }
            }
            onRoomStageDisposed()
            val wv = webViewRef
            webViewRef = null
            pageLoaded = false
            stageNotified = false
            synchronized(pendingJsQueue) { pendingJsQueue.clear() }
            if (wv != null) {
                runCatching {
                    wv.evaluateJavascript("window.hearthRoomLeaveAll();", null)
                    wv.stopLoading()
                    wv.removeAllViews()
                    wv.destroy()
                }
            }
        }
    }

    Box(modifier = modifier) {
        AndroidView(
            factory = { ctx ->
                WebView(ctx).apply {
                    setBackgroundColor(android.graphics.Color.parseColor("#0B111E"))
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
                            fun postRoomOffer(targetMemberId: String, sdp: String, mediaType: String) {
                                onSendRoomOffer(targetMemberId, sdp, mediaType)
                            }

                            @JavascriptInterface
                            fun postRoomAnswer(targetMemberId: String, sdp: String) {
                                onSendRoomAnswer(targetMemberId, sdp)
                            }

                            @JavascriptInterface
                            fun postRoomIce(targetMemberId: String, candidateJson: String) {
                                onSendRoomIce(targetMemberId, candidateJson)
                            }

                            @JavascriptInterface
                            fun postRoomMediaFrame(targetMemberId: String, kind: String, payload: String) {
                                onSendRoomMediaFrame(targetMemberId, kind, payload)
                            }

                            @JavascriptInterface
                            fun onMediaError(msg: String) {
                                this@apply.post { mediaError = msg.takeIf { it.isNotBlank() } }
                            }
                        },
                        "HearthMultiVideo"
                    )
                    loadDataWithBaseURL("https://hearthchat.local/", MULTI_PARTY_VIDEO_HTML, "text/html", "utf-8", null)
                    webViewRef = this
                }
            },
            modifier = Modifier.fillMaxSize()
        )
        if (!mediaError.isNullOrBlank()) {
            Surface(
                color = Color(0xCC7F1D1D),
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(8.dp)
            ) {
                Text(
                    text = mediaError.orEmpty(),
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.White,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                )
            }
        }
    }
}
