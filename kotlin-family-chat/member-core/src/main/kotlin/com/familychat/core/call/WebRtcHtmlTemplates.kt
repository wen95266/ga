package com.familychat.core.call

internal const val WEBRTC_CALL_HTML = """
<!DOCTYPE html>
<html>
<head>
<meta charset="utf-8" />
<meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=1,user-scalable=no" />
<style>
  html, body { margin:0; padding:0; width:100%; height:100%; background:#090D16; overflow:hidden; }
  #remote { position:absolute; inset:0; width:100%; height:100%; display:block; object-fit:cover; background:transparent; z-index:2; transform:translateZ(0); }
  #remote-fallback { position:absolute; inset:0; width:100%; height:100%; display:none; object-fit:cover; background:#090D16; z-index:4; }
  #local { position:fixed; right:16px; top:128px; width:112px; height:158px; display:none; border-radius:14px; object-fit:cover; border:2px solid rgba(255,255,255,0.28); background:#1E293B; z-index:20; pointer-events:none; transform:scaleX(-1) translateZ(0); }
  #relay-capture { position:fixed; left:0; top:0; width:64px; height:48px; opacity:0.002; pointer-events:none; z-index:0; }
</style>
</head>
<body>
<video id="relay-capture" autoplay playsinline webkit-playsinline muted></video>
<video id="remote" autoplay playsinline webkit-playsinline></video>
<img id="remote-fallback" alt="" />
<video id="local" autoplay playsinline webkit-playsinline muted></video>
<script>
  let pc = null;
  let pcPromise = null;
  let localStream = null;
  let localMediaPromise = null;
  let remoteStream = null;
  let pendingIce = [];
  let isCaller = false;
  let makingOffer = false;
  let iceRestartAttempted = false;
  let lastMediaType = 'video';
  let desiredMicMuted = false;
  let desiredCamOff = false;
  let callStartedAt = 0;
  let relayTimer = null;
  let watchdogTimer = null;
  let relayCanvas = null;
  let relayImageCapture = null;
  let relayCaptureBusy = false;
  let lastRelayReceivedAt = 0;
  let peerSignaledAccepted = false;
  let remoteFrameState = { count: 0, advancedAt: 0 };

  function reportStatus(msg) {
    try {
      if (window.HearthNativeCall && window.HearthNativeCall.onStatusChanged) {
        window.HearthNativeCall.onStatusChanged(msg);
      }
    } catch (e) {}
  }

  function reportNotice(msg) {
    try {
      if (window.HearthNativeCall && window.HearthNativeCall.onMediaError) {
        window.HearthNativeCall.onMediaError(msg || '');
      }
    } catch (e) {}
  }

  function syncLocalVideoPreview() {
    const localEl = document.getElementById('local');
    const capEl = document.getElementById('relay-capture');
    if (localStream) {
      localStream.getAudioTracks().forEach(t => { t.enabled = !desiredMicMuted; });
      localStream.getVideoTracks().forEach(t => { t.enabled = !desiredCamOff; });
    }
    const hasVideo = Boolean(localStream && localStream.getVideoTracks().length > 0 && !desiredCamOff);
    if (localEl) {
      if (localStream && localEl.srcObject !== localStream) {
        localEl.srcObject = localStream;
      }
      localEl.style.display = hasVideo ? 'block' : 'none';
      if (hasVideo) localEl.play().catch(() => {});
    }
    if (capEl) {
      if (localStream && capEl.srcObject !== localStream) {
        capEl.srcObject = localStream;
      }
      if (hasVideo) capEl.play().catch(() => {});
    }
  }

  async function acquireLocalMedia(mediaType) {
    if (localStream) {
      syncLocalVideoPreview();
      return localStream;
    }
    if (localMediaPromise) {
      return localMediaPromise;
    }
    localMediaPromise = (async () => {
      let warn = '';
      if (mediaType === 'video') {
        try {
          localStream = await navigator.mediaDevices.getUserMedia({
            audio: true,
            video: { facingMode: 'user', width: { ideal: 640 }, height: { ideal: 480 } }
          });
        } catch (e1) {
          try {
            localStream = await navigator.mediaDevices.getUserMedia({ audio: true, video: true });
          } catch (e2) {
            try {
              localStream = await navigator.mediaDevices.getUserMedia({ audio: true, video: false });
              warn = '未检测到可用摄像头，已切换为仅接收对方画面 + 语音模式';
            } catch (e3) {
              localStream = null;
              warn = '未开启麦克风/摄像头权限，当前仅可观看对方画面';
            }
          }
        }
      } else {
        try {
          localStream = await navigator.mediaDevices.getUserMedia({ audio: true, video: false });
        } catch (e4) {
          localStream = null;
          warn = '未开启麦克风权限，当前仅可接听对方语音';
        }
      }
      reportNotice(warn);
      syncLocalVideoPreview();
      return localStream;
    })();
    try {
      return await localMediaPromise;
    } finally {
      localMediaPromise = null;
    }
  }

  function readDecodedFrames(v) {
    if (!v) return 0;
    try {
      if (typeof v.getVideoPlaybackQuality === 'function') {
        const q = v.getVideoPlaybackQuality();
        if (q && typeof q.totalVideoFrames === 'number') return q.totalVideoFrames;
      }
    } catch (e) {}
    return typeof v.webkitDecodedFrameCount === 'number' ? v.webkitDecodedFrameCount : 0;
  }

  function isOneToOneNativeVideoActive() {
    const remoteEl = document.getElementById('remote');
    if (!remoteEl || !pc) return false;
    const iceOk = pc.iceConnectionState === 'connected' || pc.iceConnectionState === 'completed';
    if (!iceOk || remoteEl.videoWidth <= 0 || remoteEl.readyState < 2) return false;
    const hasCounter = (typeof remoteEl.getVideoPlaybackQuality === 'function') || ('webkitDecodedFrameCount' in remoteEl);
    const cnt = readDecodedFrames(remoteEl);
    const now = Date.now();
    if (cnt > remoteFrameState.count) {
      remoteFrameState.count = cnt;
      remoteFrameState.advancedAt = now;
    }
    if (!hasCounter) return !remoteEl.paused;
    return remoteFrameState.count > 0 && (now - remoteFrameState.advancedAt < 3500);
  }

  function updateFallbackVisibility() {
    const remoteEl = document.getElementById('remote');
    const fbEl = document.getElementById('remote-fallback');
    if (!remoteEl || !fbEl) return;
    const nativeHasFrame = isOneToOneNativeVideoActive();
    const hasRecentRelay = (Date.now() - lastRelayReceivedAt < 5000) && Boolean(fbEl.getAttribute('src'));
    if (nativeHasFrame) {
      remoteEl.style.opacity = '1';
      fbEl.style.display = 'none';
    } else if (hasRecentRelay) {
      remoteEl.style.opacity = '0';
      fbEl.style.display = 'block';
    } else {
      remoteEl.style.opacity = '1';
      fbEl.style.display = 'none';
    }
  }

  function playRemoteVideoSafely() {
    const remoteEl = document.getElementById('remote');
    if (!remoteEl || !remoteStream) return;
    remoteEl.play().catch(() => {
      if (!remoteEl.muted) {
        remoteEl.muted = true;
        remoteEl.play().catch(() => {});
      }
    });
  }

  function bindRemoteVideoElement() {
    const remoteEl = document.getElementById('remote');
    if (!remoteEl || !remoteStream) return;
    if (remoteEl.srcObject !== remoteStream) {
      remoteEl.srcObject = remoteStream;
    }
    remoteEl.onloadedmetadata = () => {
      playRemoteVideoSafely();
      updateFallbackVisibility();
    };
    remoteEl.onloadeddata = () => {
      playRemoteVideoSafely();
      updateFallbackVisibility();
    };
    remoteEl.onplaying = () => {
      updateFallbackVisibility();
      if (isOneToOneNativeVideoActive()) {
        reportStatus('WebRTC P2P加密视频中 (' + remoteEl.videoWidth + 'x' + remoteEl.videoHeight + ')');
      }
    };
    remoteEl.onresize = () => {
      updateFallbackVisibility();
      if (isOneToOneNativeVideoActive()) {
        reportStatus('WebRTC P2P加密视频中 (' + remoteEl.videoWidth + 'x' + remoteEl.videoHeight + ')');
      }
      playRemoteVideoSafely();
    };
    playRemoteVideoSafely();
  }

  function attachRemoteTrack(track, streams) {
    if (!remoteStream) {
      remoteStream = new MediaStream();
    }
    const addTrackIfMissing = (t) => {
      if (!t) return;
      if (!remoteStream.getTracks().some(existing => existing.id === t.id)) {
        remoteStream.addTrack(t);
      }
      t.onunmute = () => {
        bindRemoteVideoElement();
        updateFallbackVisibility();
        if (t.kind === 'video') {
          reportStatus('已收到对方视频流，正在解码渲染...');
        }
      };
    };
    if (streams && streams[0]) {
      streams[0].getTracks().forEach(addTrackIfMissing);
    }
    addTrackIfMissing(track);
    bindRemoteVideoElement();
    if (remoteStream.getVideoTracks().length > 0) {
      reportStatus('已接入对方音视频轨道');
    } else if (remoteStream.getAudioTracks().length > 0) {
      reportStatus(lastMediaType === 'video' ? '音频已连通，正在等待对方视频画面...' : 'WebRTC 端到端加密语音通话中');
    }
  }

  function startRemoteWatchdog() {
    if (watchdogTimer) return;
    watchdogTimer = setInterval(() => {
      if (!pc) return;
      syncLocalVideoPreview();
      const remoteEl = document.getElementById('remote');
      if (remoteEl && remoteStream && remoteStream.getTracks().length > 0) {
        if (remoteEl.srcObject !== remoteStream) {
          bindRemoteVideoElement();
        } else if (remoteEl.paused) {
          playRemoteVideoSafely();
        }
        updateFallbackVisibility();
        if (isOneToOneNativeVideoActive()) {
          reportStatus('WebRTC P2P加密视频中 (' + remoteEl.videoWidth + 'x' + remoteEl.videoHeight + ')');
        }
      } else {
        updateFallbackVisibility();
      }
    }, 800);
  }

  function captureAndPostOneToOneRelayFrame() {
    if (relayCaptureBusy || !localStream || desiredCamOff) return;
    const track = localStream.getVideoTracks()[0];
    if (!track || track.readyState !== 'live') return;
    if (!relayCanvas) {
      relayCanvas = document.createElement('canvas');
      relayCanvas.width = 320;
      relayCanvas.height = 240;
    }
    const ctx = relayCanvas.getContext('2d');
    if (!ctx) return;
    const localEl = document.getElementById('local');
    const capEl = document.getElementById('relay-capture');
    const srcEl = (localEl && localEl.videoWidth > 0 && localEl.readyState >= 2) ? localEl : capEl;
    if (srcEl) {
      if (srcEl.srcObject !== localStream) {
        srcEl.srcObject = localStream;
        srcEl.play().catch(() => {});
      }
      if (srcEl.videoWidth > 0 && srcEl.readyState >= 2) {
        ctx.drawImage(srcEl, 0, 0, 320, 240);
        const dataUrl = relayCanvas.toDataURL('image/jpeg', 0.52);
        if (window.HearthNativeCall && window.HearthNativeCall.postMediaFrame) {
          window.HearthNativeCall.postMediaFrame('video', dataUrl);
        }
        return;
      }
    }
    if (typeof ImageCapture !== 'undefined') {
      try {
        if (!relayImageCapture || relayImageCapture.track !== track) {
          relayImageCapture = new ImageCapture(track);
        }
        relayCaptureBusy = true;
        relayImageCapture.grabFrame().then((bitmap) => {
          ctx.drawImage(bitmap, 0, 0, 320, 240);
          if (bitmap.close) bitmap.close();
          const dataUrl = relayCanvas.toDataURL('image/jpeg', 0.52);
          if (window.HearthNativeCall && window.HearthNativeCall.postMediaFrame) {
            window.HearthNativeCall.postMediaFrame('video', dataUrl);
          }
        }).catch(() => {
          relayImageCapture = null;
        }).finally(() => {
          relayCaptureBusy = false;
        });
      } catch (e) {
        relayCaptureBusy = false;
      }
    }
  }

  function startOneToOneRelayPump() {
    if (relayTimer) return;
    relayTimer = setInterval(() => {
      if (lastMediaType !== 'video' || desiredCamOff || !localStream || !localStream.getVideoTracks().length) return;
      if (!pc) return;
      if (isCaller && !peerSignaledAccepted && !pc.remoteDescription) return;
      if (isOneToOneNativeVideoActive()) {
        updateFallbackVisibility();
        return;
      }
      const iceState = pc.iceConnectionState;
      const needFallback = (iceState === 'failed' || iceState === 'disconnected') ||
        (callStartedAt > 0 && (Date.now() - callStartedAt > 1000));
      if (!needFallback) return;
      captureAndPostOneToOneRelayFrame();
    }, 170);
  }

  function stopOneToOneRelayPump() {
    if (relayTimer) {
      clearInterval(relayTimer);
      relayTimer = null;
    }
    if (watchdogTimer) {
      clearInterval(watchdogTimer);
      watchdogTimer = null;
    }
    relayImageCapture = null;
    relayCaptureBusy = false;
    remoteFrameState = { count: 0, advancedAt: 0 };
    const capEl = document.getElementById('relay-capture');
    if (capEl) capEl.srcObject = null;
  }

  async function ensurePc(mediaType) {
    lastMediaType = mediaType || 'video';
    if (pc) return pc;
    if (pcPromise) return pcPromise;
    pcPromise = (async () => {
      await acquireLocalMedia(lastMediaType);
      if (!callStartedAt) callStartedAt = Date.now();
      startOneToOneRelayPump();
      startRemoteWatchdog();
      const created = new RTCPeerConnection({
        iceServers: [
          { urls: 'stun:stun.cloudflare.com:3478' },
          { urls: 'stun:stun.miwifi.com:3478' },
          { urls: 'stun:stun.qq.com:3478' },
          { urls: 'stun:stun.l.google.com:19302' }
        ],
        bundlePolicy: 'max-bundle',
        rtcpMuxPolicy: 'require'
      });
      let hasAudio = false;
      let hasVideo = false;
      if (localStream) {
        localStream.getTracks().forEach(t => {
          created.addTrack(t, localStream);
          if (t.kind === 'audio') hasAudio = true;
          if (t.kind === 'video') hasVideo = true;
        });
      }
      if (!hasAudio) {
        try { created.addTransceiver('audio', { direction: 'recvonly' }); } catch (e) {}
      }
      if (lastMediaType === 'video' && !hasVideo) {
        try { created.addTransceiver('video', { direction: 'recvonly' }); } catch (e) {}
      }
      created.ontrack = (e) => {
        attachRemoteTrack(e.track, e.streams);
      };
      created.oniceconnectionstatechange = async () => {
        const st = created.iceConnectionState;
        if (st === 'checking') {
          reportStatus('正在建立音视频 P2P 通道...');
        } else if (st === 'connected' || st === 'completed') {
          iceRestartAttempted = false;
          const remoteEl = document.getElementById('remote');
          if (remoteEl && remoteEl.videoWidth > 0) {
            reportStatus('WebRTC P2P加密视频中 (' + remoteEl.videoWidth + 'x' + remoteEl.videoHeight + ')');
          } else if (remoteStream && remoteStream.getVideoTracks().length > 0) {
            bindRemoteVideoElement();
            reportStatus('P2P已连通，正在等待首帧画面...');
          } else if (lastMediaType === 'video') {
            reportStatus('通话已连通，正在加载视频流...');
          } else {
            reportStatus('WebRTC 端到端加密语音通话中');
          }
        } else if (st === 'failed') {
          if (isCaller && !iceRestartAttempted) {
            iceRestartAttempted = true;
            reportStatus('P2P穿透受限，正尝试重连并启用加密中继...');
            try {
              created.restartIce();
              makingOffer = true;
              const offer = await created.createOffer({ iceRestart: true });
              await created.setLocalDescription(offer);
              if (window.HearthNativeCall) {
                window.HearthNativeCall.postOffer(offer.sdp, lastMediaType);
              }
            } catch (err) {
              reportStatus('P2P受限 · 已切加密WS中继画面');
            } finally {
              makingOffer = false;
            }
          } else {
            reportStatus('P2P受限 · 已切加密WS中继画面');
          }
        }
      };
      created.onicecandidate = (e) => {
        if (e.candidate && window.HearthNativeCall) {
          window.HearthNativeCall.postIce(JSON.stringify(e.candidate));
        }
      };
      pc = created;
      return created;
    })();
    try {
      return await pcPromise;
    } finally {
      pcPromise = null;
    }
  }

  async function flushPendingIce(p) {
    const queued = pendingIce.slice();
    pendingIce = [];
    for (const c of queued) {
      try {
        await p.addIceCandidate(c);
      } catch (e) {}
    }
  }

  window.hearthPrepareCallerPreview = async function(mediaType) {
    try {
      isCaller = true;
      lastMediaType = mediaType || 'video';
      reportStatus('正在开启本地摄像头，等待对方接听...');
      await acquireLocalMedia(lastMediaType);
      reportStatus('正在呼叫对方，等待对方接听...');
    } catch (e) {
      reportNotice('音视频预览异常：' + (e && e.message ? e.message : '请检查权限'));
    }
  };

  window.hearthNotifyCalleeReady = async function(mediaType) {
    try {
      isCaller = false;
      lastMediaType = mediaType || 'video';
      reportStatus('正在开启本地摄像头并通知对方...');
      await ensurePc(lastMediaType);
      if (window.HearthNativeCall && window.HearthNativeCall.onCalleeMediaReady) {
        window.HearthNativeCall.onCalleeMediaReady();
      }
      reportStatus('已接听，正在建立音视频通道...');
    } catch (e) {
      reportNotice('接听初始化失败：' + (e && e.message ? e.message : '请检查权限'));
    }
  };

  window.hearthStartCaller = async function(mediaType) {
    try {
      isCaller = true;
      peerSignaledAccepted = true;
      callStartedAt = Date.now();
      reportStatus('对方已接听，正在发起音视频连接...');
      const p = await ensurePc(mediaType);
      if (p.signalingState !== 'stable') return;
      makingOffer = true;
      const offer = await p.createOffer();
      await p.setLocalDescription(offer);
      if (window.HearthNativeCall) {
        window.HearthNativeCall.postOffer(offer.sdp, mediaType);
      }
      reportStatus('已发送音视频邀请，等待通道握手...');
    } catch (e) {
      reportNotice('音视频启动失败：' + (e && e.message ? e.message : '请检查网络或设备'));
    } finally {
      makingOffer = false;
    }
  };

  window.hearthHandleOffer = async function(sdp, mediaType) {
    try {
      peerSignaledAccepted = true;
      if (!callStartedAt) callStartedAt = Date.now();
      reportStatus('正在应答音视频通道...');
      const p = await ensurePc(mediaType);
      if (p.signalingState !== 'stable' || makingOffer) {
        if (isCaller) return;
        await p.setLocalDescription({ type: 'rollback' });
      }
      await p.setRemoteDescription({ type: 'offer', sdp: sdp });
      await flushPendingIce(p);
      const ans = await p.createAnswer();
      await p.setLocalDescription(ans);
      if (window.HearthNativeCall) {
        window.HearthNativeCall.postAnswer(ans.sdp);
      }
    } catch (e) {
      reportNotice('音视频应答失败：' + (e && e.message ? e.message : '信令异常'));
    }
  };

  window.hearthHandleAnswer = async function(sdp) {
    try {
      if (!pc) return;
      if (pc.signalingState !== 'have-local-offer') return;
      await pc.setRemoteDescription({ type: 'answer', sdp: sdp });
      await flushPendingIce(pc);
    } catch (e) {
      reportNotice('远端应答异常：' + (e && e.message ? e.message : '信令同步失败'));
    }
  };

  window.hearthHandleIce = async function(raw) {
    try {
      const c = JSON.parse(raw);
      if (!pc || !pc.remoteDescription) {
        pendingIce.push(c);
      } else {
        await pc.addIceCandidate(c);
      }
    } catch (e) {}
  };

  window.hearthHandleMediaFrame = function(kind, payload) {
    if (kind !== 'video' || !payload) return;
    lastRelayReceivedAt = Date.now();
    const fbEl = document.getElementById('remote-fallback');
    if (fbEl) {
      fbEl.src = payload;
    }
    updateFallbackVisibility();
    if (!isOneToOneNativeVideoActive()) {
      reportStatus('加密中继视频通话中');
    }
  };

  window.hearthSetMuted = function(muted) {
    desiredMicMuted = Boolean(muted);
    syncLocalVideoPreview();
  };

  window.hearthSetCameraOff = function(off) {
    desiredCamOff = Boolean(off);
    syncLocalVideoPreview();
  };

  window.hearthCloseCall = function() {
    stopOneToOneRelayPump();
    try { if (pc) pc.close(); } catch(e) {}
    try { if (localStream) localStream.getTracks().forEach(t => t.stop()); } catch(e) {}
    const localEl = document.getElementById('local');
    if (localEl) { localEl.srcObject = null; localEl.style.display = 'none'; }
    const remoteEl = document.getElementById('remote');
    if (remoteEl) { remoteEl.srcObject = null; remoteEl.muted = false; }
    const fbEl = document.getElementById('remote-fallback');
    if (fbEl) { fbEl.removeAttribute('src'); fbEl.style.display = 'none'; }
    pc = null; pcPromise = null; localStream = null; localMediaPromise = null; remoteStream = null; pendingIce = [];
    isCaller = false; makingOffer = false; iceRestartAttempted = false;
    desiredMicMuted = false; desiredCamOff = false;
    callStartedAt = 0; lastRelayReceivedAt = 0; peerSignaledAccepted = false;
  };
</script>
</body>
</html>
"""

