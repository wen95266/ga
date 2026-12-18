package com.familychat.core.network

/**
 * Serves a responsive, flat-bordered Web HearthChat SPA at `/` on the local Ktor node.
 * Allows Apple iPhone/iPad Safari & desktop browsers to access:
 *   - E2E encrypted family chat (PBKDF2 + WebCrypto AES-GCM matching CryptoBox.kt)
 *   - Multi-Party Family Video Chat Room (N-way WebRTC mesh with dynamic tile grid)
 *   - Automatic reception & localStorage vault persistence of fallback HTTPS domains
 */
object WebPortalAssets {
    val INDEX_HTML: String = """
<!DOCTYPE html>
<html lang="zh-CN">
<head>
<meta charset="utf-8" />
<meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=1,user-scalable=no,viewport-fit=cover" />
<title>HearthChat · 家庭私密浏览器端</title>
<style>
  :root {
    --bg: #f6f7f5; --card: #ffffff; --border: #e1e5e0; --ink: #111827; --muted: #5d6660;
    --brand: #0f6e63; --brand-soft: #e6f2ef; --mine: #e0f2fe; --danger: #b91c1c;
  }
  * { box-sizing: border-box; -webkit-tap-highlight-color: transparent; }
  html, body { margin:0; padding:0; background:var(--bg); color:var(--ink); font-family:-apple-system,BlinkMacSystemFont,"SF Pro Text","PingFang SC",sans-serif; height:100%; }
  .wrap { max-width:680px; margin:0 auto; min-height:100%; display:flex; flex-direction:column; background:var(--bg); border-left:1px solid var(--border); border-right:1px solid var(--border); }
  .topbar { position:sticky; top:0; z-index:20; background:#fff; border-bottom:1px solid var(--border); padding:12px 16px; display:flex; align-items:center; justify-content:space-between; gap:8px; }
  .brand { font-weight:700; font-size:15px; letter-spacing:-0.01em; display:flex; align-items:center; gap:8px; }
  .brand-sub { font-size:12px; color:var(--muted); font-weight:500; }
  .tabs { display:flex; gap:6px; padding:8px 12px; background:#fff; border-bottom:1px solid var(--border); }
  .tab { flex:1; border:1px solid var(--border); background:#f8faf9; border-radius:8px; padding:8px 10px; font-size:13px; font-weight:600; color:var(--muted); cursor:pointer; white-space:nowrap; }
  .tab.active { background:var(--brand); color:#fff; border-color:var(--brand); }
  .card { background:var(--card); border:1px solid var(--border); border-radius:12px; padding:16px; margin:12px; }
  .field { width:100%; border:1px solid var(--border); background:#fafbfa; border-radius:10px; padding:10px 12px; font-size:14px; margin-top:8px; outline:none; }
  .field:focus { border-color:var(--brand); }
  .btn { width:100%; border:1px solid transparent; border-radius:10px; padding:11px 14px; font-size:13px; font-weight:600; background:var(--brand); color:#fff; margin-top:10px; cursor:pointer; white-space:nowrap; }
  .btn.secondary { background:#f3f5f3; color:var(--ink); border-color:var(--border); }
  .btn.danger { background:var(--danger); color:#fff; }
  .err { color:var(--danger); font-size:12px; margin-top:8px; }
  .guard-bar { display:flex; align-items:center; justify-content:space-between; gap:8px; padding:6px 12px; background:#f8faf9; border-bottom:1px solid var(--border); font-size:11px; color:var(--muted); }
  .guard-actions { display:flex; align-items:center; gap:6px; flex-shrink:0; }
  .btn-mini { border:1px solid var(--border); background:#fff; color:var(--ink); border-radius:6px; padding:4px 8px; font-size:11px; font-weight:600; cursor:pointer; }
  .btn-mini.danger { color:var(--danger); border-color:#fecaca; }
  .msgs { flex:1; overflow-y:auto; padding:12px 14px; display:flex; flex-direction:column; gap:10px; min-height:52vh; max-height:66vh; -webkit-user-select:none; user-select:none; -webkit-touch-callout:none; }
  .bubble { max-width:82%; padding:10px 13px; border-radius:12px; background:#fff; border:1px solid var(--border); font-size:14px; line-height:1.45; word-break:break-word; -webkit-user-select:none; user-select:none; -webkit-touch-callout:none; }
  .bubble.mine { align-self:flex-end; background:var(--mine); border-color:#7dd3fc; }
  .meta { font-size:11px; color:var(--muted); margin-bottom:4px; font-variant-numeric:tabular-nums; }
  .composer { display:flex; gap:8px; padding:10px 12px calc(10px + env(safe-area-inset-bottom)); background:#fff; border-top:1px solid var(--border); }
  .composer input { flex:1; border:1px solid var(--border); border-radius:10px; padding:10px 12px; font-size:14px; }
  .composer button { border:none; border-radius:10px; background:var(--brand); color:#fff; padding:0 16px; font-weight:600; font-size:13px; white-space:nowrap; cursor:pointer; }
  .video-grid { display:grid; grid-template-columns:repeat(auto-fit,minmax(160px,1fr)); gap:8px; margin-top:10px; }
  .video-tile { position:relative; background:#0f172a; border:1px solid #1e293b; border-radius:10px; overflow:hidden; aspect-ratio:4/3; }
  .video-ph { position:absolute; inset:0; display:flex; flex-direction:column; align-items:center; justify-content:center; gap:4px; color:#94a3b8; font-size:24px; font-weight:700; background:#0f172a; z-index:0; }
  .video-ph-sub { font-size:11px; font-weight:500; color:#94a3b8; }
  .video-tile video { position:absolute; inset:0; width:100%; height:100%; object-fit:cover; display:block; background:transparent; z-index:2; opacity:1; }
  .video-tile .video-fallback { position:absolute; inset:0; width:100%; height:100%; object-fit:cover; display:none; z-index:3; background:#0f172a; }
  .video-tile[data-tile-id="__local__"] video { transform:scaleX(-1); }
  .video-label { position:absolute; left:8px; bottom:8px; right:8px; display:flex; justify-content:space-between; align-items:center; color:#f8fafc; font-size:11px; font-weight:600; text-shadow:0 1px 2px rgba(0,0,0,0.85); z-index:5; background:rgba(15,23,42,0.58); padding:3px 7px; border-radius:6px; }
  .media-status { padding:6px 12px; background:var(--brand-soft); color:var(--brand); font-size:12px; font-weight:600; border-top:1px solid var(--border); }
  .btn-icon { width:38px; height:38px; border:1px solid var(--border) !important; background:#f8faf9 !important; color:var(--ink) !important; padding:0 !important; display:flex; align-items:center; justify-content:center; font-size:18px; flex-shrink:0; }
  .domain-item { display:flex; justify-content:space-between; align-items:center; gap:8px; padding:8px 0; border-top:1px solid var(--border); font-size:12px; font-family:ui-monospace,SFMono-Regular,Menlo,monospace; }
  .row { display:flex; gap:8px; margin-top:8px; }
  .toggle-row { display:flex; align-items:center; justify-content:space-between; gap:12px; padding:10px 12px; border:1px solid var(--border); border-radius:10px; background:#fafbfa; margin-top:10px; }
  .switch-btn { min-width:52px; height:30px; border-radius:999px; border:1px solid var(--border); background:#cbd5e1; color:#fff; font-size:11px; font-weight:700; cursor:pointer; padding:0 10px; flex-shrink:0; }
  .switch-btn.on { background:var(--brand); border-color:var(--brand); }
  .chip-row { display:flex; flex-wrap:wrap; gap:6px; margin-top:8px; }
  .chip { border:1px solid var(--border); background:#fafbfa; color:var(--muted); border-radius:8px; padding:6px 10px; font-size:12px; font-weight:600; cursor:pointer; }
  .chip.active { background:var(--brand-soft); color:var(--brand); border-color:var(--brand); }
  .hidden { display:none !important; }
</style>
</head>
<body>
<div class="wrap">
  <div class="topbar">
    <div class="brand">
      <span id="hdr-title">HearthChat</span>
      <span class="brand-sub">· 浏览器安全接入</span>
    </div>
    <button id="btn-logout" class="hidden" style="border:1px solid var(--border);background:#fff;border-radius:8px;padding:5px 10px;font-size:12px;cursor:pointer;">退出</button>
  </div>

  <!-- Auth View -->
  <div id="view-auth" class="card">
    <h3 style="margin:0 0 4px;">加入家庭私密空间</h3>
    <div style="font-size:12px;color:var(--muted);margin-bottom:10px;">iPhone 网页端请使用管理员分配的授权手机号与 16 位口令码接入，支持端到端加密与多人视频。</div>
    <div style="display:flex;gap:6px;margin-bottom:8px;">
      <button class="tab active" id="mode-code" onclick="setAuthMode('code')">手机号 + 口令码登录</button>
      <button class="tab" id="mode-pwd" onclick="setAuthMode('pwd')">手机号密码登录</button>
    </div>
    <input id="inp-acc" class="field" placeholder="授权手机号（例如 13800138000）" />
    <input id="inp-code" class="field" placeholder="16 位成员口令码" />
    <input id="inp-name" class="field" placeholder="聊天昵称（选填，可与其他成员重名）" />
    <input id="inp-pin" class="field" type="password" placeholder="登录密码（口令登录可留空，密码登录必填）" />
    <div id="auth-err" class="err hidden"></div>
    <button class="btn" onclick="submitAuth()">验证并加密连接</button>
  </div>

  <!-- Main Workspace -->
  <div id="view-main" class="hidden" style="display:flex;flex-direction:column;flex:1;">
    <div class="tabs">
      <button class="tab active" id="tab-chat" onclick="switchTab('chat')">聊天频道</button>
      <button class="tab" id="tab-video" onclick="switchTab('video')">多人视频</button>
      <button class="tab" id="tab-domains" onclick="switchTab('domains')">域名与设置</button>
    </div>

    <!-- Chat Pane -->
    <div id="pane-chat" style="display:flex;flex-direction:column;flex:1;">
      <div style="padding:8px 12px;display:flex;gap:6px;overflow-x:auto;background:#fff;border-bottom:1px solid var(--border);" id="room-pills"></div>
      <div class="guard-bar" id="room-guard-bar">
        <span id="room-guard-text">防泄密 · 禁止下载</span>
        <div class="guard-actions">
          <select id="dm-peer-select" class="btn-mini" onchange="openSelectedDm(this.value); this.value='';">
            <option value="">+ 发起私聊</option>
          </select>
          <button class="btn-mini" onclick="switchTab('domains')">记录设置</button>
          <button id="btn-wipe-room" class="btn-mini danger" onclick="wipeActiveRoom()">清理我的记录</button>
        </div>
      </div>
      <div class="msgs" id="msg-list"></div>
      <div id="media-status" class="media-status hidden"></div>
      <div class="composer">
        <input id="msg-media-file" type="file" accept="image/*,video/*,audio/*,*/*" class="hidden" onchange="handleWebMediaSelect(this)" />
        <button type="button" class="btn-icon" title="发送图片/视频/文件" onclick="document.getElementById('msg-media-file').click()">+</button>
        <input id="msg-input" placeholder="输入端到端加密消息..." onkeydown="if(event.key==='Enter')sendMsg()" />
        <button onclick="sendMsg()">发送</button>
      </div>
    </div>

    <!-- Multi-party Video Room Pane -->
    <div id="pane-video" class="hidden">
      <div class="card">
        <div style="display:flex;justify-content:space-between;align-items:center;gap:8px;">
          <div>
            <div style="font-size:15px;font-weight:700;">家庭多人视频聊天室</div>
            <div id="video-status" style="font-size:12px;color:var(--muted);margin-top:2px;">暂未加入房间 · WebRTC 点对点网格加密</div>
          </div>
          <button id="btn-join-room" class="btn" style="width:auto;margin-top:0;padding:8px 14px;" onclick="toggleVideoRoom()">加入视频房</button>
        </div>

        <div id="video-controls" class="row hidden">
          <button id="btn-mic" class="btn secondary" style="margin-top:0;" onclick="toggleMic()">麦克风：开启</button>
          <button id="btn-cam" class="btn secondary" style="margin-top:0;" onclick="toggleCam()">摄像头：开启</button>
        </div>

        <div id="video-grid" class="video-grid"></div>
        <div id="video-participants" style="margin-top:10px;font-size:12px;color:var(--muted);"></div>
      </div>
    </div>
    <video id="web-relay-cap" autoplay playsinline webkit-playsinline muted style="position:fixed;left:0;top:0;width:2px;height:2px;opacity:0.01;z-index:15;pointer-events:none;"></video>

    <!-- Fallback Domains, Privacy & Account Pane -->
    <div id="pane-domains" class="hidden">
      <div class="card">
        <div style="font-size:15px;font-weight:700;">聊天记录与隐私存储设置</div>
        <div style="font-size:12px;color:var(--muted);margin-top:4px;">可开启「仅内存无痕聊天」或设置定时自动清理（仅作用于成员本地/浏览器分布式记录，私密频道仍由主管理端加密保管）。</div>
        <div class="toggle-row">
          <div>
            <div style="font-size:13px;font-weight:600;">只用内存聊天（不落盘·下线即空）</div>
            <div style="font-size:11px;color:var(--muted);margin-top:2px;">开启后不写入浏览器 localStorage，退出或关闭页面即清除全部聊天记录。</div>
          </div>
          <button id="btn-mem-only" class="switch-btn" onclick="toggleMemoryOnly()">关闭</button>
        </div>
        <div style="margin-top:12px;">
          <div style="font-size:13px;font-weight:600;">定时自动清理浏览器聊天记录</div>
          <div class="chip-row" id="autoclean-chips">
            <button class="chip" data-min="0" onclick="setAutoCleanMinutes(0)">关闭</button>
            <button class="chip" data-min="15" onclick="setAutoCleanMinutes(15)">15分钟</button>
            <button class="chip" data-min="60" onclick="setAutoCleanMinutes(60)">1小时</button>
            <button class="chip" data-min="1440" onclick="setAutoCleanMinutes(1440)">24小时</button>
            <button class="chip" data-min="10080" onclick="setAutoCleanMinutes(10080)">7天</button>
            <button class="chip" data-min="43200" onclick="setAutoCleanMinutes(43200)">30天</button>
          </div>
          <div id="history-policy-desc" style="font-size:11px;color:var(--muted);margin-top:8px;"></div>
        </div>
        <div id="history-policy-msg" class="err hidden"></div>
        <button class="btn danger" style="margin-top:12px;" onclick="clearAllBrowserChatHistory()">立即清空本浏览器全部聊天记录</button>
      </div>
      <div class="card">
        <div style="font-size:15px;font-weight:700;">已接收并存储的兜底域名</div>
        <div style="font-size:12px;color:var(--muted);margin-top:4px;">当主域名无法访问时，可直接点击下列已同步的备用 HTTPS 域名无缝切换接入。</div>
        <div id="domain-list" style="margin-top:10px;"></div>
      </div>
      <div class="card">
        <div style="font-size:15px;font-weight:700;">修改聊天昵称（允许与家人重名）</div>
        <div style="font-size:12px;color:var(--muted);margin-top:4px;">系统按授权手机号唯一识别身份，可随时调整展示昵称。</div>
        <input id="inp-profile-name" class="field" placeholder="新聊天昵称（2~24 个字）" />
        <div id="profile-msg" class="err hidden"></div>
        <button class="btn" onclick="submitUpdateNickname()">保存昵称</button>
      </div>
      <div class="card">
        <div style="font-size:15px;font-weight:700;">修改登录密码</div>
        <div style="font-size:12px;color:var(--muted);margin-top:4px;">修改后旧会话凭证将立即失效并自动签发新加密令牌。</div>
        <input id="inp-cur-pin" class="field" type="password" placeholder="当前登录密码" />
        <input id="inp-new-pin" class="field" type="password" placeholder="新密码（至少 4 位）" />
        <input id="inp-cfm-pin" class="field" type="password" placeholder="再次确认新密码" />
        <div id="pin-msg" class="err hidden"></div>
        <button class="btn" onclick="submitChangePin()">更新登录密码</button>
      </div>
    </div>
  </div>
</div>

<script>
const state = {
  authMode: 'code',
  token: localStorage.getItem('hc_token') || '',
  user: JSON.parse(localStorage.getItem('hc_user') || 'null'),
  familyId: localStorage.getItem('hc_familyId') || '',
  cipherKeyRaw: localStorage.getItem('hc_cipher') || '',
  fallbackDomains: JSON.parse(localStorage.getItem('hc_fallbacks') || '[]'),
  memoryOnlyChat: localStorage.getItem('hc_mem_only') === '1',
  autoCleanMinutes: Math.max(0, parseInt(localStorage.getItem('hc_autoclean_min') || '0', 10) || 0),
  ramMessagesByRoom: {},
  aesKey: null,
  legacyAesKey: null,
  mediaUrlCache: new Map(),
  mediaUrlPending: new Map(),
  rooms: [],
  activeRoomId: 'channel-family',
  tombstonesByRoom: {},
  members: [],
  ws: null,
  wsReconnectTimer: null,
  joinedVideo: false,
  micMuted: false,
  camOff: false,
  localStream: null,
  localStreamPromise: null,
  videoSyncChain: Promise.resolve(),
  peers: new Map(), // peerId -> { pc, pendingIce, stream, streamVersion, makingOffer, iceRestartAttempted, connText, joinedAt, serverJoinedAt, createdAt, recoverySent }
  earlyIceByPeer: new Map(),
  fallbackFramesByPeer: new Map(),
  relayTimer: null,
  watchdogTimer: null,
  relayCanvas: null,
  relayVideoEl: null,
  relayAudioCtx: null,
  relayNextPlayAt: 0,
  roomParticipants: []
};

function saveFallbackList(list) {
  const seen = new Set();
  const clean = [];
  [location.origin, ...(list || []), ...(state.fallbackDomains || [])].forEach(u => {
    const t = (u || '').trim().replace(/\/+$/, '');
    if (t && /^https:\/\//i.test(t) && !seen.has(t.toLowerCase())) {
      seen.add(t.toLowerCase());
      clean.push(t);
    }
  });
  state.fallbackDomains = clean;
  localStorage.setItem('hc_fallbacks', JSON.stringify(clean));
  renderDomains();
}

function renderDomains() {
  const box = document.getElementById('domain-list');
  if (!box) return;
  box.textContent = '';
  if (!state.fallbackDomains.length) {
    const empty = document.createElement('div');
    empty.style.cssText = 'font-size:12px;color:var(--muted);';
    empty.textContent = '当前仅连接当前域名，管理员推送备用域名后会自动保存于此。';
    box.appendChild(empty);
    return;
  }
  state.fallbackDomains.forEach((d, idx) => {
    if (!/^https:\/\//i.test(d)) return;
    const row = document.createElement('div');
    row.className = 'domain-item';
    const isCur = d.toLowerCase() === location.origin.toLowerCase();
    const labelSpan = document.createElement('span');
    labelSpan.style.cssText = 'overflow:hidden;text-overflow:ellipsis;';
    labelSpan.textContent = (idx === 0 ? '主 · ' : '备' + idx + ' · ') + d;
    row.appendChild(labelSpan);
    if (isCur) {
      const curSpan = document.createElement('span');
      curSpan.style.cssText = 'color:var(--brand);font-weight:600;white-space:nowrap;';
      curSpan.textContent = '当前连接';
      row.appendChild(curSpan);
    } else {
      const link = document.createElement('a');
      link.href = d;
      link.style.cssText = 'color:var(--brand);font-weight:600;text-decoration:none;white-space:nowrap;';
      link.textContent = '切换接入';
      row.appendChild(link);
    }
    box.appendChild(row);
  });
}

function setAuthMode(m) {
  state.authMode = m;
  document.getElementById('mode-pwd').classList.toggle('active', m === 'pwd');
  document.getElementById('mode-code').classList.toggle('active', m === 'code');
  document.getElementById('inp-code').classList.toggle('hidden', m === 'pwd');
  document.getElementById('inp-name').classList.toggle('hidden', m === 'pwd');
  document.getElementById('inp-pin').placeholder = m === 'code'
    ? '登录密码（口令登录可留空，密码登录必填）'
    : '登录密码（至少 4 位）';
}

async function deriveFamilyAesKey(passphrase, familyId) {
  if (!passphrase || !window.crypto || !window.crypto.subtle) return null;
  const enc = new TextEncoder();
  const baseKey = await crypto.subtle.importKey('raw', enc.encode(passphrase), 'PBKDF2', false, ['deriveKey']);
  const saltStr = familyId ? ('hearthchat-family-e2ee-v2:' + familyId.trim().toLowerCase()) : 'hearthchat-family-e2ee-salt-v1';
  return crypto.subtle.deriveKey(
    { name: 'PBKDF2', salt: enc.encode(saltStr), iterations: 65536, hash: 'SHA-256' },
    baseKey,
    { name: 'AES-GCM', length: 256 },
    false,
    ['encrypt', 'decrypt']
  );
}

function b64ToBytes(b64) {
  const bin = atob(b64);
  const arr = new Uint8Array(bin.length);
  for (let i = 0; i < bin.length; i++) arr[i] = bin.charCodeAt(i);
  return arr;
}
function bytesToB64(bytes) {
  let s = '';
  for (let i = 0; i < bytes.length; i++) s += String.fromCharCode(bytes[i]);
  return btoa(s);
}

async function encryptMsg(text) {
  if (!state.aesKey) return { ciphertext: text, iv: '' };
  const iv = crypto.getRandomValues(new Uint8Array(12));
  const ct = await crypto.subtle.encrypt({ name: 'AES-GCM', iv }, state.aesKey, new TextEncoder().encode(text));
  return { ciphertext: bytesToB64(new Uint8Array(ct)), iv: bytesToB64(iv) };
}

async function decryptMsg(ct, iv) {
  if (!state.aesKey || !iv) return ct;
  try {
    const plain = await crypto.subtle.decrypt({ name: 'AES-GCM', iv: b64ToBytes(iv) }, state.aesKey, b64ToBytes(ct));
    return new TextDecoder().decode(plain);
  } catch (e) {
    if (state.legacyAesKey) {
      try {
        const plain = await crypto.subtle.decrypt({ name: 'AES-GCM', iv: b64ToBytes(iv) }, state.legacyAesKey, b64ToBytes(ct));
        return new TextDecoder().decode(plain);
      } catch (e2) {}
    }
    return '[加密消息]';
  }
}

function inferWebMimeType(fileName, rawMime) {
  const clean = (rawMime || '').split(';')[0].trim().toLowerCase();
  if (clean && clean !== 'application/octet-stream' && clean !== 'binary/octet-stream') return clean;
  const ext = ((fileName || '').split('.').pop() || '').toLowerCase();
  const map = {
    mp4: 'video/mp4', m4v: 'video/mp4', mov: 'video/quicktime', webm: 'video/webm',
    '3gp': 'video/3gpp', '3gpp': 'video/3gpp', mkv: 'video/x-matroska', avi: 'video/x-msvideo',
    jpg: 'image/jpeg', jpeg: 'image/jpeg', png: 'image/png', gif: 'image/gif', webp: 'image/webp', heic: 'image/heic', heif: 'image/heif',
    m4a: 'audio/mp4', aac: 'audio/aac', mp3: 'audio/mpeg', ogg: 'audio/ogg', wav: 'audio/wav', flac: 'audio/flac',
    pdf: 'application/pdf'
  };
  return map[ext] || clean || 'application/octet-stream';
}

function isVideoMediaWeb(mime, fileName) {
  return inferWebMimeType(fileName, mime).indexOf('video/') === 0;
}

function isAudioMediaWeb(mime, fileName) {
  return inferWebMimeType(fileName, mime).indexOf('audio/') === 0;
}

function isImageMediaWeb(mime, fileName) {
  return inferWebMimeType(fileName, mime).indexOf('image/') === 0;
}

async function encryptMediaBytesWeb(plainU8) {
  if (!state.aesKey) throw new Error('尚未建立家庭加密会话');
  const iv = crypto.getRandomValues(new Uint8Array(12));
  const ctBuf = await crypto.subtle.encrypt({ name: 'AES-GCM', iv }, state.aesKey, plainU8);
  const ctU8 = new Uint8Array(ctBuf);
  const combined = new Uint8Array(1 + iv.length + ctU8.length);
  combined[0] = iv.length;
  combined.set(iv, 1);
  combined.set(ctU8, 1 + iv.length);
  return combined;
}

async function decryptMediaBytesWeb(encU8) {
  if (!state.aesKey) throw new Error('缺少家庭解密密钥');
  if (!encU8 || encU8.length <= 13) throw new Error('加密媒体格式无效');
  const ivLen = encU8[0];
  if (ivLen < 12 || ivLen > 16 || encU8.length <= 1 + ivLen) throw new Error('加密媒体 IV 无效');
  const iv = encU8.slice(1, 1 + ivLen);
  const ct = encU8.slice(1 + ivLen);
  try {
    const plainBuf = await crypto.subtle.decrypt({ name: 'AES-GCM', iv }, state.aesKey, ct);
    return new Uint8Array(plainBuf);
  } catch (err) {
    if (state.legacyAesKey) {
      const plainBuf = await crypto.subtle.decrypt({ name: 'AES-GCM', iv }, state.legacyAesKey, ct);
      return new Uint8Array(plainBuf);
    }
    throw err;
  }
}

async function fetchDecryptedMediaBlobUrl(roomId, mediaId, mimeType) {
  if (state.mediaUrlCache.has(mediaId)) return state.mediaUrlCache.get(mediaId);
  if (state.mediaUrlPending.has(mediaId)) return state.mediaUrlPending.get(mediaId);
  const p = (async () => {
    const res = await api('/api/v1/rooms/' + encodeURIComponent(roomId) + '/media/' + encodeURIComponent(mediaId));
    if (!res.ok) throw new Error('下载加密媒体失败');
    const encBuf = new Uint8Array(await res.arrayBuffer());
    const plainU8 = await decryptMediaBytesWeb(encBuf);
    const blob = new Blob([plainU8], { type: mimeType || 'application/octet-stream' });
    const url = URL.createObjectURL(blob);
    state.mediaUrlCache.set(mediaId, url);
    return url;
  })();
  state.mediaUrlPending.set(mediaId, p);
  try {
    return await p;
  } finally {
    state.mediaUrlPending.delete(mediaId);
  }
}

function setWebMediaStatus(msg) {
  const el = document.getElementById('media-status');
  if (!el) return;
  if (!msg) {
    el.textContent = '';
    el.classList.add('hidden');
  } else {
    el.textContent = msg;
    el.classList.remove('hidden');
  }
}

async function compressImageToU8Web(file) {
  const bitmapUrl = URL.createObjectURL(file);
  try {
    const img = await new Promise((resolve, reject) => {
      const i = new Image();
      i.onload = () => resolve(i);
      i.onerror = () => reject(new Error('无法解析图片'));
      i.src = bitmapUrl;
    });
    const maxEdge = 1440;
    const scale = Math.min(maxEdge / Math.max(img.width, 1), maxEdge / Math.max(img.height, 1), 1);
    const canvas = document.createElement('canvas');
    canvas.width = Math.max(1, Math.round(img.width * scale));
    canvas.height = Math.max(1, Math.round(img.height * scale));
    const ctx = canvas.getContext('2d');
    if (!ctx) throw new Error('画布初始化失败');
    ctx.drawImage(img, 0, 0, canvas.width, canvas.height);
    const blob = await new Promise((resolve) => canvas.toBlob(resolve, 'image/jpeg', 0.82));
    if (!blob) throw new Error('图片压缩失败');
    return { u8: new Uint8Array(await blob.arrayBuffer()), mimeType: 'image/jpeg', fileName: (file.name || 'photo').replace(/\.[^.]+$/, '') + '.jpg' };
  } finally {
    URL.revokeObjectURL(bitmapUrl);
  }
}

async function compressVideoIfNeededWeb(file) {
  const origMime = inferWebMimeType(file.name, file.type);
  const rawU8 = new Uint8Array(await file.arrayBuffer());
  if (file.size <= 14 * 1024 * 1024 && (origMime === 'video/mp4' || origMime === 'video/quicktime' || origMime === 'video/webm')) {
    return { u8: rawU8, mimeType: origMime, fileName: file.name || 'video.mp4' };
  }
  if (typeof MediaRecorder === 'undefined' || !HTMLCanvasElement.prototype.captureStream) {
    return { u8: rawU8, mimeType: origMime, fileName: file.name || 'video.mp4' };
  }
  const preferredMime = ['video/mp4', 'video/webm;codecs=vp8,opus', 'video/webm'].find(m => {
    try { return MediaRecorder.isTypeSupported(m); } catch (e) { return false; }
  });
  if (!preferredMime) {
    return { u8: rawU8, mimeType: origMime, fileName: file.name || 'video.mp4' };
  }
  const url = URL.createObjectURL(file);
  const v = document.createElement('video');
  v.muted = true;
  v.playsInline = true;
  v.setAttribute('webkit-playsinline', '');
  v.preload = 'auto';
  v.style.cssText = 'position:fixed;left:0;top:0;width:16px;height:16px;opacity:0.001;pointer-events:none;z-index:-1;';
  v.src = url;
  try {
    document.body.appendChild(v);
    await new Promise((resolve, reject) => {
      let settled = false;
      const timer = setTimeout(() => { if (!settled) { settled = true; reject(new Error('timeout')); } }, 10000);
      v.onloadedmetadata = () => { if (!settled) { settled = true; clearTimeout(timer); resolve(); } };
      v.onerror = () => { if (!settled) { settled = true; clearTimeout(timer); reject(new Error('load error')); } };
    });
    const dur = (v.duration && isFinite(v.duration) && v.duration > 0) ? v.duration : 15;
    if (dur > 90) {
      return { u8: rawU8, mimeType: origMime, fileName: file.name || 'video.mp4' };
    }
    const maxEdge = 720;
    const scale = Math.min(maxEdge / Math.max(v.videoWidth || 720, 1), maxEdge / Math.max(v.videoHeight || 720, 1), 1);
    const w = Math.max(2, Math.round(((v.videoWidth || 640) * scale) / 2) * 2);
    const h = Math.max(2, Math.round(((v.videoHeight || 480) * scale) / 2) * 2);
    const canvas = document.createElement('canvas');
    canvas.width = w;
    canvas.height = h;
    const ctx = canvas.getContext('2d');
    const stream = canvas.captureStream(24);
    try {
      const capStream = v.captureStream ? v.captureStream() : (v.mozCaptureStream ? v.mozCaptureStream() : null);
      if (capStream) capStream.getAudioTracks().forEach(t => stream.addTrack(t));
    } catch (e) {}
    const targetBps = Math.min(1100000, Math.max(380000, Math.floor((11 * 1024 * 1024 * 8) / Math.max(dur, 1))));
    const chunks = [];
    const rec = new MediaRecorder(stream, { mimeType: preferredMime, videoBitsPerSecond: targetBps });
    rec.ondataavailable = (ev) => { if (ev.data && ev.data.size > 0) chunks.push(ev.data); };
    const stopped = new Promise(res => { rec.onstop = res; });
    rec.start(400);
    await v.play();
    let raf = 0;
    const draw = () => {
      if (v.paused || v.ended) return;
      ctx.drawImage(v, 0, 0, w, h);
      raf = requestAnimationFrame(draw);
    };
    raf = requestAnimationFrame(draw);
    const completed = await new Promise(res => {
      let done = false;
      let lastCur = -1;
      let lastMoveAt = Date.now();
      const maxWaitMs = Math.min(180000, Math.max(25000, Math.round(dur * 2500)));
      const startedAt = Date.now();
      let pctTimer = null;
      const finish = (ok) => {
        if (done) return;
        done = true;
        if (pctTimer) clearInterval(pctTimer);
        res(ok);
      };
      v.onended = () => finish(true);
      v.onerror = () => finish(false);
      pctTimer = setInterval(() => {
        const now = Date.now();
        if (v.currentTime !== lastCur) {
          lastCur = v.currentTime;
          lastMoveAt = now;
        }
        if (dur > 0) {
          const pct = Math.min(99, Math.round((v.currentTime / dur) * 100));
          setWebMediaStatus('正在压缩视频 ' + pct + '%...');
        }
        if (now - lastMoveAt > 12000 || now - startedAt > maxWaitMs) {
          finish(false);
        }
      }, 350);
    });
    cancelAnimationFrame(raf);
    try { if (rec.state !== 'inactive') rec.stop(); } catch (e) {}
    await Promise.race([stopped, new Promise(res => setTimeout(res, 2000))]);
    if (completed) {
      const outMime = preferredMime.indexOf('mp4') >= 0 ? 'video/mp4' : 'video/webm';
      const outBlob = new Blob(chunks, { type: outMime });
      if (outBlob.size > 0 && outBlob.size < file.size) {
        const ext = outMime === 'video/mp4' ? '.mp4' : '.webm';
        const baseName = (file.name || 'video').replace(/\.[^.]+$/, '');
        return { u8: new Uint8Array(await outBlob.arrayBuffer()), mimeType: outMime, fileName: baseName + ext };
      }
    }
  } catch (e) {
  } finally {
    try { v.pause(); } catch (e) {}
    try { if (v.parentNode) v.parentNode.removeChild(v); } catch (e) {}
    URL.revokeObjectURL(url);
  }
  return { u8: rawU8, mimeType: origMime, fileName: file.name || 'video.mp4' };
}

async function sendEncryptedChatPayload(roomId, enc, clientMessageId) {
  if (state.ws && state.ws.readyState === WebSocket.OPEN) {
    try {
      state.ws.send(JSON.stringify({
        type: 'send_message',
        roomId,
        ciphertext: enc.ciphertext,
        iv: enc.iv,
        clientMessageId
      }));
      return;
    } catch (e) {}
  }
  const r = await api('/api/v1/rooms/' + encodeURIComponent(roomId) + '/messages', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({
      ciphertext: enc.ciphertext,
      iv: enc.iv,
      clientMessageId
    })
  });
  if (!r.ok) {
    let errMsg = '消息发送失败 (' + r.status + ')';
    try {
      const j = await r.json();
      if (j && j.error) errMsg = j.error;
    } catch (e) {}
    throw new Error(errMsg);
  }
  const msg = await r.json();
  const targetRoom = state.rooms.find(x => x.id === msg.roomId);
  if ((!targetRoom || !targetRoom.isPrivate) && !isMsgWiped(msg)) {
    const list = readLocalDistMessages(msg.roomId);
    if (!list.some(x => x.id === msg.id)) {
      list.push(msg);
      saveLocalDistMessages(msg.roomId, list);
    }
  }
  await appendMessageBubble(msg);
}

async function handleWebMediaSelect(inp) {
  const file = inp && inp.files && inp.files[0];
  if (inp) inp.value = '';
  if (!file) return;
  try {
    const inferredMime = inferWebMimeType(file.name, file.type);
    const activeRoom = getActiveRoom();
    const roomId = activeRoom ? activeRoom.id : state.activeRoomId;
    const clientMsgId = 'web-' + Date.now() + '-' + Math.random().toString(36).slice(2, 7);
    if (isImageMediaWeb(inferredMime, file.name)) {
      setWebMediaStatus('正在压缩并加密图片...');
      const img = await compressImageToU8Web(file);
      const encU8 = await encryptMediaBytesWeb(img.u8);
      setWebMediaStatus('正在上传加密图片...');
      const upRes = await api('/api/v1/rooms/' + encodeURIComponent(roomId) + '/media', {
        method: 'POST',
        headers: { 'Content-Type': 'application/octet-stream' },
        body: encU8
      });
      if (!upRes.ok) {
        let errTxt = '上传加密图片失败 (' + upRes.status + ')';
        try { const j = await upRes.json(); if (j && j.error) errTxt = j.error; } catch (e) {}
        throw new Error(errTxt);
      }
      const uploaded = await upRes.json();
      const ref = '__HEARTH_MEDIA_IMAGE__:' + uploaded.mediaId + ';image/jpeg|';
      const enc = await encryptMsg(ref);
      setWebMediaStatus('正在发送加密消息...');
      await sendEncryptedChatPayload(roomId, enc, clientMsgId);
      setWebMediaStatus('');
      return;
    }

    let plainU8;
    let finalMime = inferredMime;
    let finalName = file.name || 'shared_file';
    if (isVideoMediaWeb(inferredMime, finalName)) {
      setWebMediaStatus('正在检查并压缩视频...');
      const comp = await compressVideoIfNeededWeb(file);
      plainU8 = comp.u8;
      finalMime = comp.mimeType;
      finalName = comp.fileName;
    } else {
      setWebMediaStatus('正在读取并加密文件...');
      plainU8 = new Uint8Array(await file.arrayBuffer());
    }
    if (plainU8.length > 96 * 1024 * 1024) {
      throw new Error('文件超过 96MB 加密传输上限');
    }
    const mbLabel = (plainU8.length / (1024 * 1024)).toFixed(1);
    setWebMediaStatus('正在端到端加密上传 (' + mbLabel + 'MB)...');
    const encU8 = await encryptMediaBytesWeb(plainU8);
    const upRes = await api('/api/v1/rooms/' + encodeURIComponent(roomId) + '/media', {
      method: 'POST',
      headers: { 'Content-Type': 'application/octet-stream' },
      body: encU8
    });
    if (!upRes.ok) {
      let errTxt = '上传加密媒体失败 (' + upRes.status + ')';
      try { const j = await upRes.json(); if (j && j.error) errTxt = j.error; } catch (e) {}
      throw new Error(errTxt);
    }
    const uploaded = await upRes.json();
    const safeMime = finalMime.replace(/[;|]/g, '_');
    const safeName = finalName.replace(/[;|]/g, '_');
    const ref = '__HEARTH_MEDIA_FILE__:' + uploaded.mediaId + ';' + safeMime + ';' + plainU8.length + ';' + safeName + '|';
    const enc = await encryptMsg(ref);
    setWebMediaStatus('正在同步发送至频道...');
    await sendEncryptedChatPayload(roomId, enc, clientMsgId);
    setWebMediaStatus('');
  } catch (err) {
    setWebMediaStatus('发送失败：' + (err && err.message ? err.message : '请重试'));
    setTimeout(() => setWebMediaStatus(''), 4000);
  }
}

function formatRetentionLabel(min) {
  if (!min || min <= 0) return '关闭';
  if (min < 60) return min + '分钟';
  if (min < 1440) return Math.floor(min / 60) + '小时';
  return Math.floor(min / 1440) + '天';
}

function clearLocalDistStorageAll() {
  state.ramMessagesByRoom = {};
  try {
    const keys = [];
    for (let i = 0; i < localStorage.length; i++) {
      const k = localStorage.key(i);
      if (k && k.indexOf('hc_dist_') === 0) keys.push(k);
    }
    keys.forEach(k => localStorage.removeItem(k));
  } catch (e) {}
}

function showHistoryPolicyMsg(text, ok) {
  const el = document.getElementById('history-policy-msg');
  if (!el) return;
  el.textContent = text;
  el.style.color = ok ? 'var(--brand)' : 'var(--danger)';
  el.classList.remove('hidden');
}

function renderHistoryPolicyUi() {
  const btn = document.getElementById('btn-mem-only');
  if (btn) {
    btn.classList.toggle('on', !!state.memoryOnlyChat);
    btn.textContent = state.memoryOnlyChat ? '已开启' : '关闭';
  }
  const chips = document.querySelectorAll('#autoclean-chips .chip');
  chips.forEach(ch => {
    const m = parseInt(ch.getAttribute('data-min') || '0', 10) || 0;
    ch.classList.toggle('active', m === state.autoCleanMinutes);
  });
  const desc = document.getElementById('history-policy-desc');
  if (desc) {
    let txt = state.memoryOnlyChat ? '当前：仅内存无痕模式（下线/关闭即空）' : '当前：本浏览器加密缓存';
    if (state.autoCleanMinutes > 0) {
      txt += ' · 自动清理超过 ' + formatRetentionLabel(state.autoCleanMinutes) + ' 的记录';
    }
    desc.textContent = txt;
  }
}

function toggleMemoryOnly() {
  state.memoryOnlyChat = !state.memoryOnlyChat;
  localStorage.setItem('hc_mem_only', state.memoryOnlyChat ? '1' : '0');
  if (state.memoryOnlyChat) {
    const curRoomId = state.activeRoomId;
    const activeMsgs = readLocalDistMessages(curRoomId);
    clearLocalDistStorageAll();
    if (curRoomId && activeMsgs.length) {
      state.ramMessagesByRoom[curRoomId] = activeMsgs;
    }
    showHistoryPolicyMsg('已开启仅内存聊天：本浏览器历史缓存已清空，退出或关闭页面后不留任何记录', true);
  } else {
    showHistoryPolicyMsg('已关闭仅内存聊天：后续分布式聊天将恢复浏览器本地缓存', true);
  }
  renderHistoryPolicyUi();
  renderRoomPillsAndGuard();
}

function setAutoCleanMinutes(min) {
  state.autoCleanMinutes = Math.max(0, min || 0);
  localStorage.setItem('hc_autoclean_min', String(state.autoCleanMinutes));
  if (state.autoCleanMinutes > 0) {
    pruneExpiredBrowserMessages();
    showHistoryPolicyMsg('已设置定时清理：自动清除超过 ' + formatRetentionLabel(state.autoCleanMinutes) + ' 的记录', true);
  } else {
    showHistoryPolicyMsg('已关闭定时自动清理', true);
  }
  renderHistoryPolicyUi();
  renderRoomPillsAndGuard();
}

function clearAllBrowserChatHistory() {
  clearLocalDistStorageAll();
  const active = getActiveRoom();
  if (!active || !active.isPrivate) {
    const box = document.getElementById('msg-list');
    if (box) box.innerHTML = '';
  }
  showHistoryPolicyMsg('已清空本浏览器分布式聊天记录与缓存', true);
}

function clearAuthStorage() {
  ['hc_token', 'hc_user', 'hc_familyId', 'hc_cipher'].forEach(k => localStorage.removeItem(k));
  state.ramMessagesByRoom = {};
  if (state.mediaUrlCache) {
    state.mediaUrlCache.forEach(u => { try { URL.revokeObjectURL(u); } catch (e) {} });
    state.mediaUrlCache.clear();
  }
  if (state.mediaUrlPending) state.mediaUrlPending.clear();
  if (state.memoryOnlyChat) {
    clearLocalDistStorageAll();
  }
}

async function submitAuth() {
  const acc = document.getElementById('inp-acc').value.trim();
  const pin = document.getElementById('inp-pin').value;
  const errEl = document.getElementById('auth-err');
  errEl.classList.add('hidden');
  if (acc.length < 3) {
    errEl.textContent = '请输入至少 3 位授权手机号';
    errEl.classList.remove('hidden');
    return;
  }
  if (state.authMode === 'code') {
    const code = document.getElementById('inp-code').value.trim();
    if (code.length < 8) {
      errEl.textContent = '请输入管理员发放的 16 位成员口令码';
      errEl.classList.remove('hidden');
      return;
    }
    if (pin.length > 0 && pin.length < 4) {
      errEl.textContent = '若设置登录密码，至少需要 4 位（也可留空直接口令登录）';
      errEl.classList.remove('hidden');
      return;
    }
  } else if (pin.length < 4) {
    errEl.textContent = '请输入至少 4 位登录密码';
    errEl.classList.remove('hidden');
    return;
  }
  try {
    const url = state.authMode === 'pwd' ? '/api/v1/auth/login' : '/api/v1/auth/passcode-login';
    const body = state.authMode === 'pwd'
      ? { account: acc, displayName: acc, pin }
      : { phone: acc, passcode: document.getElementById('inp-code').value.trim(), displayName: document.getElementById('inp-name').value.trim(), password: pin };
    const r = await fetch(url, { method:'POST', headers:{'Content-Type':'application/json'}, body: JSON.stringify(body) });
    const data = await r.json();
    if (!r.ok) throw new Error(data.error || '登录失败');
    state.token = data.token; state.user = data.user; state.familyId = data.familyId || ''; state.cipherKeyRaw = data.familyCipherKey || '';
    localStorage.setItem('hc_token', state.token);
    localStorage.setItem('hc_user', JSON.stringify(state.user));
    localStorage.setItem('hc_familyId', state.familyId);
    localStorage.setItem('hc_cipher', state.cipherKeyRaw);
    await enterWorkspace();
  } catch (e) {
    errEl.textContent = e.message; errEl.classList.remove('hidden');
  }
}

async function submitUpdateNickname() {
  const name = document.getElementById('inp-profile-name').value.trim();
  const msgEl = document.getElementById('profile-msg');
  msgEl.classList.add('hidden');
  msgEl.style.color = 'var(--danger)';
  if (name.length < 2 || name.length > 24) {
    msgEl.textContent = '聊天昵称需为 2~24 个字';
    msgEl.classList.remove('hidden');
    return;
  }
  try {
    const r = await api('/api/v1/auth/profile', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ displayName: name })
    });
    const data = await r.json();
    if (!r.ok) throw new Error(data.error || '修改昵称失败');
    state.user = data;
    localStorage.setItem('hc_user', JSON.stringify(state.user));
    msgEl.style.color = 'var(--brand)';
    msgEl.textContent = '昵称已更新为「' + data.displayName + '」';
    msgEl.classList.remove('hidden');
    await loadRoomsAndMembers();
  } catch (e) {
    msgEl.textContent = e.message || '修改昵称失败';
    msgEl.classList.remove('hidden');
  }
}

async function submitChangePin() {
  const curPin = document.getElementById('inp-cur-pin').value;
  const newPin = document.getElementById('inp-new-pin').value;
  const cfmPin = document.getElementById('inp-cfm-pin').value;
  const msgEl = document.getElementById('pin-msg');
  msgEl.classList.add('hidden');
  msgEl.style.color = 'var(--danger)';
  if (!curPin || newPin.length < 4) {
    msgEl.textContent = '新密码至少需要 4 位';
    msgEl.classList.remove('hidden');
    return;
  }
  if (newPin !== cfmPin) {
    msgEl.textContent = '两次输入的新密码不一致';
    msgEl.classList.remove('hidden');
    return;
  }
  try {
    const r = await api('/api/v1/auth/change-pin', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ currentPin: curPin, newPin })
    });
    const data = await r.json();
    if (!r.ok) throw new Error(data.error || '修改密码失败');
    state.token = data.token;
    state.user = data.user;
    localStorage.setItem('hc_token', state.token);
    localStorage.setItem('hc_user', JSON.stringify(state.user));
    document.getElementById('inp-cur-pin').value = '';
    document.getElementById('inp-new-pin').value = '';
    document.getElementById('inp-cfm-pin').value = '';
    msgEl.style.color = 'var(--brand)';
    msgEl.textContent = '登录密码已更新';
    msgEl.classList.remove('hidden');
  } catch (e) {
    msgEl.textContent = e.message || '修改密码失败';
    msgEl.classList.remove('hidden');
  }
}

document.getElementById('btn-logout').onclick = () => {
  clearAuthStorage(); location.reload();
};

async function api(path, opts = {}) {
  const headers = Object.assign({ 'Authorization': 'Bearer ' + state.token }, opts.headers || {});
  const res = await fetch(path, Object.assign({}, opts, { headers }));
  if (res.status === 401) { clearAuthStorage(); location.reload(); }
  return res;
}

async function enterWorkspace() {
  document.getElementById('view-auth').classList.add('hidden');
  document.getElementById('view-main').classList.remove('hidden');
  document.getElementById('btn-logout').classList.remove('hidden');
  const profInp = document.getElementById('inp-profile-name');
  if (profInp && state.user && state.user.displayName) {
    profInp.value = state.user.displayName;
  }
  try {
    state.aesKey = await deriveFamilyAesKey(state.cipherKeyRaw, state.familyId);
    state.legacyAesKey = state.familyId ? await deriveFamilyAesKey(state.cipherKeyRaw, '') : null;
    const infoRes = await fetch('/api/v1/info');
    if (infoRes.ok) {
      const info = await infoRes.json();
      document.getElementById('hdr-title').textContent = (info.familyName || 'HearthChat');
      saveFallbackList([info.primaryDomain, ...(info.fallbackDomains || [])]);
    }
    await loadRoomsAndMembers();
    await loadMessages(state.activeRoomId);
    const vrRes = await api('/api/v1/video-room/status');
    if (vrRes.ok) updateVideoRoomState(await vrRes.json());
    connectWs();
  } catch (e) {
    const gt = document.getElementById('room-guard-text');
    if (gt) gt.textContent = '初始化工作区时出错，请刷新页面重试';
  }
}

function getActiveRoom() {
  return state.rooms.find(r => r.id === state.activeRoomId) || null;
}

function isDmRoomId(roomId) {
  return typeof roomId === 'string' && roomId.indexOf('dm:') === 0;
}

function localDistStorageKey(roomId) {
  const uid = (state.user && state.user.id) ? state.user.id : 'me';
  return 'hc_dist_' + uid + '_' + roomId;
}

function autoCleanCutoff() {
  return state.autoCleanMinutes > 0 ? (Date.now() - state.autoCleanMinutes * 60000) : 0;
}

function readLocalDistMessages(roomId) {
  const cutoff = autoCleanCutoff();
  let list = [];
  if (state.memoryOnlyChat) {
    list = state.ramMessagesByRoom[roomId] || [];
  } else {
    try {
      list = JSON.parse(localStorage.getItem(localDistStorageKey(roomId)) || '[]');
    } catch (e) {
      list = [];
    }
  }
  return cutoff > 0 ? list.filter(m => m.createdAt >= cutoff) : list;
}

function saveLocalDistMessages(roomId, list) {
  const cutoff = autoCleanCutoff();
  const clean = (cutoff > 0 ? (list || []).filter(m => m.createdAt >= cutoff) : (list || [])).slice(-300);
  if (state.memoryOnlyChat) {
    state.ramMessagesByRoom[roomId] = clean;
    return;
  }
  try {
    localStorage.setItem(localDistStorageKey(roomId), JSON.stringify(clean));
  } catch (e) {}
}

function pruneExpiredBrowserMessages() {
  const cutoff = autoCleanCutoff();
  if (cutoff <= 0) return;
  Object.keys(state.ramMessagesByRoom).forEach(rid => {
    state.ramMessagesByRoom[rid] = (state.ramMessagesByRoom[rid] || []).filter(m => m.createdAt >= cutoff);
  });
  try {
    for (let i = 0; i < localStorage.length; i++) {
      const k = localStorage.key(i);
      if (k && k.indexOf('hc_dist_') === 0) {
        const arr = JSON.parse(localStorage.getItem(k) || '[]');
        const next = arr.filter(m => m.createdAt >= cutoff);
        if (next.length !== arr.length) {
          localStorage.setItem(k, JSON.stringify(next));
        }
      }
    }
  } catch (e) {}
  const active = getActiveRoom();
  if (active && !active.isPrivate) {
    loadMessages(active.id);
  }
}

function isMsgWiped(msg) {
  const list = state.tombstonesByRoom[msg.roomId] || [];
  return list.some(t => msg.createdAt <= t.cutoffTimestamp && (t.wipeAllSenders || t.senderId === msg.senderId));
}

function applyTombstoneLocally(t) {
  if (!t || !t.roomId) return;
  const arr = state.tombstonesByRoom[t.roomId] || [];
  if (!arr.some(x => x.id === t.id)) {
    arr.push(t);
    state.tombstonesByRoom[t.roomId] = arr;
  }
  const existing = readLocalDistMessages(t.roomId);
  if (existing.length) {
    const filtered = existing.filter(m => !(m.createdAt <= t.cutoffTimestamp && (t.wipeAllSenders || m.senderId === t.senderId)));
    saveLocalDistMessages(t.roomId, filtered);
  }
}

function renderRoomPillsAndGuard() {
  const pills = document.getElementById('room-pills');
  if (pills) {
    pills.innerHTML = '';
    state.rooms.forEach(r => {
      const b = document.createElement('button');
      b.className = 'tab' + (r.id === state.activeRoomId ? ' active' : '');
      b.style.flex = '0 0 auto';
      b.style.padding = '6px 12px';
      const prefix = isDmRoomId(r.id) ? '' : (r.isPrivate ? '私密 · ' : '');
      b.textContent = prefix + r.name;
      b.onclick = () => {
        state.activeRoomId = r.id;
        renderRoomPillsAndGuard();
        loadMessages(r.id);
      };
      pills.appendChild(b);
    });
  }
  const dmSel = document.getElementById('dm-peer-select');
  if (dmSel) {
    const myId = state.user ? state.user.id : '';
    dmSel.innerHTML = '<option value="">+ 发起私聊</option>';
    (state.members || []).forEach(m => {
      if (m.id === myId) return;
      const opt = document.createElement('option');
      opt.value = m.id;
      opt.textContent = '私聊 · ' + m.displayName;
      dmSel.appendChild(opt);
    });
  }
  const active = getActiveRoom();
  const guardText = document.getElementById('room-guard-text');
  const wipeBtn = document.getElementById('btn-wipe-room');
  if (guardText && wipeBtn && active) {
    const isDm = isDmRoomId(active.id);
    let policyTag = '';
    if (!active.isPrivate) {
      if (state.memoryOnlyChat) policyTag = ' · 仅内存(下线清空)';
      else if (state.autoCleanMinutes > 0) policyTag = ' · ' + formatRetentionLabel(state.autoCleanMinutes) + '自动清理';
    }
    if (isDm) {
      guardText.textContent = '双方分布式私聊' + policyTag + ' · 禁止下载';
      wipeBtn.textContent = '删除双方记录';
      wipeBtn.classList.remove('hidden');
    } else if (active.isPrivate) {
      guardText.textContent = '私密频道 · 仅主管理端加密保存';
      if (state.user && state.user.isAdmin) {
        wipeBtn.textContent = '清空频道';
        wipeBtn.classList.remove('hidden');
      } else {
        wipeBtn.classList.add('hidden');
      }
    } else {
      guardText.textContent = '分布式自存' + policyTag + ' · 禁止下载';
      wipeBtn.textContent = '清理我的记录';
      wipeBtn.classList.remove('hidden');
    }
  }
}

async function openSelectedDm(peerMemberId) {
  if (!peerMemberId) return;
  const r = await api('/api/v1/rooms/dm', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ peerMemberId })
  });
  if (!r.ok) return;
  const dmRoom = await r.json();
  const idx = state.rooms.findIndex(x => x.id === dmRoom.id);
  if (idx >= 0) state.rooms[idx] = dmRoom;
  else state.rooms.push(dmRoom);
  state.activeRoomId = dmRoom.id;
  renderRoomPillsAndGuard();
  await loadMessages(dmRoom.id);
}

async function wipeActiveRoom() {
  const active = getActiveRoom();
  if (!active) return;
  const isDm = isDmRoomId(active.id);
  const wipeAll = isDm || !!active.isPrivate;
  const r = await api('/api/v1/wipes', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ roomId: active.id, wipeAllSenders: wipeAll, cutoffTimestamp: Date.now() })
  });
  if (!r.ok) return;
  const tombstone = await r.json();
  applyTombstoneLocally(tombstone);
  await loadMessages(active.id);
}

async function loadRoomsAndMembers() {
  const [rRes, mRes] = await Promise.all([api('/api/v1/rooms'), api('/api/v1/members')]);
  if (!rRes.ok || !mRes.ok) return;
  state.rooms = await rRes.json();
  state.members = await mRes.json();
  if (!state.rooms.some(r => r.id === state.activeRoomId) && state.rooms.length) {
    state.activeRoomId = state.rooms[0].id;
  }
  renderRoomPillsAndGuard();
}

async function loadMessages(roomId) {
  const active = state.rooms.find(r => r.id === roomId);
  let list = [];
  if (active && active.isPrivate) {
    const res = await api('/api/v1/rooms/' + encodeURIComponent(roomId) + '/messages');
    list = res.ok ? await res.json() : [];
  } else {
    const wRes = await api('/api/v1/wipes?roomId=' + encodeURIComponent(roomId));
    if (wRes.ok) {
      const tombstones = await wRes.json();
      tombstones.forEach(applyTombstoneLocally);
    }
    const res = await api('/api/v1/rooms/' + encodeURIComponent(roomId) + '/messages');
    const relayed = res.ok ? await res.json() : [];
    const byId = new Map();
    readLocalDistMessages(roomId).forEach(m => { if (!isMsgWiped(m)) byId.set(m.id, m); });
    relayed.forEach(m => { if (!isMsgWiped(m)) byId.set(m.id, m); });
    list = Array.from(byId.values()).sort((a, b) => a.createdAt - b.createdAt);
    saveLocalDistMessages(roomId, list);
  }
  const box = document.getElementById('msg-list');
  box.innerHTML = '';
  for (const m of list) await appendMessageBubble(m);
  box.scrollTop = box.scrollHeight;
}

async function appendMessageBubble(m) {
  if (m.roomId !== state.activeRoomId) return;
  if (isMsgWiped(m)) return;
  const plain = await decryptMsg(m.ciphertext, m.iv);
  const box = document.getElementById('msg-list');
  if (box && m.id) {
    const dup = Array.from(box.children).some(ch => ch.dataset && ch.dataset.msgId === m.id);
    if (dup) return;
  }
  const div = document.createElement('div');
  if (m.id) div.dataset.msgId = m.id;
  div.className = 'bubble' + (state.user && m.senderId === state.user.id ? ' mine' : '');
  const meta = document.createElement('div');
  meta.className = 'meta';
  meta.textContent = m.senderName + ' · ' + new Date(m.createdAt).toLocaleTimeString();
  const body = document.createElement('div');
  const activeRoom = getActiveRoom();
  const allowDownload = Boolean(activeRoom && activeRoom.isPrivate && !isDmRoomId(activeRoom.id));

  if (plain.startsWith('__HEARTH_MEDIA_IMAGE__:')) {
    const rest = plain.slice('__HEARTH_MEDIA_IMAGE__:'.length);
    const pipeIdx = rest.indexOf('|');
    const header = pipeIdx >= 0 ? rest.slice(0, pipeIdx) : rest;
    const caption = pipeIdx >= 0 ? rest.slice(pipeIdx + 1).trim() : '';
    const semiIdx = header.indexOf(';');
    const mediaId = (semiIdx >= 0 ? header.slice(0, semiIdx) : header).trim();
    const mimeType = (semiIdx >= 0 ? header.slice(semiIdx + 1) : 'image/jpeg').trim() || 'image/jpeg';
    const statusSpan = document.createElement('div');
    statusSpan.style.cssText = 'font-size:12px;color:var(--muted);';
    statusSpan.textContent = '图片解密加载中...';
    body.appendChild(statusSpan);
    const loadImg = () => {
      statusSpan.textContent = '图片解密加载中...';
      statusSpan.onclick = null;
      statusSpan.style.cursor = 'default';
      fetchDecryptedMediaBlobUrl(m.roomId, mediaId, mimeType).then(url => {
        statusSpan.remove();
        const img = document.createElement('img');
        img.src = url;
        img.alt = '加密图片';
        img.draggable = allowDownload;
        img.style.cssText = 'max-width:240px;max-height:220px;border-radius:8px;display:block;object-fit:cover;';
        body.insertBefore(img, body.firstChild);
      }).catch(() => {
        statusSpan.textContent = '[图片加载失败，点此重试]';
        statusSpan.style.cursor = 'pointer';
        statusSpan.onclick = loadImg;
      });
    };
    loadImg();
    if (caption) {
      const capEl = document.createElement('div');
      capEl.style.marginTop = '4px';
      capEl.textContent = caption;
      body.appendChild(capEl);
    }
  } else if (plain.startsWith('__HEARTH_MEDIA_VOICE__:')) {
    const rest = plain.slice('__HEARTH_MEDIA_VOICE__:'.length);
    const parts = rest.split(':');
    const mediaId = (parts[0] || '').trim();
    const secs = parseInt(parts[1] || '3', 10) || 3;
    const playBtn = document.createElement('button');
    playBtn.className = 'btn-mini';
    playBtn.textContent = '播放语音 ' + secs + 's';
    let playingAudio = null;
    playBtn.onclick = async () => {
      if (playingAudio) {
        playingAudio.pause();
        playingAudio = null;
        playBtn.textContent = '播放语音 ' + secs + 's';
        return;
      }
      playBtn.textContent = '加载中...';
      try {
        const url = await fetchDecryptedMediaBlobUrl(m.roomId, mediaId, 'audio/mp4');
        const audio = new Audio(url);
        playingAudio = audio;
        audio.onended = () => { playingAudio = null; playBtn.textContent = '播放语音 ' + secs + 's'; };
        audio.onerror = () => { playingAudio = null; playBtn.textContent = '播放失败'; };
        await audio.play();
        playBtn.textContent = '播放中...';
      } catch (e) {
        playBtn.textContent = '语音加载失败';
      }
    };
    body.appendChild(playBtn);
  } else if (plain.startsWith('__HEARTH_MEDIA_FILE__:')) {
    const rest = plain.slice('__HEARTH_MEDIA_FILE__:'.length);
    const pipeIdx = rest.indexOf('|');
    const header = pipeIdx >= 0 ? rest.slice(0, pipeIdx) : rest;
    const caption = pipeIdx >= 0 ? rest.slice(pipeIdx + 1).trim() : '';
    const parts = header.split(';');
    const mediaId = (parts[0] || '').trim();
    const rawMime = (parts[1] || '').trim();
    const sizeBytes = parseInt(parts[2] || '0', 10) || 0;
    const fileName = (parts[3] || '媒体文件').trim();
    const mimeType = inferWebMimeType(fileName, rawMime);
    const isVid = isVideoMediaWeb(mimeType, fileName);
    const isAud = isAudioMediaWeb(mimeType, fileName);
    const mbLabel = sizeBytes > 0 ? (sizeBytes < 1048576 ? (sizeBytes / 1024).toFixed(1) + ' KB' : (sizeBytes / 1048576).toFixed(2) + ' MB') : '';

    if (isVid) {
      const vWrap = document.createElement('div');
      vWrap.style.cssText = 'position:relative;margin-bottom:6px;background:#0f172a;border-radius:8px;overflow:hidden;';
      const st = document.createElement('div');
      st.style.cssText = 'padding:12px;font-size:12px;color:#cbd5e1;text-align:center;';
      const vEl = document.createElement('video');
      vEl.controls = true;
      vEl.playsInline = true;
      vEl.setAttribute('webkit-playsinline', '');
      vEl.preload = 'metadata';
      if (!allowDownload) vEl.setAttribute('controlsList', 'nodownload');
      vEl.style.cssText = 'width:100%;max-width:260px;max-height:220px;display:none;background:#000;';
      vWrap.appendChild(st);
      vWrap.appendChild(vEl);
      body.appendChild(vWrap);
      const loadVid = () => {
        st.textContent = '正在解密加载视频...';
        st.onclick = null;
        st.style.cursor = 'default';
        fetchDecryptedMediaBlobUrl(m.roomId, mediaId, mimeType).then(url => {
          st.style.display = 'none';
          vEl.src = url;
          vEl.style.display = 'block';
          vEl.load();
        }).catch(() => {
          st.textContent = '视频解密加载失败，点此重试';
          st.style.cursor = 'pointer';
          st.onclick = loadVid;
        });
      };
      if (sizeBytes > 16 * 1024 * 1024) {
        st.textContent = '点击解密加载视频 (' + mbLabel + ')';
        st.style.cursor = 'pointer';
        st.onclick = loadVid;
      } else {
        loadVid();
      }
    } else if (isAud) {
      const aEl = document.createElement('audio');
      aEl.controls = true;
      if (!allowDownload) aEl.setAttribute('controlsList', 'nodownload');
      aEl.style.cssText = 'max-width:240px;display:block;margin-bottom:6px;';
      body.appendChild(aEl);
      fetchDecryptedMediaBlobUrl(m.roomId, mediaId, mimeType).then(url => {
        aEl.src = url;
      }).catch(() => {});
    }

    const infoLine = document.createElement('div');
    infoLine.style.cssText = 'font-size:12px;color:var(--muted);';
    infoLine.textContent = fileName + (mbLabel ? ' (' + mbLabel + ')' : '') + (allowDownload ? '' : ' · 禁止下载');
    body.appendChild(infoLine);

    if (allowDownload) {
      const dlBtn = document.createElement('button');
      dlBtn.className = 'btn-mini';
      dlBtn.style.marginTop = '4px';
      dlBtn.textContent = '保存文件';
      dlBtn.onclick = async () => {
        dlBtn.textContent = '解密下载中...';
        try {
          const url = await fetchDecryptedMediaBlobUrl(m.roomId, mediaId, mimeType);
          const a = document.createElement('a');
          a.href = url;
          a.download = fileName;
          a.click();
          dlBtn.textContent = '保存文件';
        } catch (e) {
          dlBtn.textContent = '下载失败';
        }
      };
      body.appendChild(dlBtn);
    }

    if (caption) {
      const capEl = document.createElement('div');
      capEl.style.marginTop = '4px';
      capEl.textContent = caption;
      body.appendChild(capEl);
    }
  } else {
    body.textContent = plain;
  }
  div.appendChild(meta); div.appendChild(body);
  box.appendChild(div);
  box.scrollTop = box.scrollHeight;
}

function connectWs() {
  if (state.wsReconnectTimer) {
    clearTimeout(state.wsReconnectTimer);
    state.wsReconnectTimer = null;
  }
  if (!state.token) return;
  if (state.ws) {
    try { state.ws.onclose = null; state.ws.close(); } catch (e) {}
  }
  const proto = location.protocol === 'https:' ? 'wss://' : 'ws://';
  const ws = new WebSocket(proto + location.host + '/ws/chat?token=' + encodeURIComponent(state.token));
  state.ws = ws;
  ws.onmessage = async (ev) => {
    let f;
    try {
      f = JSON.parse(ev.data);
    } catch (e) {
      return;
    }
    if (!f || typeof f !== 'object') return;
    if (f.type === 'new_message' && f.message) {
      const targetRoom = state.rooms.find(r => r.id === f.message.roomId);
      if ((!targetRoom || !targetRoom.isPrivate) && !isMsgWiped(f.message)) {
        const list = readLocalDistMessages(f.message.roomId);
        if (!list.some(x => x.id === f.message.id)) {
          list.push(f.message);
          saveLocalDistMessages(f.message.roomId, list);
        }
      }
      await appendMessageBubble(f.message);
    } else if ((f.type === 'room_created' || f.type === 'room_updated') && f.room) {
      const idx = state.rooms.findIndex(r => r.id === f.room.id);
      if (idx >= 0) state.rooms[idx] = f.room;
      else state.rooms.push(f.room);
      renderRoomPillsAndGuard();
    } else if (f.type === 'room_removed' && f.roomId) {
      state.rooms = state.rooms.filter(r => r.id !== f.roomId);
      if (state.activeRoomId === f.roomId) {
        state.activeRoomId = state.rooms.length ? state.rooms[0].id : 'channel-family';
        renderRoomPillsAndGuard();
        await loadMessages(state.activeRoomId);
      } else {
        renderRoomPillsAndGuard();
      }
    } else if (f.type === 'messages_wiped' && f.tombstone) {
      applyTombstoneLocally(f.tombstone);
      if (f.tombstone.roomId === state.activeRoomId) {
        await loadMessages(state.activeRoomId);
      }
    } else if (f.type === 'room_cleared' && f.roomId) {
      const cutoff = f.cutoffTimestamp > 0 ? f.cutoffTimestamp : Date.now();
      const filtered = readLocalDistMessages(f.roomId).filter(m => m.createdAt > cutoff);
      saveLocalDistMessages(f.roomId, filtered);
      if (f.roomId === state.activeRoomId) {
        await loadMessages(state.activeRoomId);
      }
    } else if (f.type === 'video_room_state' && f.state) {
      updateVideoRoomState(f.state);
    } else if (f.type === 'fallback_domains_updated') {
      saveFallbackList([f.primaryDomain, ...(f.fallbackDomains || [])]);
    } else if (f.type === 'call_offer' && state.joinedVideo && (!f.callId || f.callId === 'family-video-room')) {
      handleMeshOffer(f);
    } else if (f.type === 'call_answer' && state.joinedVideo && (!f.callId || f.callId === 'family-video-room')) {
      await handleMeshAnswer(f);
    } else if (f.type === 'call_ice' && state.joinedVideo && (!f.callId || f.callId === 'family-video-room')) {
      await handleMeshIce(f);
    } else if (f.type === 'call_media_frame' && state.joinedVideo && (!f.callId || f.callId === 'family-video-room')) {
      handleWebRelayMediaFrame(f);
    } else if (f.type === 'error' && f.reason) {
      if (state.joinedVideo && !state.roomParticipants.some(p => p.memberId === state.user?.id)) {
        leaveVideoRoom();
      }
      const vs = document.getElementById('video-status');
      if (vs) {
        vs.style.color = 'var(--danger)';
        vs.textContent = f.reason;
      }
    }
  };
  ws.onclose = (ev) => {
    if (ev && ev.code === 1008) {
      clearAuthStorage();
      location.reload();
      return;
    }
    if (!state.wsReconnectTimer && state.token) {
      state.wsReconnectTimer = setTimeout(() => {
        state.wsReconnectTimer = null;
        connectWs();
      }, 3500);
    }
  };
}

async function sendMsg() {
  const inp = document.getElementById('msg-input');
  const txt = inp.value.trim();
  if (!txt) return;
  try {
    const enc = await encryptMsg(txt);
    const clientMsgId = 'web-' + Date.now() + '-' + Math.random().toString(36).slice(2, 7);
    await sendEncryptedChatPayload(state.activeRoomId, enc, clientMsgId);
    inp.value = '';
  } catch (err) {
    const gt = document.getElementById('room-guard-text');
    if (gt) gt.textContent = err && err.message ? err.message : '发送失败，请重试';
  }
}

function switchTab(t) {
  ['chat','video','domains'].forEach(k => {
    document.getElementById('tab-' + k).classList.toggle('active', k === t);
    document.getElementById('pane-' + k).classList.toggle('hidden', k !== t);
  });
}

function updateVideoRoomState(st) {
  state.roomParticipants = st.participants || [];
  const count = state.roomParticipants.length;
  const vs = document.getElementById('video-status');
  if (vs) {
    vs.style.color = 'var(--muted)';
    vs.textContent = count > 0 ? ('当前在线视频人数：' + count + ' 人 · WebRTC 点对点加密') : '暂无人加入 · 点击右侧加入多人视频聊天室';
  }
  const names = state.roomParticipants.map(p => p.displayName + (p.micMuted ? '(静音)' : '')).join('、');
  document.getElementById('video-participants').textContent = count > 0 ? ('成员：' + names) : '';
  document.getElementById('tab-video').textContent = count > 0 ? ('多人视频 (' + count + ')') : '多人视频';
  if (state.joinedVideo) syncMeshPeers();
  renderVideoGrid();
}

async function ensureWebLocalStream() {
  if (state.localStream) return state.localStream;
  if (state.localStreamPromise) return state.localStreamPromise;
  state.localStreamPromise = (async () => {
    let warn = '';
    try {
      state.localStream = await navigator.mediaDevices.getUserMedia({ audio: true, video: { facingMode: 'user' } });
    } catch (e1) {
      try {
        state.localStream = await navigator.mediaDevices.getUserMedia({ audio: true, video: true });
      } catch (e2) {
        try {
          state.localStream = await navigator.mediaDevices.getUserMedia({ audio: true, video: false });
          warn = '未检测到可用摄像头，已切换为接收对方视频 + 语音模式';
        } catch (e3) {
          state.localStream = null;
          warn = '未开启摄像头/麦克风权限，当前仅可观看其他成员画面';
        }
      }
    }
    const vs = document.getElementById('video-status');
    if (warn && vs) {
      vs.style.color = 'var(--muted)';
      vs.textContent = warn;
    }
    if (state.localStream) {
      state.localStream.getAudioTracks().forEach(t => { t.enabled = !state.micMuted; });
      state.localStream.getVideoTracks().forEach(t => { t.enabled = !state.camOff; });
    }
    return state.localStream;
  })();
  try {
    return await state.localStreamPromise;
  } finally {
    state.localStreamPromise = null;
  }
}

async function toggleVideoRoom() {
  if (state.joinedVideo) {
    leaveVideoRoom();
  } else {
    state.micMuted = false;
    state.camOff = false;
    await ensureWebLocalStream();
    const hasCam = Boolean(state.localStream && state.localStream.getVideoTracks().length > 0);
    state.camOff = !hasCam;
    state.joinedVideo = true;
    document.getElementById('btn-join-room').textContent = '离开房间';
    document.getElementById('btn-join-room').className = 'btn danger';
    document.getElementById('video-controls').classList.remove('hidden');
    document.getElementById('btn-mic').textContent = state.micMuted ? '麦克风：已静音' : '麦克风：开启';
    document.getElementById('btn-cam').textContent = state.camOff ? '摄像头：关闭' : '摄像头：开启';
    if (state.ws && state.ws.readyState === WebSocket.OPEN) {
      state.ws.send(JSON.stringify({ type: 'video_room_join', mediaType: 'video', micMuted: state.micMuted, camOff: state.camOff }));
    }
    renderVideoGrid();
    syncMeshPeers();
    startWebRelayPump();
  }
}

function leaveVideoRoom() {
  state.joinedVideo = false;
  stopWebRelayPump();
  if (state.ws && state.ws.readyState === WebSocket.OPEN) {
    state.ws.send(JSON.stringify({ type: 'video_room_leave', timestamp: Date.now() }));
  }
  state.peers.forEach(p => { try { p.pc.close(); } catch(e){} });
  state.peers.clear();
  state.earlyIceByPeer.clear();
  state.fallbackFramesByPeer.clear();
  if (state.localStream) {
    state.localStream.getTracks().forEach(t => t.stop());
    state.localStream = null;
  }
  state.localStreamPromise = null;
  document.getElementById('btn-join-room').textContent = '加入视频房';
  document.getElementById('btn-join-room').className = 'btn';
  document.getElementById('video-controls').classList.add('hidden');
  renderVideoGrid();
}

function toggleMic() {
  state.micMuted = !state.micMuted;
  if (state.localStream) state.localStream.getAudioTracks().forEach(t => t.enabled = !state.micMuted);
  document.getElementById('btn-mic').textContent = state.micMuted ? '麦克风：已静音' : '麦克风：开启';
  if (state.ws && state.joinedVideo) {
    state.ws.send(JSON.stringify({ type: 'video_room_toggle', micMuted: state.micMuted, camOff: state.camOff }));
  }
  renderVideoGrid();
}

function toggleCam() {
  state.camOff = !state.camOff;
  if (state.localStream) state.localStream.getVideoTracks().forEach(t => t.enabled = !state.camOff);
  document.getElementById('btn-cam').textContent = state.camOff ? '摄像头：关闭' : '摄像头：开启';
  if (state.ws && state.joinedVideo) {
    state.ws.send(JSON.stringify({ type: 'video_room_toggle', micMuted: state.micMuted, camOff: state.camOff }));
  }
  renderVideoGrid();
}

function createPeerEntry(peerId, serverJoinedAt) {
  if (state.peers.has(peerId)) {
    const cur = state.peers.get(peerId);
    if (cur && cur.pc.connectionState !== 'closed' && cur.pc.signalingState !== 'closed') {
      return cur;
    }
    try { cur.pc.close(); } catch (e) {}
    state.peers.delete(peerId);
  }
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
  const early = state.earlyIceByPeer.get(peerId) || [];
  state.earlyIceByPeer.delete(peerId);
  const now = Date.now();
  const entry = {
    pc,
    pendingIce: early.slice(),
    stream: new MediaStream(),
    streamVersion: 0,
    firstReadyAt: 0,
    makingOffer: false,
    iceRestartAttempted: false,
    connText: '连接中...',
    joinedAt: now,
    createdAt: now,
    serverJoinedAt: serverJoinedAt || 0,
    recoverySent: false,
    decodedFrames: 0
  };
  let hasAudio = false;
  let hasVideo = false;
  if (state.localStream) {
    state.localStream.getTracks().forEach(t => {
      pc.addTrack(t, state.localStream);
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
    let changed = false;
    const addTrackReplacingKind = (t) => {
      if (!t) return;
      entry.stream.getTracks().forEach(ex => {
        if (ex.kind === t.kind && ex.id !== t.id) {
          entry.stream.removeTrack(ex);
          changed = true;
        }
      });
      if (!entry.stream.getTracks().some(ex => ex.id === t.id)) {
        entry.stream.addTrack(t);
        changed = true;
      }
      t.onunmute = () => {
        entry.streamVersion++;
        renderVideoGrid();
      };
    };
    if (e.streams && e.streams[0]) {
      e.streams[0].getTracks().forEach(addTrackReplacingKind);
    }
    addTrackReplacingKind(e.track);
    if (changed) {
      entry.streamVersion++;
    }
    renderVideoGrid();
  };
  pc.oniceconnectionstatechange = async () => {
    const st = pc.iceConnectionState;
    if (st === 'checking') {
      entry.connText = '连接中...';
    } else if (st === 'connected' || st === 'completed') {
      entry.iceRestartAttempted = false;
      entry.firstReadyAt = 0;
      entry.connText = 'P2P已连通';
    } else if (st === 'failed') {
      if (state.user && state.user.id < peerId && !entry.iceRestartAttempted) {
        entry.iceRestartAttempted = true;
        entry.connText = '重连中...';
        try {
          pc.restartIce();
          entry.makingOffer = true;
          const offer = await pc.createOffer({ iceRestart: true });
          await pc.setLocalDescription(offer);
          if (state.ws && state.ws.readyState === WebSocket.OPEN) {
            state.ws.send(JSON.stringify({ type: 'call_offer', callId: 'family-video-room', targetMemberId: peerId, sdp: offer.sdp, mediaType: 'video' }));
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
    renderVideoGrid();
  };
  pc.onicecandidate = (e) => {
    if (e.candidate && state.ws && state.ws.readyState === WebSocket.OPEN) {
      state.ws.send(JSON.stringify({ type: 'call_ice', callId: 'family-video-room', targetMemberId: peerId, candidateJson: JSON.stringify(e.candidate) }));
    }
  };
  state.peers.set(peerId, entry);
  return entry;
}

function syncMeshPeers() {
  if (!state.joinedVideo || !state.user) return;
  state.videoSyncChain = state.videoSyncChain.then(async () => {
    if (!state.joinedVideo || !state.user) return;
    await ensureWebLocalStream();
    const byId = new Map();
    state.roomParticipants.forEach(p => byId.set(p.memberId, p));
    for (const [pid, entry] of state.peers.entries()) {
      const p = byId.get(pid);
      const joinedChanged = Boolean(p && p.joinedAt && entry.serverJoinedAt && p.joinedAt !== entry.serverJoinedAt);
      const closedDead = entry.pc.connectionState === 'closed' || entry.pc.signalingState === 'closed';
      if (!p || joinedChanged || closedDead) {
        try { entry.pc.close(); } catch(e){}
        state.peers.delete(pid);
        state.earlyIceByPeer.delete(pid);
        if (!p) state.fallbackFramesByPeer.delete(pid);
      }
    }
    const now = Date.now();
    for (const p of state.roomParticipants) {
      if (p.memberId === state.user.id) continue;
      let existing = state.peers.get(p.memberId);
      const shouldInitiate = !existing && state.user.id < p.memberId;
      const shouldRecover = Boolean(
        existing &&
        state.user.id > p.memberId &&
        !existing.recoverySent &&
        now - existing.createdAt > 2400 &&
        existing.pc.signalingState === 'stable' &&
        !existing.pc.remoteDescription
      );
      if (shouldInitiate || shouldRecover) {
        const entry = existing || createPeerEntry(p.memberId, p.joinedAt || 0);
        if (shouldRecover) entry.recoverySent = true;
        try {
          entry.makingOffer = true;
          const offer = await entry.pc.createOffer();
          await entry.pc.setLocalDescription(offer);
          if (state.ws && state.ws.readyState === WebSocket.OPEN) {
            state.ws.send(JSON.stringify({ type: 'call_offer', callId: 'family-video-room', targetMemberId: p.memberId, sdp: offer.sdp, mediaType: 'video' }));
          }
        } catch (e) {
        } finally {
          entry.makingOffer = false;
        }
      }
    }
    renderVideoGrid();
  }).catch(() => {});
}

async function flushMeshIce(entry) {
  const queued = entry.pendingIce.slice();
  entry.pendingIce = [];
  for (const c of queued) {
    try { await entry.pc.addIceCandidate(c); } catch(e){}
  }
}

function handleMeshOffer(f) {
  if (!state.user || (f.targetMemberId && f.targetMemberId !== state.user.id)) return;
  state.videoSyncChain = state.videoSyncChain.then(async () => {
    if (!state.joinedVideo || !state.user) return;
    await ensureWebLocalStream();
    const pInfo = state.roomParticipants.find(x => x.memberId === f.fromMemberId);
    const entry = createPeerEntry(f.fromMemberId, pInfo ? pInfo.joinedAt : 0);
    if (pInfo && pInfo.joinedAt && !entry.serverJoinedAt) entry.serverJoinedAt = pInfo.joinedAt;
    const polite = state.user.id < f.fromMemberId;
    const collision = entry.makingOffer || entry.pc.signalingState !== 'stable';
    if (collision) {
      if (!polite) return;
      await entry.pc.setLocalDescription({ type: 'rollback' });
    }
    await entry.pc.setRemoteDescription({ type: 'offer', sdp: f.sdp });
    await flushMeshIce(entry);
    const ans = await entry.pc.createAnswer();
    await entry.pc.setLocalDescription(ans);
    if (state.ws && state.ws.readyState === WebSocket.OPEN) {
      state.ws.send(JSON.stringify({ type: 'call_answer', callId: f.callId || 'family-video-room', targetMemberId: f.fromMemberId, sdp: ans.sdp }));
    }
    renderVideoGrid();
  }).catch(() => {});
}

function handleMeshAnswer(f) {
  if (!state.user || (f.targetMemberId && f.targetMemberId !== state.user.id)) return Promise.resolve();
  state.videoSyncChain = state.videoSyncChain.then(async () => {
    const entry = state.peers.get(f.fromMemberId);
    if (!entry || entry.pc.signalingState !== 'have-local-offer') return;
    await entry.pc.setRemoteDescription({ type: 'answer', sdp: f.sdp });
    await flushMeshIce(entry);
    renderVideoGrid();
  }).catch(() => {});
  return state.videoSyncChain;
}

async function handleMeshIce(f) {
  if (!state.user || (f.targetMemberId && f.targetMemberId !== state.user.id)) return;
  try {
    const c = JSON.parse(f.candidateJson);
    const entry = state.peers.get(f.fromMemberId);
    if (!entry) {
      const list = state.earlyIceByPeer.get(f.fromMemberId) || [];
      if (list.length < 128) list.push(c);
      state.earlyIceByPeer.set(f.fromMemberId, list);
      return;
    }
    if (!entry.pc.remoteDescription) entry.pendingIce.push(c);
    else await entry.pc.addIceCandidate(c);
  } catch(e){}
}

function getWebVideoDecodedFrames(v) {
  if (!v) return 0;
  try {
    if (typeof v.getVideoPlaybackQuality === 'function') {
      const q = v.getVideoPlaybackQuality();
      if (q && typeof q.totalVideoFrames === 'number') return q.totalVideoFrames;
    }
    if (typeof v.webkitDecodedFrameCount === 'number') return v.webkitDecodedFrameCount;
  } catch (e) {}
  return 0;
}

function isWebTileNativeActive(v, entry) {
  if (!v || !entry) return false;
  if (!entry.stream || !entry.stream.getVideoTracks().some(t => t.readyState === 'live')) return false;
  const st = entry.pc ? entry.pc.iceConnectionState : '';
  if (st !== 'connected' && st !== 'completed') return false;
  if (v.videoWidth <= 0 || v.readyState < 2 || v.paused) return false;
  const now = Date.now();
  if (!entry.firstReadyAt) {
    entry.firstReadyAt = now;
  }
  const hasCounter = (typeof v.getVideoPlaybackQuality === 'function') || ('webkitDecodedFrameCount' in v);
  const frames = getWebVideoDecodedFrames(v);
  if (frames > (entry.decodedFrames || 0)) {
    entry.decodedFrames = frames;
  }
  if (!hasCounter) return true;
  return (entry.decodedFrames || 0) > 0 || (now - entry.firstReadyAt < 2500);
}

function startWebRelayPump() {
  stopWebRelayPump();
  state.relayTimer = setInterval(async () => {
    if (!state.joinedVideo || !state.user || !state.ws || state.ws.readyState !== WebSocket.OPEN) return;
    if (!state.localStream || state.camOff || state.localStream.getVideoTracks().length === 0) return;
    if (state.ws.bufferedAmount > 163840) return;
    const needPeers = [];
    const now = Date.now();
    state.roomParticipants.forEach(p => {
      if (!state.user || p.memberId === state.user.id) return;
      const entry = state.peers.get(p.memberId);
      const grid = document.getElementById('video-grid');
      const tile = grid ? Array.from(grid.children).find(el => el.dataset && el.dataset.tileId === p.memberId) : null;
      const v = tile ? tile.querySelector('video') : null;
      const nativeReady = isWebTileNativeActive(v, entry);
      const stalled = !entry || entry.pc.iceConnectionState === 'failed' || entry.pc.iceConnectionState === 'disconnected' || (now - (entry.joinedAt || 0) > 1000);
      if (!nativeReady && stalled) needPeers.push(p.memberId);
    });
    if (!needPeers.length) return;
    const grid = document.getElementById('video-grid');
    const localTile = grid ? Array.from(grid.children).find(el => el.dataset && el.dataset.tileId === '__local__') : null;
    const visibleLocalV = localTile ? localTile.querySelector('video') : null;
    let sourceV = (visibleLocalV && visibleLocalV.videoWidth > 0) ? visibleLocalV : null;
    if (!sourceV) {
      const capEl = document.getElementById('web-relay-cap') || state.relayVideoEl;
      if (capEl) {
        state.relayVideoEl = capEl;
        if (capEl.srcObject !== state.localStream) {
          capEl.srcObject = state.localStream;
          capEl.play().catch(() => {});
        }
        if (capEl.videoWidth > 0) sourceV = capEl;
      }
    }
    if (!state.relayCanvas) {
      state.relayCanvas = document.createElement('canvas');
      state.relayCanvas.width = 320;
      state.relayCanvas.height = 240;
    }
    const ctx = state.relayCanvas.getContext('2d');
    if (!ctx) return;
    let captured = false;
    if (sourceV) {
      ctx.drawImage(sourceV, 0, 0, 320, 240);
      captured = true;
    } else if (typeof ImageCapture !== 'undefined') {
      const vt = state.localStream.getVideoTracks().find(t => t.readyState === 'live');
      if (vt) {
        try {
          const bmp = await new ImageCapture(vt).grabFrame();
          ctx.drawImage(bmp, 0, 0, 320, 240);
          if (typeof bmp.close === 'function') bmp.close();
          captured = true;
        } catch (e) {}
      }
    }
    if (!captured) return;
    const dataUrl = state.relayCanvas.toDataURL('image/jpeg', 0.48);
    needPeers.forEach(pid => {
      if (state.ws && state.ws.readyState === WebSocket.OPEN) {
        state.ws.send(JSON.stringify({ type: 'call_media_frame', callId: 'family-video-room', targetMemberId: pid, kind: 'video', payload: dataUrl }));
      }
    });
  }, 190);
  state.watchdogTimer = setInterval(() => {
    if (!state.joinedVideo) return;
    const grid = document.getElementById('video-grid');
    if (grid) {
      Array.from(grid.querySelectorAll('video')).forEach(v => {
        if (v.srcObject && v.videoWidth === 0) playWebTileVideo(v);
      });
    }
    syncMeshPeers();
    renderVideoGrid();
  }, 1000);
}

function stopWebRelayPump() {
  if (state.relayTimer) {
    clearInterval(state.relayTimer);
    state.relayTimer = null;
  }
  if (state.watchdogTimer) {
    clearInterval(state.watchdogTimer);
    state.watchdogTimer = null;
  }
  if (state.relayVideoEl) {
    state.relayVideoEl.srcObject = null;
    state.relayVideoEl = null;
  }
}

function handleWebRelayMediaFrame(f) {
  if (!f || !f.fromMemberId || !f.payload) return;
  if (f.kind === 'video') {
    state.fallbackFramesByPeer.set(f.fromMemberId, { src: f.payload, at: Date.now() });
    const grid = document.getElementById('video-grid');
    if (!grid) return;
    const tile = Array.from(grid.children).find(el => el.dataset && el.dataset.tileId === f.fromMemberId);
    if (tile) {
      const img = tile.querySelector('.video-fallback');
      const v = tile.querySelector('video');
      const ph = tile.querySelector('.video-ph');
      const entry = state.peers.get(f.fromMemberId);
      if (img) img.src = f.payload;
      if (!isWebTileNativeActive(v, entry)) {
        if (img) img.style.display = 'block';
        if (ph) ph.style.display = 'none';
        const st = tile.querySelector('.lbl-state');
        if (st) st.textContent = 'WS中继';
      }
    }
  }
}

function playWebTileVideo(v) {
  if (!v) return;
  v.play().catch(() => {
    if (!v.muted) {
      v.muted = true;
      v.play().catch(() => {});
    }
  });
}

function ensureWebVideoTile(grid, tileId) {
  let tile = Array.from(grid.children).find(el => el.dataset && el.dataset.tileId === tileId);
  if (!tile) {
    tile = document.createElement('div');
    tile.className = 'video-tile';
    tile.dataset.tileId = tileId;

    const v = document.createElement('video');
    v.autoplay = true;
    v.playsInline = true;
    v.setAttribute('webkit-playsinline', '');
    v.onloadedmetadata = () => { playWebTileVideo(v); };
    v.onloadeddata = () => { playWebTileVideo(v); };
    v.onplaying = () => { renderVideoGrid(); };
    v.onresize = () => { playWebTileVideo(v); renderVideoGrid(); };
    if (tileId !== '__local__') {
      tile.onclick = () => {
        if (v.muted) {
          v.muted = false;
          v.play().catch(() => {});
        }
      };
    }

    const ph = document.createElement('div');
    ph.className = 'video-ph';
    const phChar = document.createElement('div');
    phChar.className = 'ph-char';
    const phSub = document.createElement('div');
    phSub.className = 'video-ph-sub';
    ph.appendChild(phChar);
    ph.appendChild(phSub);

    const fbImg = document.createElement('img');
    fbImg.className = 'video-fallback';
    fbImg.alt = '';

    const lbl = document.createElement('div');
    lbl.className = 'video-label';
    const nameSpan = document.createElement('span');
    nameSpan.className = 'lbl-name';
    const stateSpan = document.createElement('span');
    stateSpan.className = 'lbl-state';
    lbl.appendChild(nameSpan);
    lbl.appendChild(stateSpan);

    tile.appendChild(ph);
    tile.appendChild(v);
    tile.appendChild(fbImg);
    tile.appendChild(lbl);
    grid.appendChild(tile);
  }
  return tile;
}

function renderVideoGrid() {
  const grid = document.getElementById('video-grid');
  if (!grid) return;
  const expectedIds = new Set();

  if (state.joinedVideo) {
    expectedIds.add('__local__');
    const localTile = ensureWebVideoTile(grid, '__local__');
    const localV = localTile.querySelector('video');
    const localPh = localTile.querySelector('.video-ph');
    const localHasVideo = Boolean(state.localStream && state.localStream.getVideoTracks().length > 0 && !state.camOff);
    localV.muted = true;
    if (state.localStream && localV.srcObject !== state.localStream) {
      localV.srcObject = state.localStream;
      localV.play().catch(() => {});
    }
    localV.style.display = localHasVideo ? 'block' : 'none';
    localV.style.opacity = '1';
    localPh.style.display = localHasVideo ? 'none' : 'flex';
    localPh.querySelector('.ph-char').textContent = (state.user?.displayName || '我').slice(0, 1);
    localPh.querySelector('.video-ph-sub').textContent = state.camOff ? '摄像头已关' : (state.localStream ? '语音在线' : '仅观看模式');
    localTile.querySelector('.lbl-name').textContent = '我（' + (state.user?.displayName || '成员') + '）';
    localTile.querySelector('.lbl-state').textContent = state.micMuted ? '静音' : '麦开';
  }

  state.roomParticipants.forEach(p => {
    if (state.user && p.memberId === state.user.id) return;
    expectedIds.add(p.memberId);
    const peerEntry = state.peers.get(p.memberId);
    const tile = ensureWebVideoTile(grid, p.memberId);
    const v = tile.querySelector('video');
    const fbImg = tile.querySelector('.video-fallback');
    const ph = tile.querySelector('.video-ph');

    const hasLiveTrack = Boolean(
      peerEntry &&
      peerEntry.stream &&
      peerEntry.stream.getVideoTracks().some(t => t.readyState === 'live') &&
      !p.camOff
    );
    const hasAnyTrack = Boolean(peerEntry && peerEntry.stream && peerEntry.stream.getTracks().length > 0);
    if (peerEntry && peerEntry.stream && hasAnyTrack) {
      const verStr = String(peerEntry.streamVersion || 0);
      if (!v.srcObject || v.dataset.streamVer !== verStr) {
        v.srcObject = new MediaStream(peerEntry.stream.getTracks());
        v.dataset.streamVer = verStr;
        playWebTileVideo(v);
      }
    }
    const hasNativeRendered = !p.camOff && isWebTileNativeActive(v, peerEntry);
    const fbRec = state.fallbackFramesByPeer.get(p.memberId);
    const hasFreshFallback = Boolean(!p.camOff && fbRec && fbRec.src && (Date.now() - fbRec.at < 5000));
    if (fbRec && Date.now() - fbRec.at >= 5000) {
      state.fallbackFramesByPeer.delete(p.memberId);
    }
    v.style.display = hasLiveTrack ? 'block' : 'none';
    v.style.opacity = '1';
    if (hasFreshFallback && !hasNativeRendered) {
      if (fbImg.src !== fbRec.src) fbImg.src = fbRec.src;
      fbImg.style.display = 'block';
    } else {
      fbImg.style.display = 'none';
    }
    ph.style.display = (hasNativeRendered || hasFreshFallback) ? 'none' : 'flex';
    ph.querySelector('.ph-char').textContent = (p.displayName || '家').slice(0, 1);
    ph.querySelector('.video-ph-sub').textContent = p.camOff
      ? '摄像头已关'
      : (peerEntry && peerEntry.connText ? peerEntry.connText : '等待对方画面...');

    tile.querySelector('.lbl-name').textContent = p.displayName || '成员';
    const stParts = [p.micMuted ? '静音' : '在线'];
    if (hasNativeRendered) stParts.push('P2P高清');
    else if (hasFreshFallback) stParts.push('WS中继');
    else if (peerEntry && peerEntry.connText) stParts.push(peerEntry.connText);
    tile.querySelector('.lbl-state').textContent = stParts.join(' · ');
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

const msgListBox = document.getElementById('msg-list');
if (msgListBox) {
  msgListBox.addEventListener('contextmenu', function(e) { e.preventDefault(); });
  msgListBox.addEventListener('copy', function(e) { e.preventDefault(); });
}

window.addEventListener('pagehide', function() {
  if (state.memoryOnlyChat) {
    clearLocalDistStorageAll();
  }
});

setInterval(pruneExpiredBrowserMessages, 60000);

if (state.memoryOnlyChat) {
  clearLocalDistStorageAll();
} else if (state.autoCleanMinutes > 0) {
  pruneExpiredBrowserMessages();
}
renderHistoryPolicyUi();
renderDomains();
if (state.token && state.user) { enterWorkspace(); }
</script>
</body>
</html>
""".trimIndent()
}
