package com.familychat.core.call

import android.Manifest
import android.content.pm.PackageManager
import android.webkit.PermissionRequest
import android.webkit.WebView
import androidx.core.content.ContextCompat

data class ActiveCallUiState(
    val callId: String,
    val peerMemberId: String,
    val peerName: String,
    val mediaType: String, // "audio" | "video"
    val isIncoming: Boolean,
    val accepted: Boolean
)

sealed interface CallSignalEvent {
    data class RemoteAccept(
        val callId: String,
        val fromMemberId: String
    ) : CallSignalEvent

    data class RemoteOffer(
        val callId: String,
        val fromMemberId: String,
        val sdp: String,
        val mediaType: String
    ) : CallSignalEvent

    data class RemoteAnswer(
        val callId: String,
        val fromMemberId: String,
        val sdp: String
    ) : CallSignalEvent

    data class RemoteIce(
        val callId: String,
        val fromMemberId: String,
        val candidateJson: String
    ) : CallSignalEvent

    data class RemoteHangup(
        val callId: String,
        val fromMemberId: String = ""
    ) : CallSignalEvent

    data class RemoteMediaFrame(
        val callId: String,
        val fromMemberId: String,
        val kind: String,
        val payload: String
    ) : CallSignalEvent
}

internal fun grantPermittedWebRtcResources(webView: WebView, request: PermissionRequest) {
    val ctx = webView.context
    val granted = request.resources.filter { res ->
        when (res) {
            PermissionRequest.RESOURCE_VIDEO_CAPTURE ->
                ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
            PermissionRequest.RESOURCE_AUDIO_CAPTURE ->
                ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
            else -> true
        }
    }.toTypedArray()
    if (granted.isNotEmpty()) {
        runCatching { request.grant(granted) }
    } else {
        runCatching { request.deny() }
    }
}