internal const val MULTI_PARTY_VIDEO_HTML = """
<!DOCTYPE html>
<html>
<head>
<meta charset="utf-8" />
<meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=1,user-scalable=no" />
<style>
  * { box-sizing:border-box; }
  html, body { margin:0; padding:0; width:100%; height:100%; background:#0B111E; font-family:sans-serif; overflow:auto; }
  #relay-capture { position:fixed; left:0; top:0; width:64px; height:48px; opacity:0.002; pointer-events:none; z-index:0; }
  #grid { display:grid; grid-template-columns:repeat(2, minmax(0, 1fr)); gap:8px; padding:8px; width:100%; min-height:100%; align-content:start; }
  .tile { position:relative; background:#151F32; border:1px solid #24324D; border-radius:10px; overflow:hidden; aspect-ratio:4/3; }
  .tile video { position:absolute; inset:0; width:100%; height:100%; object-fit:cover; display:block; background:transparent; z-index:1; transform:translateZ(0); }
  .tile .fallback-img { position:absolute; inset:0; width:100%; height:100%; object-fit:cover; display:none; z-index:2; background:#151F32; }
  .tile[data-tile-id="__local__"] video { transform:scaleX(-1) translateZ(0); }
  .ph { position:absolute; inset:0; display:flex; flex-direction:column; align-items:center; justify-content:center; gap:6px; color:#94A3B8; font-size:26px; font-weight:700; background:#151F32; z-index:3; }
  .ph-sub { font-size:11px; font-weight:500; color:#94A3B8; }
  .lbl { position:absolute; left:6px; right:6px; bottom:6px; display:flex; justify-content:space-between; align-items:center; gap:6px; color:#F8FAFC; font-size:11px; font-weight:600; text-shadow:0 1px 3px rgba(0,0,0,0.9); z-index:4; background:rgba(11,17,30,0.58); padding:3px 7px; border-radius:6px; }
</style>
</head>
<body>
<video id="relay-capture" autoplay playsinline webkit-playsinline muted></video>
<div id="grid"></div>
<script>
  let myId = '';
  let myName = '我';
  let localStream = null;
  let localStreamPromise = null;
  let desiredMicMuted = false;
  let desiredCamOff = false;
  let participants = [];
  const peers = new Map();
  const peerFirstSeenAt = new Map();
  const earlyIceByPeer = new Map();
  const fallbackFramesByPeer = new Map();
  const decodedFrameTracker = new Map();
  let syncQueue = Promise.resolve();
  let relayTimer = null;
  let watchdogTimer = null;
  let relayCanvas = null;
  let relayImageCapture = null;
  let relayCaptureBusy = false;

  function reportNotice(msg) {
    try {
      if (window.HearthMultiVideo && window.HearthMultiVideo.onMediaError) {
        window.HearthMultiVideo.onMediaError(msg || '');
      }
    } catch (e) {}
  }

  function applyLocalTrackPrefs() {
    if (!localStream) return;
    localStream.getAudioTracks().forEach(t => { t.enabled = !desiredMicMuted; });
    localStream.getVideoTracks().forEach(t => { t.enabled = !desiredCamOff; });
    const capEl = document.getElementById('relay-capture');
    if (capEl) {
      if (capEl.srcObject !== localStream) capEl.srcObject = localStream;
      if (!desiredCamOff && localStream.getVideoTracks().length > 0) capEl.play().catch(() => {});
    }
  }

  async function ensureLocalStream() {
    if (localStream) {
      applyLocalTrackPrefs();
      return localStream;
    }
    if (localStreamPromise) return localStreamPromise;
    localStreamPromise = (async () => {
      let warn = '';
      try {
        localStream = await navigator.mediaDevices.getUserMedia({
          audio: true,
          video: { facingMode: 'user', width: { ideal: 640 }, height: { ideal: 480 } }
        });
      } catch (e1) {
        try {
          localStream = await navigator.mediaDevices.getUserMedia({ audio: true, video: true });
        } catch (e2) {
          try {
            localStream = await navigator.mediaDevices.getUserMedia({ audio: true, video: false });
            warn = '未检测到可用摄像头，已切换为接收对方视频 + 语音模式';
          } catch (e3) {
            localStream = null;
            warn = '未授予摄像头/麦克风权限，当前仅观看其他成员画面';
          }
        }
      }
      reportNotice(warn);
      applyLocalTrackPrefs();
      startMultiRelayPump();
      return localStream;
    })();
    try {
      return await localStreamPromise;
    } finally {
      localStreamPromise = null;
    }
  }

  function readMultiDecodedFrames(v) {
    if (!v) return 0;
    try {
      if (typeof v.getVideoPlaybackQuality === 'function') {
        const q = v.getVideoPlaybackQuality();
        if (q && typeof q.totalVideoFrames === 'number') return q.totalVideoFrames;
      }
    } catch (e) {}
    return typeof v.webkitDecodedFrameCount === 'number' ? v.webkitDecodedFrameCount : 0;
  }

  function isMultiPeerNativeActive(peerId, v, entry) {
    if (!v || !entry) return false;
    const iceOk = entry.pc.iceConnectionState === 'connected' || entry.pc.iceConnectionState === 'completed';
    if (!iceOk || v.videoWidth <= 0 || v.readyState < 2) return false;
    const hasCounter = (typeof v.getVideoPlaybackQuality === 'function') || ('webkitDecodedFrameCount' in v);
    const cnt = readMultiDecodedFrames(v);
    const now = Date.now();
    const st = decodedFrameTracker.get(peerId) || { count: 0, advancedAt: 0 };
    if (cnt > st.count) {
      st.count = cnt;
      st.advancedAt = now;
    }
    decodedFrameTracker.set(peerId, st);
    if (!hasCounter) return !v.paused;
    return st.count > 0 && (now - st.advancedAt < 3500);
  }

  function startMultiRelayPump() {
    if (!watchdogTimer) {
      watchdogTimer = setInterval(() => {
        if (!myId || !participants.length) return;
        const grid = document.getElementById('grid');
        if (grid) {
          Array.from(grid.children).forEach(tile => {
            const v = tile.querySelector('video');
            if (v && v.srcObject && v.paused) {
              playTileVideo(v);
            }
          });
        }
        renderGrid();
        const now = Date.now();
        participants.forEach(p => {
          if (p.memberId === myId) return;
          const seenAt = peerFirstSeenAt.get(p.memberId) || now;
          if (!peers.has(p.memberId) && (now - seenAt > 1800)) {
            initiateOfferToPeer(p.memberId, p.joinedAt || 0);
          }
        });
      }, 800);
    }
    if (relayTimer) return;
    relayTimer = setInterval(() => {
      if (!myId || !localStream || desiredCamOff || !localStream.getVideoTracks().length) return;
      if (!window.HearthMultiVideo || !window.HearthMultiVideo.postRoomMediaFrame) return;
      const grid = document.getElementById('grid');
      const needPeers = [];
      participants.forEach(p => {
        if (p.memberId === myId) return;
        const entry = peers.get(p.memberId);
        const tile = grid ? Array.from(grid.children).find(el => el.dataset && el.dataset.tileId === p.memberId) : null;
        const v = tile ? tile.querySelector('video') : null;
        const nativeOk = isMultiPeerNativeActive(p.memberId, v, entry);
        const stalled = !entry || entry.pc.iceConnectionState === 'failed' || entry.pc.iceConnectionState === 'disconnected' || (Date.now() - (entry.joinedAt || 0) > 1000);
        if (!nativeOk && stalled) needPeers.push(p.memberId);
      });
      if (!needPeers.length) return;

      const track = localStream.getVideoTracks()[0];
      if (!track || track.readyState !== 'live') return;
      if (!relayCanvas) {
        relayCanvas = document.createElement('canvas');
        relayCanvas.width = 320;
        relayCanvas.height = 240;
      }
      const ctx = relayCanvas.getContext('2d');
      if (!ctx) return;

      const localTile = grid ? Array.from(grid.children).find(el => el.dataset && el.dataset.tileId === '__local__') : null;
      const localTileVideo = localTile ? localTile.querySelector('video') : null;
      const capEl = document.getElementById('relay-capture');
      const srcEl = (localTileVideo && localTileVideo.videoWidth > 0 && localTileVideo.readyState >= 2) ? localTileVideo : capEl;
      if (srcEl) {
        if (srcEl.srcObject !== localStream) {
          srcEl.srcObject = localStream;
          srcEl.play().catch(() => {});
        }
        if (srcEl.videoWidth > 0 && srcEl.readyState >= 2) {
          ctx.drawImage(srcEl, 0, 0, 320, 240);
          const dataUrl = relayCanvas.toDataURL('image/jpeg', 0.48);
          needPeers.forEach(pid => {
            window.HearthMultiVideo.postRoomMediaFrame(pid, 'video', dataUrl);
          });
          return;
        }
      }
      if (!relayCaptureBusy && typeof ImageCapture !== 'undefined') {
        try {
          if (!relayImageCapture || relayImageCapture.track !== track) {
            relayImageCapture = new ImageCapture(track);
          }
          relayCaptureBusy = true;
          relayImageCapture.grabFrame().then((bitmap) => {
            ctx.drawImage(bitmap, 0, 0, 320, 240);
            if (bitmap.close) bitmap.close();
            const dataUrl = relayCanvas.toDataURL('image/jpeg', 0.48);
            needPeers.forEach(pid => {
              if (window.HearthMultiVideo) {
                window.HearthMultiVideo.postRoomMediaFrame(pid, 'video', dataUrl);
              }
            });
          }).catch(() => {
            relayImageCapture = null;
          }).finally(() => {
            relayCaptureBusy = false;
          });
        } catch (e) {
          relayCaptureBusy = false;
        }
      }
    }, 180);
  }

  function stopMultiRelayPump() {
    if (relayTimer) {
      clearInterval(relayTimer);
      relayTimer = null;
    }
    if (watchdogTimer) {
      clearInterval(watchdogTimer);
      watchdogTimer = null;
    }
    relayImageCapture = null;
    relayCaptureBusy = false;
    decodedFrameTracker.clear();
    const capEl = document.getElementById('relay-capture');
    if (capEl) capEl.srcObject = null;
  }

  function createPeer(peerId, serverJoinedAt) {
    if (peers.has(peerId)) return peers.get(peerId);
    const pc = new RTCPeerConnection({
      iceServers: [
        { urls: 'stun:stun.cloudflare.com:3478' },
        { urls: 'stun:stun.miwifi.com:3478' },
        { urls: 'stun:stun.qq.com:3478' },
        { urls: 'stun:stun.l.google.com:19302' }
      ],
      bundlePolicy: 'max-bundle',
      rtcpMuxPolicy: 'require'
    });
    const earlyIce = earlyIceByPeer.get(peerId) || [];
    earlyIceByPeer.delete(peerId);
    const entry = {
      pc,
      pendingIce: earlyIce.slice(),
      stream: new MediaStream(),
      makingOffer: false,
      iceRestartAttempted: false,
      connText: '连接中...',
      joinedAt: Date.now(),
      serverJoinedAt: serverJoinedAt || 0
    };
    let hasAudio = false;
    let hasVideo = false;
    if (localStream) {
      localStream.getTracks().forEach(t => {
        pc.addTrack(t, localStream);
        if (t.kind === 'audio') hasAudio = true;
        if (t.kind === 'video') hasVideo = true;
      });
    }
    if (!hasAudio) {
      try { pc.addTransceiver('audio', { direction: 'recvonly' }); } catch (e) {}
    }
    if (!hasVideo) {
      try { pc.addTransceiver('video', { direction: 'recvonly' }); } catch (e) {}
    }
    pc.ontrack = (e) => {
      const addTrack = (t) => {
        if (!t) return;
        if (!entry.stream.getTracks().some(ex => ex.id === t.id)) {
          entry.stream.addTrack(t);
        }
        t.onunmute = () => {
          renderGrid();
        };
      };
      if (e.streams && e.streams[0]) {
        e.streams[0].getTracks().forEach(addTrack);
      }
      addTrack(e.track);
      renderGrid();
    };
    pc.oniceconnectionstatechange = async () => {
      const st = pc.iceConnectionState;
      if (st === 'checking') {
        entry.connText = '连接中...';
      } else if (st === 'connected' || st === 'completed') {
        entry.iceRestartAttempted = false;
        entry.connText = 'P2P连通';
      } else if (st === 'failed') {
        if (myId && myId < peerId && !entry.iceRestartAttempted) {
          entry.iceRestartAttempted = true;
          entry.connText = '重连中...';
          try {
            pc.restartIce();
            entry.makingOffer = true;
            const offer = await pc.createOffer({ iceRestart: true });
            await pc.setLocalDescription(offer);
            if (window.HearthMultiVideo) {
              window.HearthMultiVideo.postRoomOffer(peerId, offer.sdp, 'video');
            }
          } catch (err) {
            entry.connText = 'WS中继';
          } finally {
            entry.makingOffer = false;
          }
        } else {
          entry.connText = 'WS中继';
        }
      } else if (st === 'disconnected') {
        entry.connText = '重连中...';
      }
      renderGrid();
    };
    pc.onicecandidate = (e) => {
      if (e.candidate && window.HearthMultiVideo) {
        window.HearthMultiVideo.postRoomIce(peerId, JSON.stringify(e.candidate));
      }
    };
    peers.set(peerId, entry);
    return entry;
  }

  function initiateOfferToPeer(peerId, serverJoinedAt) {
    syncQueue = syncQueue.then(async () => {
      if (!myId || peerId === myId || peers.has(peerId)) return;
      await ensureLocalStream();
      const entry = createPeer(peerId, serverJoinedAt);
      if (entry.makingOffer || entry.pc.signalingState !== 'stable') return;
      try {
        entry.makingOffer = true;
        const offer = await entry.pc.createOffer();
        await entry.pc.setLocalDescription(offer);
        if (window.HearthMultiVideo) {
          window.HearthMultiVideo.postRoomOffer(peerId, offer.sdp, 'video');
        }
      } catch (e) {
      } finally {
        entry.makingOffer = false;
      }
      renderGrid();
    }).catch(() => {});
  }

  function playTileVideo(v) {
    if (!v) return;
    v.play().catch(() => {
      if (!v.muted) {
        v.muted = true;
        v.play().catch(() => {});
      }
    });
  }

  function ensureTileElement(grid, tileId) {
    let tile = Array.from(grid.children).find(el => el.dataset && el.dataset.tileId === tileId);
    if (!tile) {
      tile = document.createElement('div');
      tile.className = 'tile';
      tile.dataset.tileId = tileId;

      const v = document.createElement('video');
      v.autoplay = true;
      v.playsInline = true;
      v.setAttribute('webkit-playsinline', '');
      v.onloadedmetadata = () => { playTileVideo(v); renderGrid(); };
      v.onloadeddata = () => { playTileVideo(v); renderGrid(); };
      v.onplaying = () => { renderGrid(); };
      v.onresize = () => { playTileVideo(v); renderGrid(); };

      const fbImg = document.createElement('img');
      fbImg.className = 'fallback-img';
      fbImg.alt = '';

      const ph = document.createElement('div');
      ph.className = 'ph';
      const phChar = document.createElement('div');
      phChar.className = 'ph-char';
      const phSub = document.createElement('div');
      phSub.className = 'ph-sub';
      ph.appendChild(phChar);
      ph.appendChild(phSub);

      const lbl = document.createElement('div');
      lbl.className = 'lbl';
      const nameSpan = document.createElement('span');
      nameSpan.className = 'lbl-name';
      const stateSpan = document.createElement('span');
      stateSpan.className = 'lbl-state';
      lbl.appendChild(nameSpan);
      lbl.appendChild(stateSpan);

      tile.appendChild(v);
      tile.appendChild(fbImg);
      tile.appendChild(ph);
      tile.appendChild(lbl);
      grid.appendChild(tile);
    }
    return tile;
  }

  function renderGrid() {
    const grid = document.getElementById('grid');
    if (!grid) return;
    const expectedIds = new Set(['__local__']);

    const localTile = ensureTileElement(grid, '__local__');
    const localV = localTile.querySelector('video');
    const localPh = localTile.querySelector('.ph');
    const localHasVideo = Boolean(localStream && localStream.getVideoTracks().length > 0 && !desiredCamOff);
    localV.muted = true;
    if (localStream && localV.srcObject !== localStream) {
      localV.srcObject = localStream;
      localV.play().catch(() => {});
    }
    localV.style.opacity = localHasVideo ? '1' : '0';
    localPh.style.display = localHasVideo ? 'none' : 'flex';
    localPh.querySelector('.ph-char').textContent = (myName || '我').slice(0, 1);
    localPh.querySelector('.ph-sub').textContent = desiredCamOff ? '摄像头已关' : (localStream ? '语音接入中' : '等待本地采集');
    localTile.querySelector('.lbl-name').textContent = (myName || '我') + '（我）';
    localTile.querySelector('.lbl-state').textContent = desiredMicMuted ? '静音' : '麦开';

    participants.forEach(p => {
      if (p.memberId === myId) return;
      expectedIds.add(p.memberId);
      const entry = peers.get(p.memberId);
      const tile = ensureTileElement(grid, p.memberId);
      const v = tile.querySelector('video');
      const fbImg = tile.querySelector('.fallback-img');
      const ph = tile.querySelector('.ph');

      const hasLiveTrack = Boolean(
        entry &&
        entry.stream &&
        entry.stream.getVideoTracks().some(t => t.readyState === 'live') &&
        !p.camOff
      );
      const hasAnyTrack = Boolean(entry && entry.stream && entry.stream.getTracks().length > 0);
      if (entry && entry.stream && hasAnyTrack && v.srcObject !== entry.stream) {
        v.srcObject = entry.stream;
        playTileVideo(v);
      }
      const hasNativeRendered = isMultiPeerNativeActive(p.memberId, v, entry);
      const fbRec = fallbackFramesByPeer.get(p.memberId);
      const hasFreshFallback = Boolean(!p.camOff && fbRec && fbRec.src && (Date.now() - fbRec.at < 5000));
      if (hasFreshFallback && !hasNativeRendered) {
        if (fbImg.src !== fbRec.src) fbImg.src = fbRec.src;
        fbImg.style.display = 'block';
      } else {
        fbImg.style.display = 'none';
      }
      v.style.opacity = hasNativeRendered ? '1' : '0';
      ph.style.display = (hasNativeRendered || hasFreshFallback) ? 'none' : 'flex';
      ph.querySelector('.ph-char').textContent = (p.displayName || '家').slice(0, 1);
      ph.querySelector('.ph-sub').textContent = p.camOff
        ? '摄像头已关'
        : (entry && entry.connText ? entry.connText : '等待对方画面...');

      tile.querySelector('.lbl-name').textContent = p.displayName || '家人';
      const stateParts = [p.micMuted ? '静音' : '麦开'];
      if (hasNativeRendered) stateParts.push('P2P高清');
      else if (hasFreshFallback) stateParts.push('WS中继');
      else if (entry && entry.connText) stateParts.push(entry.connText);
      tile.querySelector('.lbl-state').textContent = stateParts.join(' · ');
    });

    Array.from(grid.children).forEach(el => {
      const tid = el.dataset ? el.dataset.tileId : null;
      if (!expectedIds.has(tid)) {
        const v = el.querySelector('video');
        if (v) v.srcObject = null;
        el.remove();
      }
    });
  }

  async function flushEntryIce(entry) {
    const queued = entry.pendingIce.slice();
    entry.pendingIce = [];
    for (const c of queued) {
      try { await entry.pc.addIceCandidate(c); } catch (err) {}
    }
  }

  window.hearthSetSelf = function(selfId, selfName) {
    if (selfId) myId = selfId;
    if (selfName) myName = selfName;
  };

  window.hearthSyncRoom = function(selfId, selfName, participantsJson) {
    myId = selfId;
    myName = selfName || '我';
    participants = JSON.parse(participantsJson || '[]');
    syncQueue = syncQueue.then(async () => {
      await ensureLocalStream();
      const activeById = new Map();
      participants.forEach(p => activeById.set(p.memberId, p));
      for (const [pid, entry] of peers.entries()) {
        const activePeer = activeById.get(pid);
        const sessionReset = Boolean(activePeer && activePeer.joinedAt && entry.serverJoinedAt && activePeer.joinedAt !== entry.serverJoinedAt);
        if (!activePeer || sessionReset) {
          try { entry.pc.close(); } catch (e) {}
          peers.delete(pid);
          earlyIceByPeer.delete(pid);
          if (!activePeer) {
            peerFirstSeenAt.delete(pid);
            fallbackFramesByPeer.delete(pid);
          }
        }
      }
      for (const p of participants) {
        if (p.memberId === myId) continue;
        if (!peerFirstSeenAt.has(p.memberId)) {
          peerFirstSeenAt.set(p.memberId, Date.now());
        }
        if (!peers.has(p.memberId) && myId < p.memberId) {
          const entry = createPeer(p.memberId, p.joinedAt || 0);
          try {
            entry.makingOffer = true;
            const offer = await entry.pc.createOffer();
            await entry.pc.setLocalDescription(offer);
            if (window.HearthMultiVideo) {
              window.HearthMultiVideo.postRoomOffer(p.memberId, offer.sdp, 'video');
            }
          } catch (e) {
          } finally {
            entry.makingOffer = false;
          }
        }
      }
      renderGrid();
    }).catch(() => {
      renderGrid();
    });
  };

  window.hearthRoomOffer = function(peerId, sdp) {
    syncQueue = syncQueue.then(async () => {
      try {
        await ensureLocalStream();
        const pInfo = participants.find(x => x.memberId === peerId);
        const entry = createPeer(peerId, pInfo ? (pInfo.joinedAt || 0) : 0);
        if (pInfo && pInfo.joinedAt && !entry.serverJoinedAt) {
          entry.serverJoinedAt = pInfo.joinedAt;
        }
        const polite = Boolean(myId && myId < peerId);
        const collision = entry.makingOffer || entry.pc.signalingState !== 'stable';
        if (collision) {
          if (!polite) return;
          await entry.pc.setLocalDescription({ type: 'rollback' });
        }
        await entry.pc.setRemoteDescription({ type: 'offer', sdp: sdp });
        await flushEntryIce(entry);
        const ans = await entry.pc.createAnswer();
        await entry.pc.setLocalDescription(ans);
        if (window.HearthMultiVideo) {
          window.HearthMultiVideo.postRoomAnswer(peerId, ans.sdp);
        }
        renderGrid();
      } catch (e) {
        reportNotice('视频房间接入失败：' + (e && e.message ? e.message : '信令同步异常'));
      }
    }).catch(() => {});
  };

  window.hearthRoomAnswer = async function(peerId, sdp) {
    try {
      const entry = peers.get(peerId);
      if (!entry || entry.pc.signalingState !== 'have-local-offer') return;
      await entry.pc.setRemoteDescription({ type: 'answer', sdp: sdp });
      await flushEntryIce(entry);
    } catch (e) {}
  };

  window.hearthRoomIce = async function(peerId, raw) {
    try {
      const c = JSON.parse(raw);
      const entry = peers.get(peerId);
      if (!entry) {
        const list = earlyIceByPeer.get(peerId) || [];
        if (list.length < 128) list.push(c);
        earlyIceByPeer.set(peerId, list);
        return;
      }
      if (!entry.pc.remoteDescription) {
        entry.pendingIce.push(c);
      } else {
        await entry.pc.addIceCandidate(c);
      }
    } catch (e) {}
  };

  window.hearthRoomMediaFrame = function(peerId, kind, payload) {
    if (kind !== 'video' || !peerId || !payload) return;
    fallbackFramesByPeer.set(peerId, { src: payload, at: Date.now() });
    const grid = document.getElementById('grid');
    if (!grid) return;
    const tile = Array.from(grid.children).find(el => el.dataset && el.dataset.tileId === peerId);
    if (tile) {
      const fbImg = tile.querySelector('.fallback-img');
      const v = tile.querySelector('video');
      const ph = tile.querySelector('.ph');
      if (fbImg) fbImg.src = payload;
      const entry = peers.get(peerId);
      if (!isMultiPeerNativeActive(peerId, v, entry)) {
        if (fbImg) fbImg.style.display = 'block';
        if (ph) ph.style.display = 'none';
        const st = tile.querySelector('.lbl-state');
        if (st) st.textContent = 'WS中继';
      }
    }
  };

  window.hearthRoomSetMuted = function(muted) {
    desiredMicMuted = Boolean(muted);
    applyLocalTrackPrefs();
    renderGrid();
  };

  window.hearthRoomSetCameraOff = function(off) {
    desiredCamOff = Boolean(off);
    applyLocalTrackPrefs();
    renderGrid();
  };

  window.hearthRoomLeaveAll = function() {
    stopMultiRelayPump();
    for (const entry of peers.values()) { try { entry.pc.close(); } catch (e) {} }
    peers.clear();
    peerFirstSeenAt.clear();
    earlyIceByPeer.clear();
    fallbackFramesByPeer.clear();
    try { if (localStream) localStream.getTracks().forEach(t => t.stop()); } catch (e) {}
    localStream = null;
    localStreamPromise = null;
  };
</script>
</body>
</html>
"""
