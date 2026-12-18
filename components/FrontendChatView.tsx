'use client';

import { useEffect, useMemo, useRef, useState, useSyncExternalStore } from 'react';
import {
  AlertTriangle,
  ArrowLeft,
  ArrowLeftRight,
  AtSign,
  Check,
  CheckCircle2,
  Copy,
  Cpu,
  Download,
  FileText,
  Film,
  Globe,
  KeyRound,
  Lock,
  LogOut,
  MessageSquare,
  Mic,
  MicOff,
  Music,
  Phone,
  PhoneOff,
  Play,
  RefreshCw,
  RotateCcw,
  Search,
  Send,
  Server,
  Settings,
  Share2,
  ShieldCheck,
  SlidersHorizontal,
  Sparkles,
  Square,
  Trash2,
  UserPlus,
  Users,
  Video,
  VideoOff,
  X,
} from 'lucide-react';

export interface AuthorizedPhoneEntry {
  phone: string;
  note?: string;
  passcode: string;
  usedByMemberId?: string | null;
  usedByDisplayName?: string | null;
  createdAt: number;
}

export interface FamilyMember {
  id: string;
  phone?: string;
  displayName: string;
  roleLabel: string;
  online: boolean;
  pin: string;
  isAdmin?: boolean;
}

export interface ChatRoom {
  id: string;
  name: string;
  description: string;
  createdAt: number;
  isPrivate?: boolean;
  isPublic?: boolean;
  visibleToAll?: boolean;
  visibleMemberIds?: string[];
  channelKey?: string;
  aiEnabled?: boolean;
  autoCleanDays?: number;
}

export interface ChatMessage {
  id: string;
  roomId: string;
  senderId: string;
  senderName: string;
  senderRole: string;
  plaintext: string;
  ciphertextPreview: string;
  ivPreview: string;
  createdAt: number;
}

export interface ServerState {
  running: boolean;
  familyName: string;
  port: number;
  tunnelKind: 'none' | 'dedicated';
  tunnelProtocol: 'http2';
  tunnelRunning: boolean;
  tunnelPublicUrl: string | null;
  fallbackDomains?: string[];
  tunnelToken: string;
  paired: boolean;
  boundFamilyId: string;
  authorizedAdminAccount: string;
  adminPasscode: string;
  registrationLocked: boolean;
  authorizedPhones: AuthorizedPhoneEntry[];
}

export interface SavedFrontendAccount {
  accountKey: string;
  familyKey: string;
  familyId: string;
  familyName: string;
  serverUrl: string;
  fallbackDomains?: string[];
  userId: string;
  phone?: string;
  displayName: string;
  roleLabel: string;
  isAdmin: boolean;
  passphrase: string;
  loggedIn: boolean;
}

export interface PasscodePreset {
  label: string;
  mode: 'password' | 'passcode';
  targetInput: string;
  account: string;
  phone: string;
  passcode: string;
  displayName: string;
  password: string;
}

export interface AvailableBackendTarget {
  familyKey: string;
  familyName: string;
  domain: string;
  fallbackDomains?: string[];
  connectPayload: string;
  unusedHc2Code?: string;
  unusedHc2Label?: string;
  running: boolean;
}

export type ProbeServerResult =
  | {
      ok: true;
      serverUrl: string;
      familyId: string;
      familyName: string;
      registrationLocked: boolean;
      fallbackDomains: string[];
      usedFallback?: boolean;
      connectionMode?: 'tsnet' | 'tunnel';
      hc2Code?: string;
      hc2MemberLabel?: string;
    }
  | { ok: false; error: string };

export type AdminRole = 'primary' | 'standby';

export interface TailscaleDevice {
  id: string;
  hostname: string;
  ip: string;
  os: string;
  online: boolean;
  tags: string[];
  joinedAt: number;
}

export interface IssuedHc2Code {
  code: string;
  authKey: string;
  memberLabel: string;
  used: boolean;
  usedBy?: string;
  issuedBy: AdminRole;
  createdAt: number;
}

export interface VideoRoomParticipant {
  id: string;
  displayName: string;
  roleLabel: string;
  micMuted: boolean;
  camOff: boolean;
  isLocal?: boolean;
}

type ClientScreenMode = 'chat' | 'admin' | 'connect';
type MemberFeatureTab = 'chat' | 'contacts' | 'ai' | 'profile' | 'domains' | 'admin-console';
type PersonalAiSubTab = 'chat' | 'image' | 'music' | 'models';

const VOICE_MSG_PREFIX = '__HEARTH_VOICE__:';
const IMAGE_MSG_PREFIX = '__HEARTH_IMAGE__:';
const FILE_MSG_PREFIX = '__HEARTH_FILE__:';
const AI_SENDER_ID = 'ai-assistant';
const AI_SENDER_ROLE = 'AI助手';
const MAX_FAMILY_SLOTS = 10;

interface FrontendChatViewProps {
  server: ServerState;
  members: FamilyMember[];
  rooms: ChatRoom[];
  messages: ChatMessage[];
  currentUserId: string;
  savedAccounts: SavedFrontendAccount[];
  activeAccountKey: string;
  activePassphrase: string;
  presets: PasscodePreset[];
  availableBackendTargets?: AvailableBackendTarget[];
  latestAuthorizedEntry: AuthorizedPhoneEntry | null;
  aiPendingRoomId?: string | null;
  aiError?: string | null;
  receivedFallbackDomains: string[];
  activeDomainUrl: string;
  simulatedPrimaryDown: boolean;
  standbyFailoverActive?: boolean;
  p2pOnlyActive?: boolean;
  standbyBufferedCount?: number;
  p2pOutboxCount?: number;
  onSimulateIncomingP2pMessage?: (roomId: string) => void;
  onSaveMemberFallbackDomains: (domains: string[]) => void;
  onSwitchActiveDomain: (domain: string) => void;
  onProbeFallbackFailover: () => { ok: boolean; switchedTo?: string; message: string };
  videoParticipants: VideoRoomParticipant[];
  inVideoRoom: boolean;
  invitedVideoMemberIds?: string[];
  videoRoomHostName?: string;
  myVideoMicMuted: boolean;
  myVideoCamOff: boolean;
  onJoinVideoRoom: (invitedMemberIds?: string[]) => void;
  onInviteVideoMembers?: (memberIds: string[]) => void;
  onLeaveVideoRoom: () => void;
  onToggleVideoMic: () => void;
  onToggleVideoCam: () => void;
  onToggleSimulatedRemoteParticipant?: () => void;
  onDismissAiError?: () => void;
  onSwitchSavedAccount: (accountKey: string) => void;
  onReloginSavedAccount: (accountKey: string, password: string) => string | null;
  onLogoutCurrentAccount: () => void;
  onProbeTargetOrDomain: (rawInput: string) => ProbeServerResult;
  onConnectWithPassword: (params: {
    targetInput: string;
    account: string;
    password: string;
  }) => { ok: true } | { ok: false; error: string };
  onConnectWithPasscode: (params: {
    targetInput: string;
    phone: string;
    passcode: string;
    displayName: string;
    password: string;
  }) => { ok: true } | { ok: false; error: string };
  onUpdateRoomConfig: (
    roomId: string,
    visibleToAll: boolean,
    visibleMemberIds: string[],
    aiEnabled: boolean
  ) => void;
  onCreatePrivateRoom?: (
    name: string,
    description: string,
    memberIds: string[]
  ) => { ok: true; roomId: string } | { ok: false; error: string };
  onDeletePrivateRoom?: (roomId: string) => void;
  onOpenDirectRoom?: (peerId: string) => { ok: true; roomId: string } | { ok: false; error: string };
  onWipeRoomMessages?: (roomId: string) => void;
  onSendMessage: (roomId: string, text: string, passphrase: string) => void;
  onAuthorizePhone: (phone: string, note: string) => { ok: true; entry: AuthorizedPhoneEntry } | { ok: false; error: string };
  onRevokeAuthorizedPhone: (phone: string) => void;
  onAdminResetMemberPin: (memberId: string, newPin: string) => void;
  onAdminRemoveMember: (memberId: string) => void;
  onCopyToClipboard: (text: string) => void;
  adminConsoleContent?: React.ReactNode;
  adminConsoleLabel?: string;
  defaultMemberTab?: MemberFeatureTab;
  allowQuickAdmin?: boolean;
  showDomainsTab?: boolean;
  memberOnlyMode?: boolean;
  onConnectWithTsnetCode?: (params: {
    code: string;
    displayName: string;
    appLockPin: string;
  }) => { ok: true } | { ok: false; error: string };
  onChangeMemberPin?: (currentPin: string, newPin: string) => string | null;
  onToggleRegistrationLock?: (locked: boolean) => void;
  memoryOnlyChat?: boolean;
  localAutoCleanMinutes?: number;
  onToggleMemoryOnlyChat?: (enabled: boolean) => void;
  onChangeLocalAutoCleanMinutes?: (minutes: number) => void;
  onClearAllLocalHistory?: () => void;
  unifiedAppMode?: boolean;
  hasAppLock?: boolean;
  appLocked?: boolean;
  onUnlockAppLock?: (pin: string) => string | null;
  onLockAppLocally?: () => void;
  onSetOrUpdateAppLock?: (currentPin: string, newPin: string) => string | null;
  onDisableAppLock?: (currentPin: string) => string | null;
  adminAuthorized?: boolean;
  onVerifyAdminOtp?: (code: string, otpVerifyUrl?: string) => { ok: true } | { ok: false; error: string };
  onUpdateNickname?: (nickname: string) => string | null;
  selfHostedConsoleNode?: React.ReactNode;
  selfHostedConsoleOpen?: boolean;
  onOpenSelfHostedConsole?: () => void;
  localHostFamilyName?: string;
  localHostAdminAccount?: string;
  onSwitchToLocalHost?: () => void;
}

const emptySubscribe = () => () => {};

function useIsHydrated(): boolean {
  return useSyncExternalStore(
    emptySubscribe,
    () => true,
    () => false
  );
}

function formatTime(ts: number, hydrated: boolean): string {
  const date = new Date(ts);
  const hh = String(hydrated ? date.getHours() : date.getUTCHours()).padStart(2, '0');
  const mm = String(hydrated ? date.getMinutes() : date.getUTCMinutes()).padStart(2, '0');
  return `${hh}:${mm}`;
}

function formatDurationClock(totalSeconds: number): string {
  const mins = Math.floor(totalSeconds / 60);
  const secs = totalSeconds % 60;
  return `${String(mins).padStart(2, '0')}:${String(secs).padStart(2, '0')}`;
}

function formatClientRetentionLabel(minutes: number): string {
  if (!minutes || minutes <= 0) return '关闭';
  if (minutes < 60) return `${minutes}分钟`;
  if (minutes < 1440) return `${Math.floor(minutes / 60)}小时`;
  return `${Math.floor(minutes / 1440)}天`;
}

function isDomainOrUuidLabel(value: string, serverUrl: string): boolean {
  const trimmed = value.trim();
  if (!trimmed) return true;
  const host = serverUrl
    .trim()
    .replace(/^https?:\/\//i, '')
    .split('/')[0]
    .split(':')[0];
  if (host && trimmed.toLowerCase() === host.toLowerCase()) return true;
  if (trimmed.includes('://') || trimmed.includes('.')) return true;
  return /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i.test(trimmed);
}

function orderedAccountNumber(accountKey: string, savedAccounts: SavedFrontendAccount[]): number {
  const ordered = [...savedAccounts].sort((a, b) => a.accountKey.localeCompare(b.accountKey));
  const idx = ordered.findIndex((a) => a.accountKey === accountKey);
  return idx >= 0 ? idx + 1 : 1;
}

function formatFamilyLabel(
  account: SavedFrontendAccount | null,
  savedAccounts: SavedFrontendAccount[],
  fallbackName = '',
  fallbackServerUrl = ''
): string {
  if (savedAccounts.length > 1) {
    const active = account ?? savedAccounts[0] ?? null;
    const num = active ? orderedAccountNumber(active.accountKey, savedAccounts) : 1;
    return `家庭 ${num}`;
  }
  const rawName = (account?.familyName ?? fallbackName).trim();
  const url = account?.serverUrl ?? fallbackServerUrl;
  return !isDomainOrUuidLabel(rawName, url) ? rawName : '我的家庭';
}

function normalizeMemberDomainInput(raw: string): string | null {
  const trimmed = raw.trim().replace(/\/+$/, '');
  if (!trimmed) return null;
  if (/^http:\/\//i.test(trimmed)) return null;
  const withScheme = /^https:\/\//i.test(trimmed) ? trimmed : `https://${trimmed}`;
  try {
    const parsed = new URL(withScheme);
    if (!parsed.hostname || !parsed.hostname.includes('.')) return null;
    const portPart = parsed.port ? `:${parsed.port}` : '';
    return `https://${parsed.hostname.toLowerCase()}${portPart}`;
  } catch {
    return null;
  }
}

function parseVoicePayload(plaintext: string): { seconds: number; dataBase64: string } | null {
  if (!plaintext.startsWith(VOICE_MSG_PREFIX)) return null;
  const rest = plaintext.slice(VOICE_MSG_PREFIX.length);
  const sepIdx = rest.indexOf(':');
  const secStr = sepIdx >= 0 ? rest.slice(0, sepIdx) : rest;
  const dataBase64 = sepIdx >= 0 ? rest.slice(sepIdx + 1) : '';
  const seconds = Math.max(1, Number.parseInt(secStr, 10) || 1);
  return { seconds, dataBase64 };
}

function inferAudioMimeType(base64Data: string): string {
  const head = base64Data.slice(0, 24);
  if (head.startsWith('GkXf')) return 'audio/webm';
  if (head.startsWith('T2dn')) return 'audio/ogg';
  if (head.startsWith('UklG')) return 'audio/wav';
  try {
    const decodedHead = typeof atob === 'function' ? atob(base64Data.slice(0, 16)) : '';
    if (decodedHead.includes('ftyp')) return 'audio/mp4';
  } catch {
    // Ignore non-standard base64 headers and fall back to audio/webm
  }
  return 'audio/webm';
}

function parseImagePayload(
  plaintext: string
): { mimeType: string; base64Data: string; caption: string } | null {
  if (!plaintext.startsWith(IMAGE_MSG_PREFIX)) return null;
  const rest = plaintext.slice(IMAGE_MSG_PREFIX.length);
  const pipeIdx = rest.indexOf('|');
  const header = pipeIdx >= 0 ? rest.slice(0, pipeIdx) : rest;
  const caption = pipeIdx >= 0 ? rest.slice(pipeIdx + 1).trim() : '';
  const semiIdx = header.indexOf(';');
  const mimeType = semiIdx >= 0 ? header.slice(0, semiIdx) || 'image/jpeg' : 'image/jpeg';
  const base64Data = semiIdx >= 0 ? header.slice(semiIdx + 1).trim() : header.trim();
  return { mimeType, base64Data, caption };
}

function inferWebMimeType(fileName: string, reportedMime?: string): string {
  const clean = (reportedMime ?? '').split(';')[0].trim().toLowerCase();
  if (clean && clean !== 'application/octet-stream' && clean !== 'binary/octet-stream') {
    return clean;
  }
  const ext = (fileName.split('.').pop() ?? '').toLowerCase();
  const map: Record<string, string> = {
    mp4: 'video/mp4',
    m4v: 'video/mp4',
    mov: 'video/quicktime',
    webm: 'video/webm',
    '3gp': 'video/3gpp',
    '3gpp': 'video/3gpp',
    mkv: 'video/x-matroska',
    avi: 'video/x-msvideo',
    jpg: 'image/jpeg',
    jpeg: 'image/jpeg',
    png: 'image/png',
    gif: 'image/gif',
    webp: 'image/webp',
    heic: 'image/heic',
    heif: 'image/heif',
    m4a: 'audio/mp4',
    aac: 'audio/aac',
    mp3: 'audio/mpeg',
    ogg: 'audio/ogg',
    wav: 'audio/wav',
    flac: 'audio/flac',
    pdf: 'application/pdf',
  };
  return map[ext] || clean || 'application/octet-stream';
}

function parseFilePayload(
  plaintext: string
): { mimeType: string; sizeBytes: number; fileName: string; mediaSrc: string; isObjectUrl: boolean; caption: string } | null {
  if (!plaintext.startsWith(FILE_MSG_PREFIX)) return null;
  const rest = plaintext.slice(FILE_MSG_PREFIX.length);
  const pipeIdx = rest.indexOf('|');
  const header = pipeIdx >= 0 ? rest.slice(0, pipeIdx) : rest;
  const caption = pipeIdx >= 0 ? rest.slice(pipeIdx + 1).trim() : '';
  const parts = header.split(';');
  if (parts.length < 4) return null;
  const fileName = parts[2] || 'shared_file';
  const mimeType = inferWebMimeType(fileName, parts[0]);
  const sizeBytes = Math.max(0, Number.parseInt(parts[1] || '0', 10) || 0);
  const rawPayload = parts.slice(3).join(';').trim();
  const isObjectUrl = rawPayload.startsWith('blob:') || rawPayload.startsWith('http://') || rawPayload.startsWith('https://');
  const mediaSrc = !rawPayload
    ? ''
    : isObjectUrl
      ? rawPayload
      : `data:${mimeType};base64,${rawPayload}`;
  return { mimeType, sizeBytes, fileName, mediaSrc, isObjectUrl, caption };
}

function formatFileSize(bytes: number): string {
  if (!bytes || bytes <= 0) return '未知大小';
  if (bytes < 1024) return `${bytes} B`;
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`;
  return `${(bytes / (1024 * 1024)).toFixed(2)} MB`;
}

type MessageSegment =
  | { type: 'text'; text: string }
  | { type: 'table'; headers: string[]; rows: string[][] };

function parsePipeCells(line: string): string[] {
  return line
    .trim()
    .replace(/^\|/, '')
    .replace(/\|$/, '')
    .split('|')
    .map((c) => c.trim());
}

function isMarkdownSeparatorLine(line: string): boolean {
  const trimmed = line.trim();
  if (!trimmed.includes('|') || !trimmed.includes('-')) return false;
  const cells = parsePipeCells(trimmed);
  return (
    cells.length > 0 &&
    cells.every((cell) => cell.length > 0 && /^[-:\s]+$/.test(cell))
  );
}

function splitMessageIntoSegments(text: string): MessageSegment[] {
  const lines = text.split(/\r?\n/);
  const segments: MessageSegment[] = [];
  let textBuf: string[] = [];

  const flushText = () => {
    const joined = textBuf.join('\n').trim();
    if (joined) segments.push({ type: 'text', text: joined });
    textBuf = [];
  };

  let i = 0;
  while (i < lines.length) {
    const line = lines[i];
    const nextLine = lines[i + 1];
    if (line.includes('|') && nextLine && isMarkdownSeparatorLine(nextLine)) {
      const headers = parsePipeCells(line);
      if (headers.length >= 2) {
        flushText();
        const rows: string[][] = [];
        i += 2;
        while (i < lines.length && lines[i].trim().startsWith('|') && lines[i].includes('|')) {
          const rowCells = parsePipeCells(lines[i]);
          if (rowCells.length > 0) {
            rows.push(headers.map((_, colIdx) => rowCells[colIdx] ?? ''));
          }
          i += 1;
        }
        segments.push({ type: 'table', headers, rows });
        continue;
      }
    }
    textBuf.push(line);
    i += 1;
  }
  flushText();
  return segments.length > 0 ? segments : [{ type: 'text', text }];
}

function aiHintForRoom(room: ChatRoom | null): string {
  switch (room?.channelKey) {
    case 'homework':
      return 'AI 作业辅导已开启：发送作业照片或题目后自动生成通俗解答';
    case 'table':
      return 'AI 表格整理已开启：发送图片或杂乱文本后自动整理成规范表格';
    case 'tasks':
      return 'AI 任务助手已开启：发送待办消息后自动拆解家庭分工清单';
    default:
      return 'AI 助手已开启：发送消息或图片后自动识别并回复';
  }
}

function normalizePhone(raw: string): string {
  return raw.trim().replace(/[\s-]+/g, '');
}

function computeOccupiedFamilySlots(server: ServerState, members: FamilyMember[]): number {
  const slots = new Set<string>();
  const normAdmin = normalizePhone(server.authorizedAdminAccount);
  let hasAdminSlot = false;
  if (normAdmin) {
    slots.add(`phone:${normAdmin.toLowerCase()}`);
    hasAdminSlot = true;
  }
  for (const entry of server.authorizedPhones) {
    const p = normalizePhone(entry.phone);
    if (p) slots.add(`phone:${p.toLowerCase()}`);
  }
  for (const m of members) {
    const p = normalizePhone(m.phone ?? '');
    if (m.isAdmin) {
      if (p) {
        slots.add(`phone:${p.toLowerCase()}`);
        hasAdminSlot = true;
      } else if (!hasAdminSlot) {
        slots.add('admin-slot');
        hasAdminSlot = true;
      }
    } else if (p) {
      slots.add(`phone:${p.toLowerCase()}`);
    } else {
      slots.add(`member:${m.id}`);
    }
  }
  if (!hasAdminSlot) slots.add('admin-slot');
  return slots.size;
}

const MENTION_DRAFT_REGEX = /(^|[\s，。！？、,.!?])@([^\s@]{0,20})$/;

function isMentionableMember(
  member: FamilyMember,
  currentUserId: string | undefined,
  activeRoom: ChatRoom | null
): boolean {
  if (member.id === currentUserId) return false;
  if (member.id === AI_SENDER_ID || member.roleLabel === AI_SENDER_ROLE) return false;
  if (!member.displayName.trim()) return false;
  if (activeRoom && activeRoom.visibleToAll === false) {
    return Boolean(member.isAdmin || activeRoom.visibleMemberIds?.includes(member.id));
  }
  return true;
}

function extractMentionQuery(draft: string): string | null {
  const match = MENTION_DRAFT_REGEX.exec(draft);
  return match ? (match[2] ?? '') : null;
}

function applyMemberMention(
  draft: string,
  memberName: string,
  hasInlineTrigger: boolean
): string {
  const cleanName = memberName.trim();
  if (!cleanName) return draft;
  const token = `@${cleanName} `;
  if (hasInlineTrigger) {
    const match = MENTION_DRAFT_REGEX.exec(draft);
    if (match) {
      const start = match.index + (match[1]?.length ?? 0);
      return `${draft.slice(0, start)}${token}`;
    }
  }
  if (!draft) return token;
  return /\s$/.test(draft) ? `${draft}${token}` : `${draft} ${token}`;
}

function collectKnownMentionNames(members: FamilyMember[]): string[] {
  const names = members
    .filter((m) => m.id !== AI_SENDER_ID && m.roleLabel !== AI_SENDER_ROLE)
    .map((m) => m.displayName.trim())
    .filter(Boolean);
  return Array.from(new Set(names)).sort((a, b) => b.length - a.length);
}

function isMentionBoundaryBefore(text: string, atIndex: number): boolean {
  if (atIndex <= 0) return true;
  const prev = text[atIndex - 1];
  return !/[a-zA-Z0-9_\u4e00-\u9fa5]/.test(prev);
}

function isMentionBoundaryAfter(text: string, endIndex: number): boolean {
  if (endIndex >= text.length) return true;
  const next = text[endIndex];
  return /[\s，。！？、,.!?:;：；)）」』\]>/]/.test(next);
}

interface MentionSpan {
  start: number;
  end: number;
  name: string;
}

function findMentionSpans(text: string, knownNames: string[]): MentionSpan[] {
  if (!text || knownNames.length === 0 || !text.includes('@')) return [];
  const spans: MentionSpan[] = [];
  let i = 0;
  while (i < text.length) {
    if (text[i] === '@' && isMentionBoundaryBefore(text, i)) {
      const matched = knownNames.find((name) => {
        const end = i + 1 + name.length;
        return (
          end <= text.length &&
          text.slice(i + 1, end) === name &&
          isMentionBoundaryAfter(text, end)
        );
      });
      if (matched) {
        const end = i + 1 + matched.length;
        spans.push({ start: i, end, name: matched });
        i = end;
        continue;
      }
    }
    i += 1;
  }
  return spans;
}

function containsMemberMention(
  text: string,
  targetName: string,
  knownNames: string[]
): boolean {
  const cleanTarget = targetName.trim();
  if (!cleanTarget) return false;
  const searchNames = Array.from(new Set([...knownNames, cleanTarget])).sort(
    (a, b) => b.length - a.length
  );
  return findMentionSpans(text, searchNames).some((s) => s.name === cleanTarget);
}

function renderTextWithMentions(
  text: string,
  knownNames: string[],
  isMine: boolean,
  currentUserName?: string
): React.ReactNode {
  const spans = findMentionSpans(text, knownNames);
  if (spans.length === 0) return text;

  const nodes: React.ReactNode[] = [];
  let cursor = 0;
  spans.forEach((span, idx) => {
    if (span.start > cursor) {
      nodes.push(text.slice(cursor, span.start));
    }
    const isMe = Boolean(currentUserName && span.name === currentUserName);
    const cls = isMe
      ? isMine
        ? 'font-bold text-white bg-[#0C4A42] px-1 rounded'
        : 'font-bold text-[#0F6E63] bg-[#E3F3F0] px-1 rounded'
      : isMine
        ? 'font-bold underline decoration-white/70 underline-offset-2'
        : 'font-semibold text-[#0F6E63]';
    nodes.push(
      <span key={`m-${idx}-${span.start}`} className={cls}>
        {text.slice(span.start, span.end)}
      </span>
    );
    cursor = span.end;
  });
  if (cursor < text.length) {
    nodes.push(text.slice(cursor));
  }
  return nodes;
}

async function compressImageToJpegBase64(file: File): Promise<{ mimeType: string; base64: string }> {
  const dataUrl = await new Promise<string>((resolve, reject) => {
    const reader = new FileReader();
    reader.onload = () => resolve(String(reader.result ?? ''));
    reader.onerror = () => reject(new Error('读取图片失败'));
    reader.readAsDataURL(file);
  });

  const img = await new Promise<HTMLImageElement>((resolve, reject) => {
    const image = new Image();
    image.onload = () => resolve(image);
    image.onerror = () => reject(new Error('解析图片失败'));
    image.src = dataUrl;
  });

  const maxEdge = 1024;
  const scale = Math.min(maxEdge / Math.max(img.width, 1), maxEdge / Math.max(img.height, 1), 1);
  const canvas = document.createElement('canvas');
  canvas.width = Math.max(1, Math.round(img.width * scale));
  canvas.height = Math.max(1, Math.round(img.height * scale));
  const ctx = canvas.getContext('2d');
  if (!ctx) throw new Error('无法初始化图片画布');
  ctx.drawImage(img, 0, 0, canvas.width, canvas.height);
  const compressed = canvas.toDataURL('image/jpeg', 0.78);
  const base64 = compressed.includes(',') ? compressed.split(',')[1] : compressed;
  return { mimeType: 'image/jpeg', base64 };
}

async function readFileAsBase64(file: File): Promise<{ mimeType: string; fileName: string; sizeBytes: number; base64: string }> {
  const dataUrl = await new Promise<string>((resolve, reject) => {
    const reader = new FileReader();
    reader.onload = () => resolve(String(reader.result ?? ''));
    reader.onerror = () => reject(new Error('读取文件失败'));
    reader.readAsDataURL(file);
  });
  const base64 = dataUrl.includes(',') ? dataUrl.split(',')[1] : dataUrl;
  const fileName = file.name || 'shared_file';
  return {
    mimeType: inferWebMimeType(fileName, file.type),
    fileName,
    sizeBytes: file.size,
    base64,
  };
}

function LiveRemoteVideoCanvas({
  peerId,
  displayName,
  roleLabel,
  compact = false,
  getSelfInstanceId,
}: {
  peerId: string;
  displayName: string;
  roleLabel: string;
  compact?: boolean;
  getSelfInstanceId?: () => string;
}) {
  const canvasRef = useRef<HTMLCanvasElement | null>(null);
  const remoteImgRef = useRef<{ img: HTMLImageElement; updatedAt: number } | null>(null);
  const getSelfIdRef = useRef(getSelfInstanceId);

  useEffect(() => {
    getSelfIdRef.current = getSelfInstanceId;
  }, [getSelfInstanceId]);

  useEffect(() => {
    if (typeof BroadcastChannel === 'undefined') return;
    let closed = false;
    let ch: BroadcastChannel | null = null;
    try {
      ch = new BroadcastChannel('hearth-preview-video-relay');
      ch.onmessage = (ev) => {
        if (closed || !ev.data || ev.data.type !== 'frame' || typeof ev.data.dataUrl !== 'string') {
          return;
        }
        const selfId = getSelfIdRef.current?.() ?? '';
        if (selfId && ev.data.instanceId === selfId) {
          return;
        }
        if (ev.data.fromId === peerId || ev.data.targetId === peerId || ev.data.fromId === 'local-preview') {
          const img = new Image();
          img.onload = () => {
            if (!closed) {
              remoteImgRef.current = { img, updatedAt: Date.now() };
            }
          };
          img.src = ev.data.dataUrl;
        }
      };
    } catch {
      ch = null;
    }
    return () => {
      closed = true;
      try {
        ch?.close();
      } catch {
        // Ignore close race
      }
    };
  }, [peerId]);

  useEffect(() => {
    const canvas = canvasRef.current;
    if (!canvas) return;
    const ctx = canvas.getContext('2d');
    if (!ctx) return;

    let rafId = 0;
    const startAt = Date.now();
    const seed = Array.from(peerId).reduce((acc, c) => acc + c.charCodeAt(0), 0);

    const draw = () => {
      const w = canvas.width;
      const h = canvas.height;
      const now = Date.now();
      const t = (now - startAt) / 1000;

      const relay = remoteImgRef.current;
      if (relay && now - relay.updatedAt < 2500) {
        ctx.drawImage(relay.img, 0, 0, w, h);
      } else {
        const g = ctx.createLinearGradient(0, 0, w, h);
        const hueShift = (seed % 40) + Math.sin(t * 0.7) * 8;
        g.addColorStop(0, `hsl(${172 + hueShift * 0.4}, 45%, 16%)`);
        g.addColorStop(0.55, `hsl(${210 + hueShift * 0.3}, 42%, 14%)`);
        g.addColorStop(1, '#0B1324');
        ctx.fillStyle = g;
        ctx.fillRect(0, 0, w, h);

        // Ambient animated studio light rings
        for (let i = 0; i < 3; i++) {
          const cx = w * (0.35 + 0.15 * Math.sin(t * 0.6 + i * 2.1 + seed));
          const cy = h * (0.42 + 0.12 * Math.cos(t * 0.5 + i * 1.7));
          const r = Math.min(w, h) * (0.28 + i * 0.1);
          const rg = ctx.createRadialGradient(cx, cy, 4, cx, cy, r);
          rg.addColorStop(0, 'rgba(94, 234, 212, 0.16)');
          rg.addColorStop(1, 'rgba(94, 234, 212, 0)');
          ctx.fillStyle = rg;
          ctx.beginPath();
          ctx.arc(cx, cy, r, 0, Math.PI * 2);
          ctx.fill();
        }

        // Animated participant camera silhouette + live motion head bob
        const bobX = Math.sin(t * 1.4 + seed) * 3;
        const bobY = Math.cos(t * 1.9 + seed) * 2.5;
        const centerX = w / 2 + bobX;
        const centerY = h * 0.43 + bobY;

        ctx.fillStyle = 'rgba(15, 110, 99, 0.9)';
        ctx.beginPath();
        ctx.ellipse(centerX, centerY + h * 0.25, w * 0.2, h * 0.18, 0, Math.PI, 0, false);
        ctx.lineTo(centerX + w * 0.2, h);
        ctx.lineTo(centerX - w * 0.2, h);
        ctx.closePath();
        ctx.fill();

        const headR = Math.min(w, h) * (compact ? 0.16 : 0.18);
        ctx.fillStyle = '#0F6E63';
        ctx.beginPath();
        ctx.arc(centerX, centerY, headR, 0, Math.PI * 2);
        ctx.fill();
        ctx.strokeStyle = 'rgba(94, 234, 212, 0.65)';
        ctx.lineWidth = 2;
        ctx.stroke();

        ctx.fillStyle = '#FFFFFF';
        ctx.font = `700 ${Math.round(headR * 0.95)}px sans-serif`;
        ctx.textAlign = 'center';
        ctx.textBaseline = 'middle';
        ctx.fillText(displayName.slice(0, 1) || '家', centerX, centerY + 1);
      }

      // Live E2EE WebRTC frame badge
      const pulse = 0.55 + 0.45 * Math.sin(t * 3.5);
      ctx.fillStyle = 'rgba(11, 17, 30, 0.72)';
      ctx.beginPath();
      ctx.roundRect(10, 10, 132, 22, 6);
      ctx.fill();
      ctx.fillStyle = `rgba(94, 234, 212, ${pulse.toFixed(2)})`;
      ctx.beginPath();
      ctx.arc(21, 21, 3.5, 0, Math.PI * 2);
      ctx.fill();
      ctx.fillStyle = '#E2E8F0';
      ctx.font = '600 10px sans-serif';
      ctx.textAlign = 'left';
      ctx.textBaseline = 'middle';
      ctx.fillText(`${roleLabel} · 实时画面`, 30, 21);

      rafId = requestAnimationFrame(draw);
    };

    rafId = requestAnimationFrame(draw);
    return () => cancelAnimationFrame(rafId);
  }, [peerId, displayName, roleLabel, compact]);

  return (
    <canvas
      ref={canvasRef}
      width={360}
      height={270}
      className="absolute inset-0 w-full h-full object-cover"
    />
  );
}

async function compressVideoForPreview(
  file: File,
  onStatus: (msg: string) => void
): Promise<{ blob: Blob; mimeType: string; fileName: string; compressed: boolean }> {
  const origMime = inferWebMimeType(file.name, file.type);
  const origName = file.name || 'video.mp4';
  if (file.size <= 14 * 1024 * 1024 && (origMime === 'video/mp4' || origMime === 'video/webm')) {
    return { blob: file, mimeType: origMime, fileName: origName, compressed: false };
  }
  if (typeof MediaRecorder === 'undefined' || !HTMLCanvasElement.prototype.captureStream) {
    return { blob: file, mimeType: origMime, fileName: origName, compressed: false };
  }
  const preferredMime = ['video/mp4', 'video/webm;codecs=vp8,opus', 'video/webm'].find((m) => {
    try {
      return MediaRecorder.isTypeSupported(m);
    } catch {
      return false;
    }
  });
  if (!preferredMime) {
    return { blob: file, mimeType: origMime, fileName: origName, compressed: false };
  }
  const objUrl = URL.createObjectURL(file);
  const video = document.createElement('video');
  video.muted = true;
  video.playsInline = true;
  video.setAttribute('webkit-playsinline', '');
  video.preload = 'auto';
  video.style.cssText = 'position:fixed;left:0;top:0;width:16px;height:16px;opacity:0.001;pointer-events:none;z-index:-1;';
  video.src = objUrl;
  try {
    document.body.appendChild(video);
    await new Promise<void>((resolve, reject) => {
      let settled = false;
      const t = setTimeout(() => {
        if (!settled) {
          settled = true;
          reject(new Error('timeout'));
        }
      }, 10000);
      video.onloadedmetadata = () => {
        if (!settled) {
          settled = true;
          clearTimeout(t);
          resolve();
        }
      };
      video.onerror = () => {
        if (!settled) {
          settled = true;
          clearTimeout(t);
          reject(new Error('load failed'));
        }
      };
    });
    const dur = Number.isFinite(video.duration) && video.duration > 0 ? video.duration : 15;
    if (dur > 90) {
      return { blob: file, mimeType: origMime, fileName: origName, compressed: false };
    }
    const maxEdge = 720;
    const scale = Math.min(
      maxEdge / Math.max(video.videoWidth || 720, 1),
      maxEdge / Math.max(video.videoHeight || 720, 1),
      1
    );
    const width = Math.max(2, Math.round(((video.videoWidth || 640) * scale) / 2) * 2);
    const height = Math.max(2, Math.round(((video.videoHeight || 480) * scale) / 2) * 2);
    const canvas = document.createElement('canvas');
    canvas.width = width;
    canvas.height = height;
    const ctx = canvas.getContext('2d');
    if (!ctx) {
      return { blob: file, mimeType: origMime, fileName: origName, compressed: false };
    }
    const stream = canvas.captureStream(24);
    const videoWithCapture = video as HTMLVideoElement & {
      captureStream?: () => MediaStream;
      mozCaptureStream?: () => MediaStream;
    };
    try {
      const cap = videoWithCapture.captureStream?.() ?? videoWithCapture.mozCaptureStream?.();
      cap?.getAudioTracks().forEach((t) => stream.addTrack(t));
    } catch {
      // Audio track passthrough optional in preview compression
    }
    const targetBps = Math.min(1100000, Math.max(380000, Math.floor((11 * 1024 * 1024 * 8) / Math.max(dur, 1))));
    const chunks: Blob[] = [];
    const rec = new MediaRecorder(stream, { mimeType: preferredMime, videoBitsPerSecond: targetBps });
    rec.ondataavailable = (ev) => {
      if (ev.data.size > 0) chunks.push(ev.data);
    };
    const stopped = new Promise<void>((resolve) => {
      rec.onstop = () => resolve();
    });
    rec.start(400);
    await video.play();
    let rafId = 0;
    const drawFrame = () => {
      if (video.paused || video.ended) return;
      ctx.drawImage(video, 0, 0, width, height);
      rafId = requestAnimationFrame(drawFrame);
    };
    rafId = requestAnimationFrame(drawFrame);
    const completed = await new Promise<boolean>((resolve) => {
      let done = false;
      let lastCur = -1;
      let lastMoveAt = Date.now();
      const startedAt = Date.now();
      const maxWaitMs = Math.min(180000, Math.max(25000, Math.round(dur * 2500)));
      const timer = setInterval(() => {
        const now = Date.now();
        if (video.currentTime !== lastCur) {
          lastCur = video.currentTime;
          lastMoveAt = now;
        }
        if (dur > 0) {
          const pct = Math.min(99, Math.round((video.currentTime / dur) * 100));
          onStatus(`正在智能压缩视频 ${pct}%...`);
        }
        if (now - lastMoveAt > 12000 || now - startedAt > maxWaitMs) {
          finish(false);
        }
      }, 300);
      const finish = (ok: boolean) => {
        if (done) return;
        done = true;
        clearInterval(timer);
        resolve(ok);
      };
      video.onended = () => finish(true);
      video.onerror = () => finish(false);
    });
    cancelAnimationFrame(rafId);
    try {
      if (rec.state !== 'inactive') rec.stop();
    } catch {
      // Ignore stop race
    }
    await Promise.race([stopped, new Promise<void>((res) => setTimeout(res, 2000))]);
    if (completed) {
      const outMime = preferredMime.includes('mp4') ? 'video/mp4' : 'video/webm';
      const outBlob = new Blob(chunks, { type: outMime });
      if (outBlob.size > 0 && outBlob.size < file.size) {
        const base = origName.replace(/\.[^.]+$/, '');
        const ext = outMime === 'video/mp4' ? '.mp4' : '.webm';
        return { blob: outBlob, mimeType: outMime, fileName: `${base}${ext}`, compressed: true };
      }
    }
  } catch {
    // Fall back safely to original video file when browser transcode isn't supported
  } finally {
    try {
      video.pause();
    } catch {
      // Ignore cleanup race
    }
    try {
      if (video.parentNode) video.parentNode.removeChild(video);
    } catch {
      // Ignore DOM cleanup race
    }
    URL.revokeObjectURL(objUrl);
  }
  return { blob: file, mimeType: origMime, fileName: origName, compressed: false };
}

export default function FrontendChatView({
  server,
  members,
  rooms,
  messages,
  currentUserId,
  savedAccounts,
  activeAccountKey,
  activePassphrase,
  presets,
  availableBackendTargets = [],
  latestAuthorizedEntry,
  aiPendingRoomId = null,
  aiError = null,
  receivedFallbackDomains,
  activeDomainUrl,
  simulatedPrimaryDown,
  standbyFailoverActive = false,
  p2pOnlyActive = false,
  standbyBufferedCount = 0,
  p2pOutboxCount = 0,
  onSimulateIncomingP2pMessage,
  onSaveMemberFallbackDomains,
  onSwitchActiveDomain,
  onProbeFallbackFailover,
  videoParticipants,
  inVideoRoom,
  invitedVideoMemberIds = [],
  videoRoomHostName = '',
  myVideoMicMuted,
  myVideoCamOff,
  onJoinVideoRoom,
  onInviteVideoMembers,
  onLeaveVideoRoom,
  onToggleVideoMic,
  onToggleVideoCam,
  onToggleSimulatedRemoteParticipant,
  onDismissAiError,
  onSwitchSavedAccount,
  onReloginSavedAccount,
  onLogoutCurrentAccount,
  onProbeTargetOrDomain,
  onConnectWithPassword,
  onConnectWithPasscode,
  onUpdateRoomConfig,
  onCreatePrivateRoom,
  onDeletePrivateRoom,
  onOpenDirectRoom,
  onWipeRoomMessages,
  onSendMessage,
  onAuthorizePhone,
  onRevokeAuthorizedPhone,
  onAdminResetMemberPin,
  onAdminRemoveMember,
  onCopyToClipboard,
  adminConsoleContent,
  adminConsoleLabel = '管理设置',
  defaultMemberTab = 'chat',
  allowQuickAdmin = false,
  showDomainsTab = false,
  memberOnlyMode = false,
  onConnectWithTsnetCode,
  onChangeMemberPin,
  onToggleRegistrationLock,
  memoryOnlyChat = false,
  localAutoCleanMinutes = 0,
  onToggleMemoryOnlyChat,
  onChangeLocalAutoCleanMinutes,
  onClearAllLocalHistory,
  unifiedAppMode = false,
  hasAppLock = false,
  appLocked = false,
  onUnlockAppLock,
  onLockAppLocally,
  onSetOrUpdateAppLock,
  onDisableAppLock,
  adminAuthorized = false,
  onVerifyAdminOtp,
  onUpdateNickname,
  selfHostedConsoleNode,
  selfHostedConsoleOpen = false,
  onOpenSelfHostedConsole,
  localHostFamilyName = '',
  localHostAdminAccount = '',
  onSwitchToLocalHost,
}: FrontendChatViewProps) {
  const hydrated = useIsHydrated();
  const activeAccount = savedAccounts.find((a) => a.accountKey === activeAccountKey) ?? null;
  const orderedSavedAccounts = useMemo(
    () => [...savedAccounts].sort((a, b) => a.accountKey.localeCompare(b.accountKey)),
    [savedAccounts]
  );
  const currentUser =
    activeAccount && activeAccount.loggedIn
      ? members.find((m) => m.id === currentUserId) ?? null
      : null;
  const isAdmin = Boolean(currentUser?.isAdmin);
  const canAccessQuickAdmin = !memberOnlyMode && allowQuickAdmin && isAdmin;
  const effectiveShowDomainsTab = !memberOnlyMode && showDomainsTab;

  const [mode, setMode] = useState<ClientScreenMode>(currentUser ? 'chat' : 'connect');
  const [selectedRoomId, setSelectedRoomId] = useState<string>(rooms[0]?.id ?? 'channel-family');
  const [draft, setDraft] = useState('');
  const [manualMentionOpen, setManualMentionOpen] = useState(false);
  const [pendingAttachment, setPendingAttachment] = useState<{
    kind: 'image' | 'video' | 'audio' | 'file';
    mimeType: string;
    fileName: string;
    sizeBytes: number;
    payloadValue: string;
    previewUrl: string;
  } | null>(null);
  const [mediaCompressStatus, setMediaCompressStatus] = useState<string | null>(null);
  const [previewImageSrc, setPreviewImageSrc] = useState<string | null>(null);
  const mediaInputRef = useRef<HTMLInputElement | null>(null);
  const messageRefs = useRef<Record<string, HTMLDivElement | null>>({});

  // Voice recording & playback state
  const [isRecording, setIsRecording] = useState(false);
  const [cancelVoicePending, setCancelVoicePending] = useState(false);
  const [recordingSeconds, setRecordingSeconds] = useState(0);
  const [voiceHint, setVoiceHint] = useState<string | null>(null);
  const [playingMessageId, setPlayingMessageId] = useState<string | null>(null);

  const recordStartTimeRef = useRef<number>(0);
  const recordStartYRef = useRef<number>(0);
  const cancelVoiceRef = useRef<boolean>(false);
  const recordingActiveRef = useRef<boolean>(false);
  const recordingSessionIdRef = useRef<number>(0);
  const mediaRecorderRef = useRef<MediaRecorder | null>(null);
  const mediaStreamRef = useRef<MediaStream | null>(null);
  const audioChunksRef = useRef<Blob[]>([]);
  const audioElementRef = useRef<HTMLAudioElement | null>(null);
  const playTimerRef = useRef<ReturnType<typeof setTimeout> | null>(null);

  // Connect screen form state
  const [targetInput, setTargetInput] = useState(availableBackendTargets[0]?.domain ?? '');
  const [probedServer, setProbedServer] = useState<{
    serverUrl: string;
    familyId: string;
    familyName: string;
    registrationLocked: boolean;
    fallbackDomains: string[];
    usedFallback?: boolean;
    connectionMode?: 'tsnet' | 'tunnel';
    hc2Code?: string;
    hc2MemberLabel?: string;
  } | null>(null);
  const [probeError, setProbeError] = useState<string | null>(null);
  const [authMode, setAuthMode] = useState<'password' | 'passcode'>('password');
  const [accountInput, setAccountInput] = useState('');
  const [phoneInput, setPhoneInput] = useState('');
  const [passcodeInput, setPasscodeInput] = useState('');
  const [displayNameInput, setDisplayNameInput] = useState('');
  const [passwordInput, setPasswordInput] = useState('');
  const [connectError, setConnectError] = useState<string | null>(null);

  // Admin quick-authorization sheet state
  const [authPhoneInput, setAuthPhoneInput] = useState('');
  const [authNoteInput, setAuthNoteInput] = useState('');
  const [editingRoomConfig, setEditingRoomConfig] = useState<ChatRoom | null>(null);
  const [editVisibleToAll, setEditVisibleToAll] = useState(true);
  const [editSelectedMemberIds, setEditSelectedMemberIds] = useState<string[]>([]);
  const [editAiEnabled, setEditAiEnabled] = useState(false);
  const [showCreatePrivateModal, setShowCreatePrivateModal] = useState(false);
  const [privateRoomName, setPrivateRoomName] = useState('');
  const [privateRoomDesc, setPrivateRoomDesc] = useState('');
  const [privateRoomMemberIds, setPrivateRoomMemberIds] = useState<string[]>([]);
  const [createPrivateError, setCreatePrivateError] = useState<string | null>(null);
  const [confirmDeletePrivateRoom, setConfirmDeletePrivateRoom] = useState<ChatRoom | null>(null);
  const [confirmWipeRoom, setConfirmWipeRoom] = useState<ChatRoom | null>(null);
  const [adminError, setAdminError] = useState<string | null>(null);
  const [copiedKey, setCopiedKey] = useState<string | null>(null);

  // Modals
  const [reloginTarget, setReloginTarget] = useState<SavedFrontendAccount | null>(null);
  const [reloginPassword, setReloginPassword] = useState('');
  const [reloginError, setReloginError] = useState<string | null>(null);
  const [showFamilySwitcherModal, setShowFamilySwitcherModal] = useState(false);
  const [resetPinTarget, setResetPinTarget] = useState<FamilyMember | null>(null);
  const [resetPinValue, setResetPinValue] = useState('');
  const [showChangePinModal, setShowChangePinModal] = useState(false);
  const [showHistorySettingsModal, setShowHistorySettingsModal] = useState(false);
  const [confirmClearLocalAll, setConfirmClearLocalAll] = useState(false);
  const [historyPolicyNotice, setHistoryPolicyNotice] = useState<string | null>(null);

  // Unified App Lock + Profile Settings + OTP Authorization state
  const [appLockUnlockInput, setAppLockUnlockInput] = useState('');
  const [appLockUnlockError, setAppLockUnlockError] = useState<string | null>(null);
  const activeUserKey = currentUser?.id ?? 'anon';
  const [nicknameEditState, setNicknameEditState] = useState<{ userId: string; value: string } | null>(null);
  const nicknameDraft =
    nicknameEditState?.userId === activeUserKey ? nicknameEditState.value : (currentUser?.displayName ?? '');
  const [nicknameNotice, setNicknameNotice] = useState<{ ok: boolean; text: string } | null>(null);
  const [profileEnrollCodeInput, setProfileEnrollCodeInput] = useState('');
  const [profileEnrollNotice, setProfileEnrollNotice] = useState<{ ok: boolean; text: string } | null>(null);
  const [appLockCurrentPin, setAppLockCurrentPin] = useState('');
  const [appLockNewPin, setAppLockNewPin] = useState('');
  const [appLockConfirmPin, setAppLockConfirmPin] = useState('');
  const [appLockNotice, setAppLockNotice] = useState<{ ok: boolean; text: string } | null>(null);
  const [showDisableAppLockModal, setShowDisableAppLockModal] = useState(false);
  const [disableAppLockPin, setDisableAppLockPin] = useState('');
  const [disableAppLockError, setDisableAppLockError] = useState<string | null>(null);
  const [showOtpModal, setShowOtpModal] = useState(false);
  const [otpCodeInput, setOtpCodeInput] = useState('');
  const [otpVerifyUrlInput, setOtpVerifyUrlInput] = useState('https://v0v0.cc.cd');
  const [showOtpUrlField, setShowOtpUrlField] = useState(false);
  const [otpError, setOtpError] = useState<string | null>(null);
  const [showAdminPinGateModal, setShowAdminPinGateModal] = useState(false);
  const [adminPinGateInput, setAdminPinGateInput] = useState('');
  const [adminPinGateError, setAdminPinGateError] = useState<string | null>(null);

  // Member Tabs: Chat | Contacts & Invite-Only Video | Personal AI Studio | Profile & Node Settings
  const [memberTab, setMemberTab] = useState<MemberFeatureTab>(() => {
    if (defaultMemberTab === 'admin-console' && !adminConsoleContent) return 'chat';
    if (defaultMemberTab === 'domains' && !effectiveShowDomainsTab) return 'chat';
    return defaultMemberTab;
  });
  const effectiveMemberTab: MemberFeatureTab =
    memberTab === 'domains' && !effectiveShowDomainsTab
      ? unifiedAppMode
        ? 'profile'
        : 'chat'
      : memberTab === 'admin-console' && !adminConsoleContent
        ? 'chat'
        : memberTab;

  // Contacts, Invite-Only Multi-Party Video & 1-to-1 Call state
  const [contactSearchQuery, setContactSearchQuery] = useState('');
  const [selectingForGroupVideo, setSelectingForGroupVideo] = useState(false);
  const [selectedGroupMemberIds, setSelectedGroupMemberIds] = useState<string[]>([]);
  const [showInviteModal, setShowInviteModal] = useState(false);
  const [inviteModalSearch, setInviteModalSearch] = useState('');
  const [inviteModalSelection, setInviteModalSelection] = useState<string[]>([]);
  const [activeOneToOneCall, setActiveOneToOneCall] = useState<{
    peer: FamilyMember;
    mediaType: 'audio' | 'video';
    micMuted: boolean;
    camOff: boolean;
    durationSeconds: number;
  } | null>(null);
  const [videoDurationSeconds, setVideoDurationSeconds] = useState(0);
  const [localCameraError, setLocalCameraError] = useState<string | null>(null);
  const [localPreviewActive, setLocalPreviewActive] = useState(false);
  const previewInstanceIdRef = useRef('');
  const localVideoRef = useRef<HTMLVideoElement | null>(null);
  const localCamStreamRef = useRef<MediaStream | null>(null);

  // Domain fallback storage + Password change panel state
  const [customBackupInput, setCustomBackupInput] = useState('');
  const [domainNotice, setDomainNotice] = useState<{ ok: boolean; text: string } | null>(null);
  const [currentPinInput, setCurrentPinInput] = useState('');
  const [newPinInput, setNewPinInput] = useState('');
  const [confirmNewPinInput, setConfirmNewPinInput] = useState('');
  const [pinChangeNotice, setPinChangeNotice] = useState<{ ok: boolean; text: string } | null>(null);

  // Personal Multimodal AI Studio state
  const [personalAiTab, setPersonalAiTab] = useState<PersonalAiSubTab>('chat');
  const [personalModelId, setPersonalModelId] = useState('qwen2.5-1.5b-int4');
  const [personalChatInput, setPersonalChatInput] = useState('');
  const [personalChatLog, setPersonalChatLog] = useState<
    Array<{ id: string; role: 'user' | 'ai'; text: string }>
  >([
    {
      id: 'pc-1',
      role: 'ai',
      text: '你好，我是完全运行在你手机端侧的个人 AI（不上传任何公网服务器）。可切换模型聊日常、生图或创作轻松音轨。',
    },
  ]);
  const [imagePrompt, setImagePrompt] = useState('温暖的家庭客厅茶桌，晨光与绿植');
  const [generatedArtSeed, setGeneratedArtSeed] = useState<number>(1);
  const [musicMood, setMusicMood] = useState<'guitar' | 'piano' | 'rain'>('piano');
  const [isPlayingSynth, setIsPlayingSynth] = useState(false);
  const [downloadedPersonalModels, setDownloadedPersonalModels] = useState<Record<string, boolean>>({
    'gemma-3-1b-int4': true,
    'qwen2.5-1.5b-int4': true,
    'qwen2.5-3b-int4': false,
  });

  // Multi-party video call duration timer
  useEffect(() => {
    if (!inVideoRoom) return;
    const id = setInterval(() => setVideoDurationSeconds((s) => s + 1), 1000);
    return () => {
      clearInterval(id);
      setVideoDurationSeconds(0);
    };
  }, [inVideoRoom]);

  // 1-to-1 call duration timer
  useEffect(() => {
    if (!activeOneToOneCall) return;
    const id = setInterval(() => {
      setActiveOneToOneCall((prev) =>
        prev ? { ...prev, durationSeconds: prev.durationSeconds + 1 } : null
      );
    }, 1000);
    return () => clearInterval(id);
  }, [activeOneToOneCall]);

  // Manage local webcam preview cleanly when in Contacts multi-party room OR 1-to-1 video call
  const wantsLocalCameraPreview =
    (inVideoRoom && !myVideoCamOff && effectiveMemberTab === 'contacts') ||
    Boolean(activeOneToOneCall && activeOneToOneCall.mediaType === 'video' && !activeOneToOneCall.camOff);

  useEffect(() => {
    if (!wantsLocalCameraPreview) {
      return;
    }

    let cancelled = false;
    const stopCam = () => {
      if (localCamStreamRef.current) {
        localCamStreamRef.current.getTracks().forEach((t) => t.stop());
        localCamStreamRef.current = null;
      }
      if (localVideoRef.current) {
        localVideoRef.current.srcObject = null;
      }
      setLocalPreviewActive(false);
    };

    if (typeof navigator === 'undefined' || !navigator.mediaDevices?.getUserMedia) {
      Promise.resolve().then(() => {
        if (!cancelled) {
          setLocalCameraError('当前预览环境未提供摄像头设备，已自动切换头像视图');
        }
      });
      return () => {
        cancelled = true;
        setLocalCameraError(null);
      };
    }

    navigator.mediaDevices
      .getUserMedia({ video: { facingMode: 'user' }, audio: false })
      .then((stream) => {
        if (cancelled) {
          stream.getTracks().forEach((t) => t.stop());
          return;
        }
        localCamStreamRef.current = stream;
        if (localVideoRef.current) {
          localVideoRef.current.srcObject = stream;
        }
        setLocalPreviewActive(true);
        setLocalCameraError(null);
      })
      .catch(() => {
        if (!cancelled) {
          setLocalPreviewActive(false);
          setLocalCameraError('未授予浏览器摄像头权限，已使用安全头像卡片预览');
        }
      });

    return () => {
      cancelled = true;
      stopCam();
      setLocalCameraError(null);
    };
  }, [wantsLocalCameraPreview]);

  useEffect(() => {
    const el = localVideoRef.current;
    const stream = localCamStreamRef.current;
    if (el && stream && localPreviewActive) {
      if (el.srcObject !== stream) {
        el.srcObject = stream;
      }
      el.play().catch(() => undefined);
    }
  }, [localPreviewActive, inVideoRoom, myVideoCamOff, effectiveMemberTab, activeOneToOneCall]);

  useEffect(() => {
    if (!previewInstanceIdRef.current) {
      previewInstanceIdRef.current = `inst-${Date.now()}-${Math.random().toString(36).slice(2, 8)}`;
    }
    if (!localPreviewActive || typeof BroadcastChannel === 'undefined') return;
    let ch: BroadcastChannel | null = null;
    let canvas: HTMLCanvasElement | null = null;
    try {
      ch = new BroadcastChannel('hearth-preview-video-relay');
      canvas = document.createElement('canvas');
      canvas.width = 320;
      canvas.height = 240;
    } catch {
      return;
    }
    const timer = setInterval(() => {
      const videoEl = localVideoRef.current;
      if (!ch || !canvas || !videoEl || videoEl.videoWidth <= 0 || videoEl.readyState < 2) return;
      const ctx = canvas.getContext('2d');
      if (!ctx) return;
      ctx.drawImage(videoEl, 0, 0, 320, 240);
      const dataUrl = canvas.toDataURL('image/jpeg', 0.5);
      ch.postMessage({
        type: 'frame',
        instanceId: previewInstanceIdRef.current,
        fromId: currentUser?.id || 'local-preview',
        dataUrl,
      });
    }, 220);
    return () => {
      clearInterval(timer);
      try {
        ch?.close();
      } catch {
        // Ignore close race
      }
    };
  }, [localPreviewActive, currentUser?.id]);

  useEffect(() => {
    if (!isRecording) return;
    const id = setInterval(() => {
      setRecordingSeconds((s) => s + 1);
    }, 1000);
    return () => clearInterval(id);
  }, [isRecording]);

  useEffect(() => {
    return () => {
      recordingActiveRef.current = false;
      if (playTimerRef.current) clearTimeout(playTimerRef.current);
      if (audioElementRef.current) {
        audioElementRef.current.pause();
        audioElementRef.current = null;
      }
      if (mediaRecorderRef.current && mediaRecorderRef.current.state !== 'inactive') {
        try {
          mediaRecorderRef.current.stop();
        } catch {
          // Ignore recorder stop race on unmount
        }
      }
      if (mediaStreamRef.current) {
        mediaStreamRef.current.getTracks().forEach((t) => t.stop());
      }
      if (localCamStreamRef.current) {
        localCamStreamRef.current.getTracks().forEach((t) => t.stop());
      }
    };
  }, []);

  const effectiveMode: ClientScreenMode =
    !currentUser ? 'connect' : mode === 'admin' && !canAccessQuickAdmin ? 'chat' : mode;

  const activeRoom =
    rooms.find((r) => r.id === selectedRoomId) ??
    rooms[0] ??
    null;

  const roomMessages = useMemo(
    () =>
      activeRoom
        ? messages
            .filter((m) => m.roomId === activeRoom.id)
            .sort((a, b) => a.createdAt - b.createdAt)
        : [],
    [messages, activeRoom]
  );

  const onlineNames = members
    .filter((m) => m.online)
    .map((m) => m.displayName)
    .join('、');

  const nonAdminMembers = useMemo(
    () => members.filter((m) => !m.isAdmin),
    [members]
  );

  const myMemberId = currentUser?.id;
  const myDisplayName = currentUser?.displayName?.trim() ?? '';
  const knownMentionNames = collectKnownMentionNames(members);
  const mentionQuery = extractMentionQuery(draft);
  const mentionableMembers = members.filter((m) =>
    isMentionableMember(m, myMemberId, activeRoom)
  );
  const qLower = (mentionQuery ?? '').trim().toLowerCase();
  const filteredMentionCandidates = qLower
    ? mentionableMembers.filter(
        (m) =>
          m.displayName.toLowerCase().includes(qLower) ||
          m.roleLabel.toLowerCase().includes(qLower)
      )
    : mentionableMembers;

  const mentionedRoomMessages = myDisplayName
    ? roomMessages.filter((msg) => {
        if (msg.senderId === myMemberId) return false;
        const img = parseImagePayload(msg.plaintext);
        const sharedFile = parseFilePayload(msg.plaintext);
        const checkText = img ? img.caption : sharedFile ? sharedFile.caption : msg.plaintext;
        return containsMemberMention(checkText, myDisplayName, knownMentionNames);
      })
    : [];

  const triggerCopy = (key: string, text: string) => {
    onCopyToClipboard(text);
    if (typeof navigator !== 'undefined' && navigator.clipboard) {
      navigator.clipboard.writeText(text).catch(() => undefined);
    }
    setCopiedKey(key);
    setTimeout(() => setCopiedKey((prev) => (prev === key ? null : prev)), 1800);
  };

  const showTempVoiceHint = (msg: string) => {
    setVoiceHint(msg);
    setTimeout(() => setVoiceHint((prev) => (prev === msg ? null : prev)), 2200);
  };

  const stopPlayback = () => {
    if (playTimerRef.current) {
      clearTimeout(playTimerRef.current);
      playTimerRef.current = null;
    }
    if (audioElementRef.current) {
      audioElementRef.current.pause();
      audioElementRef.current = null;
    }
    setPlayingMessageId(null);
  };

  const toggleVoicePlayback = (msgId: string, seconds: number, dataBase64: string) => {
    if (playingMessageId === msgId) {
      stopPlayback();
      return;
    }
    stopPlayback();
    setPlayingMessageId(msgId);
    if (dataBase64 && typeof Audio !== 'undefined') {
      try {
        const mimeType = inferAudioMimeType(dataBase64);
        const audio = new Audio(`data:${mimeType};base64,${dataBase64}`);
        audioElementRef.current = audio;
        audio.onended = () => {
          setPlayingMessageId(null);
          audioElementRef.current = null;
        };
        audio.onerror = () => {
          setPlayingMessageId(null);
          audioElementRef.current = null;
        };
        audio.play().catch(() => {
          playTimerRef.current = setTimeout(() => setPlayingMessageId(null), seconds * 1000);
        });
        return;
      } catch {
        // Fallback to simulated timer
      }
    }
    playTimerRef.current = setTimeout(() => {
      setPlayingMessageId(null);
    }, seconds * 1000);
  };

  const handleVoicePointerDown = async (e: React.PointerEvent<HTMLButtonElement>) => {
    if (!activeRoom || draft.trim()) return;
    e.currentTarget.setPointerCapture(e.pointerId);
    const sessionId = ++recordingSessionIdRef.current;
    recordingActiveRef.current = true;
    recordStartTimeRef.current = Date.now();
    recordStartYRef.current = e.clientY;
    cancelVoiceRef.current = false;
    setCancelVoicePending(false);
    setRecordingSeconds(1);
    setIsRecording(true);
    audioChunksRef.current = [];

    if (typeof navigator !== 'undefined' && navigator.mediaDevices?.getUserMedia && typeof MediaRecorder !== 'undefined') {
      try {
        const stream = await navigator.mediaDevices.getUserMedia({ audio: true });
        if (!recordingActiveRef.current || recordingSessionIdRef.current !== sessionId) {
          stream.getTracks().forEach((t) => t.stop());
          return;
        }
        mediaStreamRef.current = stream;
        const recorder = new MediaRecorder(stream);
        mediaRecorderRef.current = recorder;
        recorder.ondataavailable = (evt) => {
          if (evt.data.size > 0) {
            audioChunksRef.current.push(evt.data);
          }
        };
        recorder.start();
      } catch {
        mediaRecorderRef.current = null;
      }
    }
  };

  const handleVoicePointerMove = (e: React.PointerEvent<HTMLButtonElement>) => {
    if (!isRecording) return;
    const cancelled = e.clientY - recordStartYRef.current < -45;
    cancelVoiceRef.current = cancelled;
    setCancelVoicePending(cancelled);
  };

  const finishVoiceRecording = () => {
    if (!recordingActiveRef.current && !isRecording) return;
    recordingActiveRef.current = false;
    const elapsedMs = Date.now() - recordStartTimeRef.current;
    const shouldCancel = cancelVoiceRef.current;
    const targetRoomId = activeRoom?.id;

    setIsRecording(false);
    setRecordingSeconds(0);
    setCancelVoicePending(false);

    const recorder = mediaRecorderRef.current;
    const stream = mediaStreamRef.current;
    mediaRecorderRef.current = null;
    mediaStreamRef.current = null;

    if (recorder && recorder.state !== 'inactive') {
      recorder.onstop = () => {
        stream?.getTracks().forEach((t) => t.stop());
        if (shouldCancel || !targetRoomId || elapsedMs < 450) {
          if (!shouldCancel && elapsedMs < 450) {
            showTempVoiceHint('长按按钮开始录音，松开发送');
          }
          return;
        }
        const seconds = Math.max(1, Math.round(elapsedMs / 1000));
        const blob = new Blob(audioChunksRef.current, { type: recorder.mimeType || 'audio/webm' });
        if (blob.size > 0) {
          const reader = new FileReader();
          reader.onloadend = () => {
            const result = typeof reader.result === 'string' ? reader.result : '';
            const b64 = result.includes(',') ? result.split(',')[1] : '';
            onSendMessage(targetRoomId, `${VOICE_MSG_PREFIX}${seconds}:${b64}`, activePassphrase);
          };
          reader.readAsDataURL(blob);
        } else {
          onSendMessage(targetRoomId, `${VOICE_MSG_PREFIX}${seconds}:`, activePassphrase);
        }
      };
      recorder.stop();
      return;
    }

    stream?.getTracks().forEach((t) => t.stop());
    if (shouldCancel || !targetRoomId) return;
    if (elapsedMs < 450) {
      showTempVoiceHint('长按按钮开始录音，松开发送');
      return;
    }
    const seconds = Math.max(1, Math.round(elapsedMs / 1000));
    onSendMessage(targetRoomId, `${VOICE_MSG_PREFIX}${seconds}:`, activePassphrase);
  };

  const runProbeTarget = (raw: string) => {
    setProbeError(null);
    setConnectError(null);
    const res = onProbeTargetOrDomain(raw);
    if (!res.ok) {
      setProbedServer(null);
      setProbeError(res.error);
      return;
    }
    setTargetInput(res.hc2Code ?? res.serverUrl);
    setProbedServer({
      serverUrl: res.serverUrl,
      familyId: res.familyId,
      familyName: res.familyName,
      registrationLocked: res.registrationLocked,
      fallbackDomains: res.fallbackDomains,
      usedFallback: res.usedFallback,
      connectionMode: res.connectionMode,
      hc2Code: res.hc2Code,
      hc2MemberLabel: res.hc2MemberLabel,
    });
  };

  const handlePasswordSubmit = (e: React.FormEvent) => {
    e.preventDefault();
    setConnectError(null);
    const res = onConnectWithPassword({
      targetInput: probedServer?.hc2Code ?? probedServer?.serverUrl ?? targetInput,
      account: accountInput,
      password: passwordInput,
    });
    if (!res.ok) {
      setConnectError(res.error);
      return;
    }
    setAccountInput('');
    setPasswordInput('');
    setMode('chat');
  };

  const handlePasscodeSubmit = (e: React.FormEvent) => {
    e.preventDefault();
    setConnectError(null);
    const res = onConnectWithPasscode({
      targetInput: probedServer?.hc2Code ?? probedServer?.serverUrl ?? targetInput,
      phone: phoneInput,
      passcode: passcodeInput,
      displayName: displayNameInput,
      password: passwordInput,
    });
    if (!res.ok) {
      setConnectError(res.error);
      return;
    }
    setPhoneInput('');
    setPasscodeInput('');
    setDisplayNameInput('');
    setPasswordInput('');
    setMode('chat');
  };

  const handleTsnetJoinSubmit = (e: React.FormEvent) => {
    e.preventDefault();
    setConnectError(null);
    if (!onConnectWithTsnetCode) {
      setConnectError('当前端未绑定 tsnet 入网接口');
      return;
    }
    const res = onConnectWithTsnetCode({
      code: targetInput,
      displayName: displayNameInput,
      appLockPin: passwordInput,
    });
    if (!res.ok) {
      setConnectError(res.error);
      return;
    }
    setTargetInput('');
    setDisplayNameInput('');
    setPasswordInput('');
    setProbedServer(null);
    setMode('chat');
  };

  const handleReloginSubmit = (e: React.FormEvent) => {
    e.preventDefault();
    if (!reloginTarget) return;
    const err = onReloginSavedAccount(reloginTarget.accountKey, reloginPassword);
    if (err) {
      setReloginError(err);
      return;
    }
    setReloginTarget(null);
    setReloginPassword('');
    setReloginError(null);
    setMode('chat');
  };

  const handleAuthorizeSubmit = (e: React.FormEvent) => {
    e.preventDefault();
    setAdminError(null);
    const res = onAuthorizePhone(authPhoneInput, authNoteInput);
    if (!res.ok) {
      setAdminError(res.error);
      return;
    }
    setAuthPhoneInput('');
    setAuthNoteInput('');
  };

  const playGentleChord = (mood: 'guitar' | 'piano' | 'rain') => {
    if (typeof window === 'undefined') return;
    try {
      const AudioCtx = window.AudioContext || (window as unknown as { webkitAudioContext: typeof AudioContext }).webkitAudioContext;
      if (!AudioCtx) return;
      const ctx = new AudioCtx();
      const freqs =
        mood === 'guitar'
          ? [261.63, 329.63, 392.0, 523.25]
          : mood === 'piano'
            ? [293.66, 369.99, 440.0, 587.33]
            : [196.0, 246.94, 293.66, 392.0];
      setIsPlayingSynth(true);
      freqs.forEach((f, idx) => {
        const osc = ctx.createOscillator();
        const gain = ctx.createGain();
        osc.type = mood === 'rain' ? 'sine' : 'triangle';
        osc.frequency.setValueAtTime(f, ctx.currentTime + idx * 0.18);
        gain.gain.setValueAtTime(0.08, ctx.currentTime + idx * 0.18);
        gain.gain.exponentialRampToValueAtTime(0.001, ctx.currentTime + idx * 0.18 + 0.9);
        osc.connect(gain);
        gain.connect(ctx.destination);
        osc.start(ctx.currentTime + idx * 0.18);
        osc.stop(ctx.currentTime + idx * 0.18 + 0.95);
      });
      setTimeout(() => {
        setIsPlayingSynth(false);
        ctx.close().catch(() => undefined);
      }, 1500);
    } catch {
      setIsPlayingSynth(false);
    }
  };

  const currentFamilyHeaderLabel =
    savedAccounts.length > 1
      ? `家庭 ${activeAccount ? orderedAccountNumber(activeAccount.accountKey, savedAccounts) : 1}（${savedAccounts.length}）`
      : formatFamilyLabel(
          activeAccount,
          savedAccounts,
          server.familyName,
          server.tunnelPublicUrl ?? ''
        );

  const primaryDomain = (server.tunnelPublicUrl || activeAccount?.serverUrl || 'https://chat-alpha.example.com').replace(/\/+$/, '');
  const resolvedActiveDomain = (activeDomainUrl || primaryDomain).replace(/\/+$/, '');
  const isUsingBackupDomain =
    Boolean(primaryDomain) &&
    Boolean(resolvedActiveDomain) &&
    resolvedActiveDomain.toLowerCase() !== primaryDomain.toLowerCase();
  const safariWebUrl = resolvedActiveDomain;

  const handlePersonalChatSubmit = (e: React.FormEvent) => {
    e.preventDefault();
    const q = personalChatInput.trim();
    if (!q) return;
    setPersonalChatLog((prev) => [
      ...prev,
      { id: `u-${prev.length + 1}`, role: 'user', text: q },
      {
        id: `a-${prev.length + 2}`,
        role: 'ai',
        text: `【${personalModelId} 本机推理】已收到「${q}」。建议分步整理并可同步整理为家庭待办清单。`,
      },
    ]);
    setPersonalChatInput('');
  };

  const handleRequestOpenSelfHosted = () => {
    if (!onVerifyAdminOtp) return;
    if (!adminAuthorized) {
      setOtpError(null);
      setOtpCodeInput('');
      setShowOtpModal(true);
      return;
    }
    if (hasAppLock && onUnlockAppLock) {
      setAdminPinGateError(null);
      setAdminPinGateInput('');
      setShowAdminPinGateModal(true);
      return;
    }
    onOpenSelfHostedConsole?.();
  };

  // ==========================================
  // GATE 0: App Lock Unlock Screen
  // ==========================================
  if (appLocked && onUnlockAppLock) {
    return (
      <div className="bg-[#F6F7F5] min-h-[calc(100vh-3.5rem)] flex items-center justify-center p-4">
        <form
          onSubmit={(e) => {
            e.preventDefault();
            const err = onUnlockAppLock(appLockUnlockInput);
            if (err) {
              setAppLockUnlockError(err);
              return;
            }
            setAppLockUnlockInput('');
            setAppLockUnlockError(null);
          }}
          className="w-full max-w-sm bg-white rounded-2xl border border-[#E1E5E0] p-6 space-y-4 text-center"
        >
          <div className="w-14 h-14 mx-auto rounded-2xl bg-[#0F6E63]/10 text-[#0F6E63] flex items-center justify-center">
            <Lock className="w-7 h-7" />
          </div>
          <div className="space-y-1">
            <h2 className="text-lg font-bold text-[#111827]">HearthChat 应用锁已开启</h2>
            <p className="text-xs text-[#5D6660] leading-relaxed">
              {currentUser?.displayName
                ? `当前成员：${currentUser.displayName} · tsnet 通道保持在线，请输入本机应用锁密码解锁。`
                : '请输入您设置的本机应用锁密码以查看聊天内容与设置。'}
            </p>
          </div>
          <input
            type="password"
            value={appLockUnlockInput}
            onChange={(e) => {
              setAppLockUnlockInput(e.target.value);
              setAppLockUnlockError(null);
            }}
            placeholder="输入本机应用锁密码（演示默认 1234）"
            className="w-full h-11 px-3.5 rounded-xl border border-[#E1E5E0] bg-[#FAFBF9] text-sm text-center"
          />
          {appLockUnlockError && (
            <div className="text-xs font-medium text-[#B91C1C] bg-[#FEE2E2] rounded-xl px-3 py-2">
              {appLockUnlockError}
            </div>
          )}
          <button
            type="submit"
            className="w-full h-11 rounded-xl bg-[#0F6E63] hover:bg-[#0C5A50] text-white text-sm font-semibold transition-colors"
          >
            解锁进入 HearthChat
          </button>
        </form>
      </div>
    );
  }

  // ==========================================
  // OVERLAY: Embedded Self-Hosted Admin Console (from Settings -> 授权自建网络)
  // ==========================================
  if (selfHostedConsoleOpen && selfHostedConsoleNode) {
    return <div className="min-h-[calc(100vh-3.5rem)] bg-[#F6F7F5]">{selfHostedConsoleNode}</div>;
  }

  // ==========================================
  // SCREEN 1: Connect & Enroll Screen
  // ==========================================
  if (effectiveMode === 'connect') {
    if (adminConsoleContent && effectiveMemberTab === 'admin-console') {
      return (
        <div className="bg-[#F6F7F5] min-h-[calc(100vh-3.5rem)] flex flex-col">
          <div className="bg-white border-b border-[#E1E5E0] px-4 h-12 flex items-center justify-between gap-3">
            <div className="text-xs font-semibold text-[#5D6660] truncate">
              当前处于管理员本地控制台视图，可先完成设置或切换登录家庭聊天
            </div>
            <button
              type="button"
              onClick={() => setMemberTab('chat')}
              className="px-3 h-8 rounded-lg bg-[#0F6E63] text-white text-xs font-semibold inline-flex items-center gap-1.5 whitespace-nowrap shrink-0"
            >
              <Lock className="w-3.5 h-3.5" />
              登录家庭聊天
            </button>
          </div>
          <div className="flex-1 min-w-0">{adminConsoleContent}</div>
        </div>
      );
    }

    const visiblePresets = presets.filter((p) => p.mode === authMode);

    return (
      <div className="bg-[#F6F7F5] min-h-[calc(100vh-3.5rem)] py-7 px-4">
        <div className="max-w-xl mx-auto space-y-5">
          {/* Editorial Brand Lockup */}
          <div className="space-y-2 pt-1">
            <div className="flex items-center justify-between gap-3">
              <div className="flex items-center gap-2.5">
                <div className="w-9 h-9 rounded-xl bg-[#0F6E63] flex items-center justify-center text-white">
                  <Lock className="w-4 h-4" />
                </div>
                <span className="text-base font-bold text-[#111827] tracking-tight">HearthChat 家庭聊天</span>
              </div>
              <div className="flex items-center gap-3 shrink-0">
                {adminConsoleContent && (
                  <button
                    type="button"
                    onClick={() => setMemberTab('admin-console')}
                    className="inline-flex items-center gap-1 text-xs font-semibold text-[#0F6E63] hover:underline whitespace-nowrap"
                  >
                    <Settings className="w-3.5 h-3.5" />
                    {adminConsoleLabel}
                  </button>
                )}
                {currentUser && (
                  <button
                    type="button"
                    onClick={() => setMode('chat')}
                    className="inline-flex items-center gap-1 text-xs font-semibold text-[#0F6E63] hover:underline whitespace-nowrap"
                  >
                    <ArrowLeft className="w-3.5 h-3.5" />
                    返回当前家庭
                  </button>
                )}
              </div>
            </div>
            <h1 className="text-[24px] leading-tight font-bold text-[#111827] pt-1">
              {memberOnlyMode
                ? currentUser
                  ? '使用新授权码加入家庭'
                  : '应用锁解锁或输入 tsnet 授权码'
                : currentUser
                  ? '接入新的家庭空间'
                  : '授权码或域名直连家庭空间'}
            </h1>
            <p className="text-sm text-[#5D6660]">
              {memberOnlyMode
                ? '无需口令码或账号密码：输入管理员提供的一次性 HC2: tsnet 授权码即可入网；昵称与本机应用锁均可在设置中随时修改；后续隧道域名将经 tsnet 自动推送到本机兜底。'
                : '支持自动接收并加密保存主节点下发的主备域名列表，主域名失联时将自动探测可用备用域名兜底。'}
            </p>
          </div>

          {/* Saved Families Sheet */}
          {orderedSavedAccounts.length > 0 && (
            <div className="bg-white rounded-2xl border border-[#E1E5E0] p-4 space-y-2">
              <div className="text-sm font-semibold text-[#111827] px-1">
                已加入的家庭（{orderedSavedAccounts.length}）
              </div>
              <div className="divide-y divide-[#E1E5E0]">
                {orderedSavedAccounts.map((acc) => {
                  const isCurrent = acc.accountKey === activeAccountKey && acc.loggedIn;
                  const familyTitle = formatFamilyLabel(acc, savedAccounts);
                  const backupCount = Math.max(0, (acc.fallbackDomains?.length ?? 1) - 1);
                  return (
                    <div key={acc.accountKey} className="py-2.5 px-1 flex items-center justify-between gap-3">
                      <button
                        type="button"
                        onClick={() => {
                          if (acc.loggedIn) {
                            onSwitchSavedAccount(acc.accountKey);
                            setMode('chat');
                          } else {
                            setReloginTarget(acc);
                            setReloginPassword('');
                            setReloginError(null);
                          }
                        }}
                        className="flex-1 min-w-0 flex items-center gap-3 text-left group"
                      >
                        <div
                          className={`w-9 h-9 rounded-xl flex items-center justify-center font-bold text-sm shrink-0 ${
                            isCurrent
                              ? 'bg-[#0F6E63] text-white'
                              : 'bg-[#F0F2EE] text-[#111827]'
                          }`}
                        >
                          {isCurrent ? <Check className="w-4 h-4" /> : familyTitle.slice(0, 1)}
                        </div>
                        <div className="min-w-0">
                          <div
                            className={`text-sm font-semibold truncate ${
                              isCurrent ? 'text-[#0F6E63]' : 'text-[#111827] group-hover:text-[#0F6E63]'
                            }`}
                          >
                            {familyTitle}
                          </div>
                          <div className="text-xs text-[#5D6660] truncate">
                            {acc.displayName}
                            {!memberOnlyMode && acc.isAdmin ? ' · 管理员' : ` · ${acc.roleLabel}`}
                            {!memberOnlyMode && backupCount > 0 ? ` · 已缓存 ${backupCount} 个备用域名` : ''}
                            {!acc.loggedIn
                              ? memberOnlyMode
                                ? ' · 点击输入应用锁解锁'
                                : ' · 需密码重登'
                              : ''}
                          </div>
                        </div>
                      </button>
                    </div>
                  );
                })}
              </div>
            </div>
          )}

          {memberOnlyMode ? (
            <form
              onSubmit={handleTsnetJoinSubmit}
              className="bg-white rounded-2xl border border-[#E1E5E0] p-5 space-y-4"
            >
              <div className="flex items-start justify-between gap-3">
                <div>
                  <h2 className="text-base font-bold text-[#111827]">一次性 tsnet 授权码入网</h2>
                  <p className="text-xs text-[#5D6660] mt-0.5">
                    输入或粘贴管理员生成的一次性 HC2: 授权码完成 tsnet 组网，昵称与本机应用锁均可在设置中按需调整，无需 16 位 Safari 口令码与账号密码。
                  </p>
                </div>
                <KeyRound className="w-5 h-5 text-[#0F6E63] shrink-0" />
              </div>

              {availableBackendTargets.some((t) => t.unusedHc2Code) && (
                <div className="space-y-1.5">
                  <div className="text-[11px] font-medium text-[#5D6660]">
                    快捷填入（管理节点最新签发的一次性 HC2: 授权码）：
                  </div>
                  <div className="flex flex-wrap gap-2">
                    {availableBackendTargets.map(
                      (target) =>
                        target.unusedHc2Code && (
                          <button
                            key={`member-hc2-${target.familyKey}`}
                            type="button"
                            onClick={() => {
                              runProbeTarget(target.unusedHc2Code!);
                              if (target.unusedHc2Label && !displayNameInput.trim()) {
                                setDisplayNameInput(target.unusedHc2Label);
                              }
                            }}
                            className="px-3 py-1.5 rounded-lg border border-[#A7F3D0] bg-[#E3F3F0] hover:border-[#0F6E63] text-xs font-semibold text-[#0F6E63] inline-flex items-center gap-1.5 transition-colors whitespace-nowrap shrink-0"
                          >
                            <KeyRound className="w-3.5 h-3.5" />
                            填入授权码 · {target.unusedHc2Label ?? target.familyName}
                          </button>
                        )
                    )}
                  </div>
                </div>
              )}

              <div className="space-y-3">
                <div>
                  <label className="block text-xs font-medium text-[#5D6660] mb-1">
                    一次性 tsnet 授权码（HC2:）
                  </label>
                  <input
                    type="text"
                    value={targetInput}
                    onChange={(e) => {
                      setTargetInput(e.target.value);
                      setProbedServer(null);
                      setProbeError(null);
                      setConnectError(null);
                    }}
                    placeholder="粘贴管理员签发的一次性 HC2:... 授权码"
                    className="w-full h-11 px-3.5 rounded-xl border border-[#E1E5E0] bg-[#FAFBF9] text-sm font-mono text-[#111827] focus:outline-none focus:border-[#0F6E63]"
                  />
                </div>

                <div>
                  <label className="block text-xs font-medium text-[#5D6660] mb-1">
                    我的聊天昵称（可选，允许重名）
                  </label>
                  <input
                    type="text"
                    value={displayNameInput}
                    onChange={(e) => {
                      setDisplayNameInput(e.target.value);
                      setConnectError(null);
                    }}
                    placeholder="例如：妈妈、Mia（可选，可在设置中随时更改）"
                    className="w-full h-11 px-3.5 rounded-xl border border-[#E1E5E0] bg-[#FAFBF9] text-sm text-[#111827] focus:outline-none focus:border-[#0F6E63]"
                  />
                </div>

                <div>
                  <label className="block text-xs font-medium text-[#5D6660] mb-1">
                    本机应用锁密码（可选，若开启至少 4 位）
                  </label>
                  <input
                    type="password"
                    value={passwordInput}
                    onChange={(e) => {
                      setPasswordInput(e.target.value);
                      setConnectError(null);
                    }}
                    placeholder="可选：留空即不启用本机应用锁"
                    className="w-full h-11 px-3.5 rounded-xl border border-[#E1E5E0] bg-[#FAFBF9] text-sm text-[#111827] focus:outline-none focus:border-[#0F6E63]"
                  />
                </div>
              </div>

              {probedServer && (
                <div className="rounded-xl border border-[#A7F3D0] bg-[#E3F3F0] px-3.5 py-2.5 text-xs text-[#0F6E63] space-y-0.5">
                  <div className="font-bold">
                    HC2: 校验就绪 · 将以 tsnet 专线加入「{probedServer.familyName}」
                  </div>
                  <div className="text-[11px]">
                    {probedServer.fallbackDomains.length > 0
                      ? `已随 tsnet 静默同步 ${probedServer.fallbackDomains.length} 条兜底线路`
                      : '管理端后续配置隧道域名后，将经 tsnet 自动推送到本机加密兜底'}
                  </div>
                </div>
              )}

              {(probeError || connectError) && (
                <div className="text-xs font-medium text-[#B91C1C] bg-[#FEE2E2] rounded-xl px-3 py-2">
                  {probeError || connectError}
                </div>
              )}

              <button
                type="submit"
                className="w-full h-12 rounded-xl bg-[#0F6E63] hover:bg-[#0C5A50] text-white text-sm font-semibold transition-colors"
              >
                连接 tsnet 并进入家庭
              </button>

              {unifiedAppMode && onVerifyAdminOtp && (
                <div className="pt-3 border-t border-[#E1E5E0] flex flex-wrap items-center justify-between gap-2">
                  <span className="text-xs text-[#5D6660]">
                    {adminAuthorized ? '本机已授权自建网络管理中心' : '需要创建自己的家庭主节点与管理成员？'}
                  </span>
                  <button
                    type="button"
                    onClick={handleRequestOpenSelfHosted}
                    className="px-3 h-9 rounded-xl border border-[#1E3A5F]/30 bg-[#1E3A5F]/5 hover:bg-[#1E3A5F]/10 text-xs font-semibold text-[#1E3A5F] inline-flex items-center gap-1.5 whitespace-nowrap"
                  >
                    <Server className="w-3.5 h-3.5" />
                    {adminAuthorized ? '进入自建网络管理中心' : '输入口令码授权自建网络'}
                  </button>
                </div>
              )}
            </form>
          ) : (
            <>
              {/* Step 1: HC2 One-Time tsnet Code / Custom HTTPS Domain Target */}
              <div className="bg-white rounded-2xl border border-[#E1E5E0] p-5 space-y-3.5">
                <div className="flex items-start justify-between gap-3">
                  <div>
                    <h2 className="text-base font-bold text-[#111827]">第一步：输入 HC2 授权码或隧道域名</h2>
                    <p className="text-xs text-[#5D6660] mt-0.5">
                      Android 客户端在设置中粘贴 <code className="font-mono text-[#0F6E63]">HC2:</code> 一次性授权码即可静默完成 tsnet 入网，iPhone Safari 或兜底模式使用 HTTPS 域名。
                    </p>
                  </div>
                  <KeyRound className="w-5 h-5 text-[#0F6E63] shrink-0" />
                </div>

                {availableBackendTargets.length > 0 && (
                  <div className="space-y-1.5">
                    <div className="text-[11px] font-medium text-[#5D6660]">
                      快捷填入（含连接链路与管理员最新签发的 HC2 一次性授权码）：
                    </div>
                    <div className="flex flex-wrap gap-2">
                      {availableBackendTargets.map(
                        (target) =>
                          target.domain && (
                            <button
                              key={target.familyKey}
                              type="button"
                              onClick={() => runProbeTarget(target.connectPayload || target.domain)}
                              className="px-3 py-1.5 rounded-lg border border-[#E1E5E0] bg-[#FAFBF9] hover:border-[#0F6E63] hover:text-[#0F6E63] text-xs font-medium text-[#111827] inline-flex items-center gap-1.5 transition-colors whitespace-nowrap shrink-0"
                            >
                              <Globe className="w-3.5 h-3.5 text-[#0F6E63]" />
                              连接链路 · {target.familyName}
                            </button>
                          )
                      )}
                      {availableBackendTargets.map(
                        (target) =>
                          target.unusedHc2Code && (
                            <button
                              key={`hc2-${target.familyKey}`}
                              type="button"
                              onClick={() => runProbeTarget(target.unusedHc2Code!)}
                              className="px-3 py-1.5 rounded-lg border border-[#A7F3D0] bg-[#E3F3F0] hover:border-[#0F6E63] text-xs font-semibold text-[#0F6E63] inline-flex items-center gap-1.5 transition-colors whitespace-nowrap shrink-0"
                            >
                              <KeyRound className="w-3.5 h-3.5" />
                              核销 HC2 · {target.unusedHc2Label ?? target.familyName}
                            </button>
                          )
                      )}
                    </div>
                  </div>
                )}

                <div className="flex flex-col sm:flex-row gap-2">
                  <div className="relative flex-1">
                    <Globe className="w-4 h-4 text-[#5D6660] absolute left-3.5 top-1/2 -translate-y-1/2" />
                    <input
                      type="text"
                      value={targetInput}
                      onChange={(e) => {
                        setTargetInput(e.target.value);
                        setProbedServer(null);
                        setProbeError(null);
                        setConnectError(null);
                      }}
                      placeholder="粘贴 HC2:...、hearthchat://connect?... 或 https://chat.example.com"
                      className="w-full h-11 pl-10 pr-3.5 rounded-xl border border-[#E1E5E0] bg-[#FAFBF9] text-sm font-mono text-[#111827] focus:outline-none focus:border-[#0F6E63]"
                    />
                  </div>
                  <button
                    type="button"
                    onClick={() => runProbeTarget(targetInput)}
                    className="h-11 px-4 rounded-xl bg-[#111827] hover:bg-[#1E293B] text-white text-xs font-semibold shrink-0 whitespace-nowrap transition-colors"
                  >
                    识别并核验接入
                  </button>
                </div>

                {probeError && (
                  <div className="text-xs font-medium text-[#B91C1C] bg-[#FEE2E2] rounded-xl px-3 py-2">
                    {probeError}
                  </div>
                )}

                {probedServer && (
                  <div className="rounded-xl border border-[#A7F3D0] bg-[#E3F3F0] px-3.5 py-3 space-y-1.5">
                    <div className="flex items-center justify-between gap-2">
                      <div className="text-xs font-bold text-[#0F6E63] truncate">
                        {probedServer.connectionMode === 'tsnet'
                          ? `HC2: 校验通过（tsnet 静默入网就绪${probedServer.hc2MemberLabel ? ` · ${probedServer.hc2MemberLabel}` : ''}）：${probedServer.familyName}`
                          : probedServer.usedFallback
                            ? `主域名不可达，已自动兜底切换至：${probedServer.familyName}`
                            : `已联通隧道域名服务端：${probedServer.familyName}`}
                      </div>
                      <button
                        type="button"
                        onClick={() => {
                          setProbedServer(null);
                          setProbeError(null);
                        }}
                        className="text-xs font-semibold text-[#0F6E63] hover:underline shrink-0"
                      >
                        清除
                      </button>
                    </div>
                    <div className="text-[11px] font-mono text-[#111827] truncate">
                      {probedServer.connectionMode === 'tsnet'
                        ? probedServer.fallbackDomains.length > 0
                          ? `接入路径：tsnet 专线直连 (登录即核销作废) · 已同步兜底 ${probedServer.serverUrl}`
                          : '接入路径：纯 tsnet 专线直连（登录即核销作废，管理端暂未配置隧道域名）'
                        : `当前直连：${probedServer.serverUrl}`}
                    </div>
                    {probedServer.fallbackDomains.length > 0 ? (
                      <div className="text-[11px] text-[#0F6E63]">
                        已加密缓存共 {probedServer.fallbackDomains.length} 个经 tsnet 同步的兜底域名（
                        {probedServer.fallbackDomains.join(' · ')}）
                      </div>
                    ) : (
                      probedServer.connectionMode === 'tsnet' && (
                        <div className="text-[11px] text-[#0F6E63]">
                          无需提前绑定域名；后续管理端配置隧道与域名后，将通过 tsnet 自动后台推送至本机保存兜底。
                        </div>
                      )
                    )}
                  </div>
                )}
              </div>

              {/* Step 2: Direct Auth (Password Login OR 16-char Passcode Login for Safari) */}
              <form
                onSubmit={authMode === 'password' ? handlePasswordSubmit : handlePasscodeSubmit}
                className="bg-white rounded-2xl border border-[#E1E5E0] p-5 space-y-4"
              >
                <div className="space-y-2.5">
                  <div>
                    <h2 className="text-base font-bold text-[#111827]">第二步：验证身份（管理员 / iPhone Safari 网页入口）</h2>
                    <p className="text-xs text-[#5D6660] mt-0.5">
                      管理员可直接使用账号密码登录；iPhone Safari 公网隧道访客请使用「授权手机号 + 16 位口令码」验证进入（昵称允许重复）
                    </p>
                  </div>

                  <div className="grid grid-cols-2 gap-1.5 p-1 rounded-xl bg-[#F6F7F5] border border-[#E1E5E0]">
                    <button
                      type="button"
                      onClick={() => {
                        setAuthMode('password');
                        setConnectError(null);
                      }}
                      className={`h-9 rounded-lg text-xs font-semibold inline-flex items-center justify-center gap-1.5 transition-colors whitespace-nowrap ${
                        authMode === 'password'
                          ? 'bg-white text-[#111827] border border-[#E1E5E0]'
                          : 'text-[#5D6660] hover:text-[#111827]'
                      }`}
                    >
                      <Lock className="w-3.5 h-3.5" />
                      账号密码登录
                    </button>
                    <button
                      type="button"
                      onClick={() => {
                        setAuthMode('passcode');
                        setConnectError(null);
                      }}
                      className={`h-9 rounded-lg text-xs font-semibold inline-flex items-center justify-center gap-1.5 transition-colors whitespace-nowrap ${
                        authMode === 'passcode'
                          ? 'bg-white text-[#111827] border border-[#E1E5E0]'
                          : 'text-[#5D6660] hover:text-[#111827]'
                      }`}
                    >
                      <KeyRound className="w-3.5 h-3.5" />
                      16 位口令码登录
                    </button>
                  </div>
                </div>

                {visiblePresets.length > 0 && (
                  <div className="space-y-1.5">
                    <div className="text-[11px] font-medium text-[#5D6660]">快捷体验账号（点击自动填入）：</div>
                    <div className="flex flex-wrap gap-2">
                      {visiblePresets.map((preset) => (
                        <button
                          key={`${preset.mode}-${preset.label}`}
                          type="button"
                          onClick={() => {
                            runProbeTarget(preset.targetInput);
                            if (preset.mode === 'password') {
                              setAccountInput(preset.account);
                              setPasswordInput(preset.password);
                            } else {
                              setPhoneInput(preset.phone);
                              setPasscodeInput(preset.passcode);
                              setDisplayNameInput(preset.displayName);
                              setPasswordInput(preset.password);
                            }
                            setConnectError(null);
                          }}
                          className="px-2.5 py-1.5 rounded-lg border border-[#E1E5E0] bg-[#FAFBF9] hover:border-[#0F6E63] hover:text-[#0F6E63] text-xs font-medium text-[#111827] transition-colors whitespace-nowrap"
                        >
                          {preset.label}
                        </button>
                      ))}
                    </div>
                  </div>
                )}

                {authMode === 'password' ? (
                  <div className="space-y-3">
                    <div>
                      <label className="block text-xs font-medium text-[#5D6660] mb-1">
                        账号（手机号或聊天昵称）
                      </label>
                      <input
                        type="text"
                        value={accountInput}
                        onChange={(e) => {
                          setAccountInput(e.target.value);
                          setConnectError(null);
                        }}
                        placeholder="例如 13800138000 或 Alex"
                        className="w-full h-11 px-3.5 rounded-xl border border-[#E1E5E0] bg-[#FAFBF9] text-sm text-[#111827] focus:outline-none focus:border-[#0F6E63]"
                      />
                    </div>
                    <div>
                      <label className="block text-xs font-medium text-[#5D6660] mb-1">登录密码</label>
                      <input
                        type="password"
                        value={passwordInput}
                        onChange={(e) => {
                          setPasswordInput(e.target.value);
                          setConnectError(null);
                        }}
                        placeholder="输入您的登录密码（演示默认 1234）"
                        className="w-full h-11 px-3.5 rounded-xl border border-[#E1E5E0] bg-[#FAFBF9] text-sm text-[#111827] focus:outline-none focus:border-[#0F6E63]"
                      />
                    </div>
                  </div>
                ) : (
                  <div className="space-y-3">
                    <div>
                      <label className="block text-xs font-medium text-[#5D6660] mb-1">授权手机号</label>
                      <input
                        type="text"
                        value={phoneInput}
                        onChange={(e) => {
                          setPhoneInput(e.target.value);
                          setConnectError(null);
                        }}
                        placeholder="例如 13800138009"
                        className="w-full h-11 px-3.5 rounded-xl border border-[#E1E5E0] bg-[#FAFBF9] text-sm text-[#111827] focus:outline-none focus:border-[#0F6E63]"
                      />
                    </div>

                    <div>
                      <label className="block text-xs font-medium text-[#5D6660] mb-1">16 位口令码</label>
                      <input
                        type="text"
                        value={passcodeInput}
                        onChange={(e) => {
                          setPasscodeInput(e.target.value);
                          setConnectError(null);
                        }}
                        placeholder="粘贴管理员发放的 16 位口令码"
                        className="w-full h-11 px-3.5 rounded-xl border border-[#E1E5E0] bg-[#FAFBF9] text-sm font-mono text-[#111827] focus:outline-none focus:border-[#0F6E63]"
                      />
                    </div>

                    <div>
                      <label className="block text-xs font-medium text-[#5D6660] mb-1">
                        聊天昵称（可选，允许与其他成员重复）
                      </label>
                      <input
                        type="text"
                        value={displayNameInput}
                        onChange={(e) => {
                          setDisplayNameInput(e.target.value);
                          setConnectError(null);
                        }}
                        placeholder="可选：设置您的聊天昵称"
                        className="w-full h-11 px-3.5 rounded-xl border border-[#E1E5E0] bg-[#FAFBF9] text-sm text-[#111827] focus:outline-none focus:border-[#0F6E63]"
                      />
                    </div>

                    <div>
                      <label className="block text-xs font-medium text-[#5D6660] mb-1">
                        登录密码（可选，留空即凭手机号 + 16 位口令码直接进入）
                      </label>
                      <input
                        type="password"
                        value={passwordInput}
                        onChange={(e) => {
                          setPasswordInput(e.target.value);
                          setConnectError(null);
                        }}
                        placeholder="可选：留空直接验证进入"
                        className="w-full h-11 px-3.5 rounded-xl border border-[#E1E5E0] bg-[#FAFBF9] text-sm text-[#111827] focus:outline-none focus:border-[#0F6E63]"
                      />
                    </div>
                  </div>
                )}

                {connectError && (
                  <div className="text-xs font-medium text-[#B91C1C] bg-[#FEE2E2] rounded-xl px-3 py-2">
                    {connectError}
                  </div>
                )}

                <button
                  type="submit"
                  className="w-full h-12 rounded-xl bg-[#0F6E63] hover:bg-[#0C5A50] text-white text-sm font-semibold transition-colors"
                >
                  {authMode === 'password' ? '直连服务端并登录' : '验证口令码并进入家庭'}
                </button>
              </form>
            </>
          )}
        </div>

        {/* Relogin / App Lock Unlock Modal */}
        {reloginTarget && (
          <div className="fixed inset-0 z-50 bg-black/40 flex items-center justify-center p-4">
            <form
              onSubmit={handleReloginSubmit}
              className="w-full max-w-sm bg-white rounded-2xl border border-[#E1E5E0] p-5 space-y-4"
            >
              <div>
                <h3 className="text-base font-bold text-[#111827]">
                  {memberOnlyMode
                    ? `应用锁解锁 · ${formatFamilyLabel(reloginTarget, savedAccounts)}`
                    : `重新登录 ${formatFamilyLabel(reloginTarget, savedAccounts)}`}
                </h3>
                <p className="text-xs text-[#5D6660] mt-1">
                  {memberOnlyMode
                    ? `当前成员：${reloginTarget.displayName}（本机已保持 tsnet 入网，仅校验本地应用锁）`
                    : `账号：${reloginTarget.displayName}（${reloginTarget.phone}）`}
                </p>
              </div>
              <input
                type="password"
                value={reloginPassword}
                onChange={(e) => {
                  setReloginPassword(e.target.value);
                  setReloginError(null);
                }}
                placeholder={memberOnlyMode ? '输入本机应用锁密码（演示默认 1234）' : '输入登录密码（演示默认 1234）'}
                className="w-full h-11 px-3.5 rounded-xl border border-[#E1E5E0] bg-[#FAFBF9] text-sm"
              />
              {reloginError && <div className="text-xs text-[#B91C1C]">{reloginError}</div>}
              <div className="flex justify-end gap-2">
                <button
                  type="button"
                  onClick={() => setReloginTarget(null)}
                  className="px-4 py-2 text-xs font-semibold text-[#5D6660]"
                >
                  取消
                </button>
                <button
                  type="submit"
                  className="px-4 py-2 rounded-xl bg-[#0F6E63] hover:bg-[#0C5A50] text-white text-xs font-semibold transition-colors"
                >
                  {memberOnlyMode ? '解锁进入' : '登录'}
                </button>
              </div>
            </form>
          </div>
        )}
      </div>
    );
  }

  // ==========================================
  // SCREEN 2: Member Client Quick Authorization View (isAdmin only)
  // ==========================================
  if (effectiveMode === 'admin') {
    const normAdmin = server.authorizedAdminAccount.trim().replace(/[\s-]+/g, '').toLowerCase();
    const occupiedSlots = computeOccupiedFamilySlots(server, members);
    const remainingSlots = Math.max(0, MAX_FAMILY_SLOTS - occupiedSlots);
    const slotsFull = occupiedSlots >= MAX_FAMILY_SLOTS;
    const cleanInputPhone = normalizePhone(authPhoneInput);
    const isUpdatingExisting =
      cleanInputPhone.length > 0 &&
      server.authorizedPhones.some(
        (p) => normalizePhone(p.phone).toLowerCase() === cleanInputPhone.toLowerCase()
      );
    const submitBlocked = slotsFull && !isUpdatingExisting;

    return (
      <div className="bg-[#F6F7F5] min-h-[calc(100vh-3.5rem)]">
        <div className="bg-white border-b border-[#E1E5E0]">
          <div className="max-w-3xl mx-auto px-4 h-14 flex items-center justify-between gap-3">
            <div className="flex items-center gap-3 min-w-0">
              <button
                type="button"
                onClick={() => setMode('chat')}
                className="p-2 -ml-2 rounded-xl text-[#111827] hover:bg-[#F0F2EE]"
              >
                <ArrowLeft className="w-4 h-4" />
              </button>
              <div className="min-w-0">
                <div className="text-sm font-bold text-[#111827]">家庭授权管理</div>
                <div className="text-[11px] text-[#5D6660] truncate">
                  生成成员专属 16 位口令码，管理五频道可见成员与 AI 模型开关
                </div>
              </div>
            </div>
            <button
              type="button"
              onClick={() => setAdminError(null)}
              className="p-2 rounded-xl text-[#5D6660] hover:bg-[#F0F2EE]"
              title="刷新"
            >
              <RefreshCw className="w-4 h-4" />
            </button>
          </div>
        </div>

        <div className="max-w-3xl mx-auto p-5 space-y-5">
          {/* Authorization Sheet */}
          <div className="bg-white rounded-2xl border border-[#E1E5E0] p-5 space-y-4">
            <div className="flex flex-wrap items-center justify-between gap-3">
              <div>
                <h2 className="text-base font-bold text-[#111827]">授权新成员手机号</h2>
                <p className="text-xs text-[#5D6660] mt-0.5">
                  每位成员分配独立 16 位口令码（与管理员口令隔离），保存后仅写入本机家庭服务端。
                </p>
              </div>
              {onToggleRegistrationLock && (
                <div className="flex items-center gap-2 rounded-xl border border-[#E1E5E0] bg-[#FAFBF9] px-3 py-2">
                  <span className="text-xs font-semibold text-[#111827]">
                    {server.registrationLocked ? '已锁定新成员注册' : '允许新成员注册'}
                  </span>
                  <button
                    type="button"
                    role="switch"
                    aria-checked={server.registrationLocked}
                    onClick={() => onToggleRegistrationLock(!server.registrationLocked)}
                    className={`relative w-10 h-5 rounded-full transition-colors shrink-0 ${
                      server.registrationLocked ? 'bg-[#D97706]' : 'bg-[#CBD5E1]'
                    }`}
                  >
                    <span
                      className={`block w-4 h-4 rounded-full bg-white transition-transform ${
                        server.registrationLocked ? 'translate-x-5' : 'translate-x-0.5'
                      }`}
                    />
                  </button>
                </div>
              )}
            </div>

            <div
              className={`rounded-xl border p-3 space-y-2 ${
                slotsFull
                  ? 'bg-[#FFFBEB] border-[#FCD34D]'
                  : 'bg-[#E3F3F0] border-[#A7F3D0]'
              }`}
            >
              <div className="flex items-center justify-between gap-2 text-xs">
                <span className={`font-bold tabular-nums ${slotsFull ? 'text-[#92400E]' : 'text-[#0F6E63]'}`}>
                  授权名额：{occupiedSlots} / {MAX_FAMILY_SLOTS}（含管理员）
                </span>
                <span className={`font-semibold tabular-nums ${slotsFull ? 'text-[#B45309]' : 'text-[#0F6E63]'}`}>
                  {slotsFull ? '名额已满' : `剩余 ${remainingSlots} 个`}
                </span>
              </div>
              <div className="w-full h-1.5 rounded-full bg-white overflow-hidden">
                <div
                  className={`h-full rounded-full transition-all ${
                    slotsFull ? 'bg-[#D97706]' : 'bg-[#0F6E63]'
                  }`}
                  style={{ width: `${Math.min(100, Math.round((occupiedSlots / MAX_FAMILY_SLOTS) * 100))}%` }}
                />
              </div>
              <p className={`text-[11px] leading-relaxed ${slotsFull ? 'text-[#92400E]' : 'text-[#111827]'}`}>
                {slotsFull
                  ? `已达 ${MAX_FAMILY_SLOTS} 人上限（含管理员），为防止隧道高延时拥堵，请先撤销或移除成员后再新增。`
                  : `为保证音视频与消息低延迟体验，每个家庭限制最多 ${MAX_FAMILY_SLOTS} 个授权名额（含管理员）。`}
              </p>
            </div>

            <form onSubmit={handleAuthorizeSubmit} className="space-y-3">
              <div className="grid grid-cols-1 sm:grid-cols-2 gap-3">
                <div>
                  <label className="block text-xs font-medium text-[#5D6660] mb-1">成员手机号</label>
                  <input
                    type="text"
                    value={authPhoneInput}
                    onChange={(e) => {
                      setAuthPhoneInput(e.target.value);
                      setAdminError(null);
                    }}
                    placeholder="例如 13612345678"
                    className="w-full h-11 px-3.5 rounded-xl border border-[#E1E5E0] bg-[#FAFBF9] text-sm focus:outline-none focus:border-[#0F6E63]"
                  />
                </div>
                <div>
                  <label className="block text-xs font-medium text-[#5D6660] mb-1">成员备注（可选）</label>
                  <input
                    type="text"
                    value={authNoteInput}
                    onChange={(e) => setAuthNoteInput(e.target.value)}
                    placeholder="可选备注"
                    className="w-full h-11 px-3.5 rounded-xl border border-[#E1E5E0] bg-[#FAFBF9] text-sm focus:outline-none focus:border-[#0F6E63]"
                  />
                </div>
              </div>

              {adminError && <div className="text-xs text-[#B91C1C]">{adminError}</div>}

              <button
                type="submit"
                disabled={submitBlocked}
                className="w-full h-12 rounded-xl bg-[#0F6E63] hover:bg-[#0C5A50] disabled:bg-[#E2E8F0] disabled:text-[#64748B] disabled:cursor-not-allowed text-white text-sm font-semibold inline-flex items-center justify-center gap-2 transition-colors"
              >
                <UserPlus className="w-4 h-4" />
                {submitBlocked
                  ? `授权名额已满（${occupiedSlots}/${MAX_FAMILY_SLOTS}）`
                  : '生成 16 位成员口令码'}
              </button>
            </form>

            {latestAuthorizedEntry && (
              <div className="rounded-xl bg-[#E3F3F0] border border-[#A7F3D0] p-4 space-y-2.5">
                <div className="flex items-center justify-between gap-2">
                  <span className="text-sm font-bold text-[#0F6E63]">
                    新口令 · {latestAuthorizedEntry.phone}
                  </span>
                  <span className="text-xs font-semibold text-[#0F6E63]">已在本机服务端生效</span>
                </div>
                <div className="text-xs font-mono text-[#111827] break-all">
                  {latestAuthorizedEntry.passcode}
                </div>
                <button
                  type="button"
                  onClick={() => triggerCopy('latest-passcode', latestAuthorizedEntry.passcode)}
                  className="w-full h-9 rounded-xl border border-[#A7F3D0] bg-white text-xs font-semibold text-[#0F6E63] inline-flex items-center justify-center gap-1.5"
                >
                  <Copy className="w-3.5 h-3.5" />
                  {copiedKey === 'latest-passcode' ? '已复制口令' : '复制口令'}
                </button>
              </div>
            )}

            {server.authorizedPhones.length > 0 && (
              <div className="border-t border-[#E1E5E0] pt-4 space-y-2">
                <div className="text-sm font-semibold text-[#111827]">
                  授权白名单（{server.authorizedPhones.length}）
                </div>
                <div className="divide-y divide-[#E1E5E0]">
                  {server.authorizedPhones.map((entry) => {
                    const isAdminPhone =
                      normAdmin.length > 0 &&
                      entry.phone.replace(/[\s-]+/g, '').toLowerCase() === normAdmin;
                    return (
                      <div key={entry.phone} className="py-3 flex items-center justify-between gap-3">
                        <div className="min-w-0 space-y-0.5">
                          <div className="text-sm font-mono font-semibold text-[#111827]">
                            {isAdminPhone ? `${entry.phone}（管理员）` : entry.phone}
                          </div>
                          <div className="text-xs text-[#5D6660]">
                            {entry.note ? `${entry.note} · ` : ''}
                            {entry.usedByDisplayName ? `已激活：${entry.usedByDisplayName}` : '待成员首次注册'}
                          </div>
                          {!isAdminPhone && entry.passcode && (
                            <div className="text-[11px] font-mono text-[#5D6660] truncate">
                              {entry.passcode}
                            </div>
                          )}
                        </div>
                        {!isAdminPhone && (
                          <div className="flex items-center gap-1 shrink-0">
                            <button
                              type="button"
                              onClick={() => triggerCopy(`entry-${entry.phone}`, entry.passcode)}
                              className="p-2 text-[#5D6660] hover:text-[#0F6E63] rounded-lg"
                              title="复制口令"
                            >
                              {copiedKey === `entry-${entry.phone}` ? (
                                <Check className="w-4 h-4 text-[#0F6E63]" />
                              ) : (
                                <Copy className="w-4 h-4" />
                              )}
                            </button>
                            <button
                              type="button"
                              onClick={() => onRevokeAuthorizedPhone(entry.phone)}
                              className="p-2 text-[#B91C1C] hover:bg-[#FEE2E2] rounded-lg"
                              title="撤销授权"
                            >
                              <Trash2 className="w-4 h-4" />
                            </button>
                          </div>
                        )}
                      </div>
                    );
                  })}
                </div>
              </div>
            )}
          </div>

          {/* Channel Permission, Private Channels & AI Model Config Sheet */}
          <div className="bg-white rounded-2xl border border-[#E1E5E0] p-5 space-y-4">
            <div className="flex flex-wrap items-center justify-between gap-3">
              <div>
                <h2 className="text-base font-bold text-[#111827]">家庭频道权限与私密频道管理</h2>
                <p className="text-xs text-[#5D6660] mt-0.5">
                  普通频道与成员私聊由成员设备分布式存储；私密频道由主节点加密存储，且仅允许进入的成员可见标签。
                </p>
              </div>
              {onCreatePrivateRoom && (
                <button
                  type="button"
                  onClick={() => {
                    setPrivateRoomName('');
                    setPrivateRoomDesc('');
                    setPrivateRoomMemberIds(currentUser ? [currentUser.id] : []);
                    setCreatePrivateError(null);
                    setShowCreatePrivateModal(true);
                  }}
                  className="h-9 px-3.5 rounded-xl bg-[#0F6E63] hover:bg-[#0C5A50] text-white text-xs font-semibold inline-flex items-center gap-1.5 whitespace-nowrap"
                >
                  <Lock className="w-3.5 h-3.5" />
                  + 创建私密频道
                </button>
              )}
            </div>

            {rooms.length > 0 && (
              <div className="divide-y divide-[#E1E5E0]">
                {rooms
                  .filter((r) => !r.id.startsWith('dm:'))
                  .map((room) => {
                    const isPrivateRoom = Boolean(room.isPrivate);
                    const isCustomPrivate = room.id.startsWith('private-');
                    const visibilityDesc = isPrivateRoom
                      ? !room.visibleMemberIds || room.visibleMemberIds.length === 0
                        ? '尚未指定可见成员（所有成员标签栏均隐藏）'
                        : `仅授权成员可见：${room.visibleMemberIds
                            .map((id) => members.find((m) => m.id === id)?.displayName ?? id)
                            .join('、')}`
                      : room.visibleToAll !== false
                        ? '全部家庭成员可见'
                        : !room.visibleMemberIds || room.visibleMemberIds.length === 0
                          ? '仅管理员可见'
                          : `仅以下成员可见：${room.visibleMemberIds
                              .map((id) => members.find((m) => m.id === id)?.displayName ?? id)
                              .join('、')}`;
                    return (
                      <div key={room.id} className="py-3 flex items-center justify-between gap-3">
                        <div className="min-w-0 space-y-0.5">
                          <div className="flex items-center gap-2 flex-wrap">
                            <span className="text-sm font-semibold text-[#111827]">{room.name}</span>
                            <span
                              className={`text-[11px] font-semibold ${
                                isPrivateRoom ? 'text-[#B45309]' : 'text-[#0F6E63]'
                              }`}
                            >
                              {isPrivateRoom ? '· 私密频道(主端存储)' : '· 分布式(成员自存)'}
                            </span>
                            <span
                              className={`text-[11px] font-semibold ${
                                room.aiEnabled ? 'text-[#0F6E63]' : 'text-[#5D6660]'
                              }`}
                            >
                              {room.aiEnabled ? '· 已开启 AI' : ''}
                            </span>
                          </div>
                          {room.description && (
                            <div className="text-xs text-[#5D6660] truncate">{room.description}</div>
                          )}
                          <div className="text-[11px] font-medium text-[#5D6660]">{visibilityDesc}</div>
                        </div>
                        <div className="flex items-center gap-1 shrink-0">
                          <button
                            type="button"
                            onClick={() => {
                              setEditingRoomConfig(room);
                              setEditVisibleToAll(isPrivateRoom ? false : room.visibleToAll !== false);
                              setEditSelectedMemberIds(room.visibleMemberIds ?? []);
                              setEditAiEnabled(Boolean(room.aiEnabled));
                            }}
                            className="p-2 text-[#0F6E63] hover:bg-[#E3F3F0] rounded-lg"
                            title="配置成员权限与 AI"
                          >
                            <SlidersHorizontal className="w-4 h-4" />
                          </button>
                          {isCustomPrivate && onDeletePrivateRoom && (
                            <button
                              type="button"
                              onClick={() => setConfirmDeletePrivateRoom(room)}
                              className="p-2 text-[#B91C1C] hover:bg-[#FEE2E2] rounded-lg"
                              title="删除私密频道"
                            >
                              <Trash2 className="w-4 h-4" />
                            </button>
                          )}
                        </div>
                      </div>
                    );
                  })}
              </div>
            )}
          </div>

          {/* Registered Members Sheet */}
          {members.length > 0 && (
            <div className="bg-white rounded-2xl border border-[#E1E5E0] p-5 space-y-2">
              <div className="text-sm font-semibold text-[#111827]">
                已加入家庭成员（{members.length}）
              </div>
              <div className="divide-y divide-[#E1E5E0]">
                {members.map((member) => {
                  const isSelf = member.id === currentUser?.id;
                  return (
                    <div key={member.id} className="py-2.5 flex items-center justify-between gap-3">
                      <div className="min-w-0">
                        <div className="text-sm font-medium text-[#111827]">
                          {member.displayName}
                          {member.isAdmin ? ' · 管理员' : ''}
                        </div>
                        <div className="text-xs text-[#5D6660]">
                          {member.roleLabel}
                          {member.phone ? ` · ${member.phone}` : ''}
                          {member.online ? ' · 在线' : ' · 离线'}
                        </div>
                      </div>
                      <div className="flex items-center gap-1 shrink-0">
                        <button
                          type="button"
                          onClick={() => {
                            setResetPinTarget(member);
                            setResetPinValue('');
                          }}
                          className="p-2 text-[#5D6660] hover:text-[#0F6E63] rounded-lg"
                          title="重置登录密码"
                        >
                          <RotateCcw className="w-4 h-4" />
                        </button>
                        {!isSelf && !member.isAdmin && (
                          <button
                            type="button"
                            onClick={() => onAdminRemoveMember(member.id)}
                            className="p-2 text-[#B91C1C] hover:bg-[#FEE2E2] rounded-lg"
                            title="移除成员"
                          >
                            <Trash2 className="w-4 h-4" />
                          </button>
                        )}
                      </div>
                    </div>
                  );
                })}
              </div>
            </div>
          )}
        </div>

        {/* Create Private Channel Modal */}
        {showCreatePrivateModal && onCreatePrivateRoom && (
          <div className="fixed inset-0 z-50 bg-black/40 flex items-center justify-center p-4">
            <div className="w-full max-w-sm bg-white rounded-2xl border border-[#E1E5E0] p-5 space-y-4">
              <div>
                <h3 className="text-base font-bold text-[#111827]">创建私密频道</h3>
                <p className="text-xs text-[#5D6660] mt-0.5">
                  仅勾选成员可见该频道标签；聊天记录加密保存在主管理端。
                </p>
              </div>
              <div className="space-y-2.5">
                <input
                  type="text"
                  value={privateRoomName}
                  onChange={(e) => {
                    setPrivateRoomName(e.target.value);
                    setCreatePrivateError(null);
                  }}
                  placeholder="私密频道名称（如：财务账簿）"
                  className="w-full h-10 px-3.5 rounded-xl border border-[#E1E5E0] bg-[#FAFBF9] text-sm"
                />
                <input
                  type="text"
                  value={privateRoomDesc}
                  onChange={(e) => setPrivateRoomDesc(e.target.value)}
                  placeholder="频道说明（可选）"
                  className="w-full h-10 px-3.5 rounded-xl border border-[#E1E5E0] bg-[#FAFBF9] text-xs"
                />
              </div>
              <div className="space-y-1.5">
                <div className="text-xs font-semibold text-[#111827]">允许进入的成员</div>
                <div className="max-h-44 overflow-y-auto space-y-1.5 border border-[#E1E5E0] rounded-xl p-2.5 bg-[#FAFBF9]">
                  {members.map((member) => {
                    const checked = privateRoomMemberIds.includes(member.id);
                    return (
                      <label
                        key={member.id}
                        className="flex items-center gap-2.5 py-1 cursor-pointer text-xs text-[#111827]"
                      >
                        <input
                          type="checkbox"
                          checked={checked}
                          onChange={(e) =>
                            setPrivateRoomMemberIds((prev) =>
                              e.target.checked
                                ? [...prev, member.id]
                                : prev.filter((id) => id !== member.id)
                            )
                          }
                          className="w-4 h-4 rounded accent-[#0F6E63]"
                        />
                        <span>
                          {member.displayName}
                          {member.isAdmin ? ' (管理员)' : ''}
                        </span>
                      </label>
                    );
                  })}
                </div>
              </div>
              {createPrivateError && <div className="text-xs text-[#B91C1C]">{createPrivateError}</div>}
              <div className="flex justify-end gap-2">
                <button
                  type="button"
                  onClick={() => setShowCreatePrivateModal(false)}
                  className="px-4 py-2 text-xs font-semibold text-[#5D6660]"
                >
                  取消
                </button>
                <button
                  type="button"
                  onClick={() => {
                    const res = onCreatePrivateRoom(
                      privateRoomName.trim(),
                      privateRoomDesc.trim(),
                      privateRoomMemberIds
                    );
                    if (!res.ok) {
                      setCreatePrivateError(res.error);
                      return;
                    }
                    setShowCreatePrivateModal(false);
                  }}
                  className="px-4 py-2 rounded-xl bg-[#0F6E63] hover:bg-[#0C5A50] text-white text-xs font-semibold"
                >
                  创建频道
                </button>
              </div>
            </div>
          </div>
        )}

        {/* Delete Private Channel Modal */}
        {confirmDeletePrivateRoom && onDeletePrivateRoom && (
          <div className="fixed inset-0 z-50 bg-black/40 flex items-center justify-center p-4">
            <div className="w-full max-w-sm bg-white rounded-2xl border border-[#E1E5E0] p-5 space-y-4">
              <h3 className="text-base font-bold text-[#111827]">
                删除私密频道「{confirmDeletePrivateRoom.name}」？
              </h3>
              <p className="text-xs text-[#5D6660] leading-relaxed">
                删除后该私密频道及主管理端保存的该频道记录将被永久清除，确定继续吗？
              </p>
              <div className="flex justify-end gap-2">
                <button
                  type="button"
                  onClick={() => setConfirmDeletePrivateRoom(null)}
                  className="px-4 py-2 text-xs font-semibold text-[#5D6660]"
                >
                  取消
                </button>
                <button
                  type="button"
                  onClick={() => {
                    onDeletePrivateRoom(confirmDeletePrivateRoom.id);
                    setConfirmDeletePrivateRoom(null);
                  }}
                  className="px-4 py-2 rounded-xl bg-[#B91C1C] text-white text-xs font-semibold"
                >
                  确认删除
                </button>
              </div>
            </div>
          </div>
        )}

        {/* Edit Room Config & AI Toggle Modal */}
        {editingRoomConfig && (
          <div className="fixed inset-0 z-50 bg-black/40 flex items-center justify-center p-4">
            <div className="w-full max-w-sm bg-white rounded-2xl border border-[#E1E5E0] p-5 space-y-4">
              <h3 className="text-base font-bold text-[#111827]">
                配置「{editingRoomConfig.name}」频道
              </h3>

              <div
                className={`rounded-xl border p-3 flex items-center justify-between gap-3 ${
                  editAiEnabled
                    ? 'bg-[#E3F3F0] border-[#A7F3D0]'
                    : 'bg-[#FAFBF9] border-[#E1E5E0]'
                }`}
              >
                <div className="min-w-0">
                  <div className="text-xs font-bold text-[#111827]">允许该频道调用 AI 模型</div>
                  <div className="text-[11px] text-[#5D6660] mt-0.5">
                    {aiHintForRoom({ ...editingRoomConfig, aiEnabled: editAiEnabled })}
                  </div>
                </div>
                <button
                  type="button"
                  role="switch"
                  aria-checked={editAiEnabled}
                  onClick={() => setEditAiEnabled((prev) => !prev)}
                  className={`relative w-11 h-6 rounded-full transition-colors shrink-0 ${
                    editAiEnabled ? 'bg-[#0F6E63]' : 'bg-[#CBD5E1]'
                  }`}
                >
                  <span
                    className={`block w-5 h-5 rounded-full bg-white transition-transform ${
                      editAiEnabled ? 'translate-x-5' : 'translate-x-0.5'
                    }`}
                  />
                </button>
              </div>

              <div className="space-y-2">
                <div className="text-xs font-semibold text-[#111827]">成员可见权限</div>
                {editingRoomConfig.isPrivate ? (
                  <div className="rounded-xl bg-[#FFFBEB] border border-[#FDE68A] px-3 py-2 text-[11px] text-[#92400E] leading-relaxed">
                    私密频道由主管理端加密保存记录；移除成员仅收回入口并隐藏标签，不会删除该成员历史发言。
                  </div>
                ) : (
                  <div className="grid grid-cols-2 gap-2">
                    <button
                      type="button"
                      onClick={() => setEditVisibleToAll(true)}
                      className={`h-9 rounded-xl text-xs font-semibold ${
                        editVisibleToAll ? 'bg-[#0F6E63] text-white' : 'bg-[#F0F2EE] text-[#111827]'
                      }`}
                    >
                      全部成员可见
                    </button>
                    <button
                      type="button"
                      onClick={() => setEditVisibleToAll(false)}
                      className={`h-9 rounded-xl text-xs font-semibold ${
                        !editVisibleToAll ? 'bg-[#0F6E63] text-white' : 'bg-[#F0F2EE] text-[#111827]'
                      }`}
                    >
                      指定成员可见
                    </button>
                  </div>
                )}
                {(editingRoomConfig.isPrivate || !editVisibleToAll) && (
                  <div className="space-y-2 max-h-48 overflow-y-auto pt-1">
                    {(editingRoomConfig.isPrivate ? members : nonAdminMembers).length === 0 ? (
                      <div className="text-xs text-[#5D6660]">
                        {editingRoomConfig.isPrivate ? '暂无可选成员。' : '暂无普通成员，保存后仅管理员可见。'}
                      </div>
                    ) : (
                      (editingRoomConfig.isPrivate ? members : nonAdminMembers).map((member) => {
                        const checked = editSelectedMemberIds.includes(member.id);
                        return (
                          <label
                            key={member.id}
                            className="flex items-center gap-2.5 py-1 cursor-pointer text-sm text-[#111827]"
                          >
                            <input
                              type="checkbox"
                              checked={checked}
                              onChange={(e) =>
                                setEditSelectedMemberIds((prev) =>
                                  e.target.checked
                                    ? [...prev, member.id]
                                    : prev.filter((id) => id !== member.id)
                                )
                              }
                              className="w-4 h-4 rounded accent-[#0F6E63]"
                            />
                            <span>
                              {member.displayName}
                              {member.isAdmin ? ' (管理员)' : ''}
                            </span>
                          </label>
                        );
                      })
                    )}
                  </div>
                )}
              </div>

              <div className="flex justify-end gap-2">
                <button
                  type="button"
                  onClick={() => setEditingRoomConfig(null)}
                  className="px-4 py-2 text-xs font-semibold text-[#5D6660]"
                >
                  取消
                </button>
                <button
                  type="button"
                  onClick={() => {
                    const forceRestricted = Boolean(editingRoomConfig.isPrivate) || !editVisibleToAll;
                    onUpdateRoomConfig(
                      editingRoomConfig.id,
                      !forceRestricted,
                      forceRestricted ? editSelectedMemberIds : [],
                      editAiEnabled
                    );
                    setEditingRoomConfig(null);
                  }}
                  className="px-4 py-2 rounded-xl bg-[#0F6E63] hover:bg-[#0C5A50] text-white text-xs font-semibold transition-colors"
                >
                  保存配置
                </button>
              </div>
            </div>
          </div>
        )}

        {/* Reset Pin Modal */}
        {resetPinTarget && (
          <div className="fixed inset-0 z-50 bg-black/40 flex items-center justify-center p-4">
            <div className="w-full max-w-sm bg-white rounded-2xl border border-[#E1E5E0] p-5 space-y-4">
              <h3 className="text-base font-bold text-[#111827]">
                重置「{resetPinTarget.displayName}」的登录密码
              </h3>
              <input
                type="password"
                value={resetPinValue}
                onChange={(e) => setResetPinValue(e.target.value)}
                placeholder="新密码（至少 4 位）"
                className="w-full h-11 px-3.5 rounded-xl border border-[#E1E5E0] bg-[#FAFBF9] text-sm"
              />
              <div className="flex justify-end gap-2">
                <button
                  type="button"
                  onClick={() => setResetPinTarget(null)}
                  className="px-4 py-2 text-xs font-semibold text-[#5D6660]"
                >
                  取消
                </button>
                <button
                  type="button"
                  disabled={resetPinValue.trim().length < 4}
                  onClick={() => {
                    onAdminResetMemberPin(resetPinTarget.id, resetPinValue.trim());
                    setResetPinTarget(null);
                  }}
                  className="px-4 py-2 rounded-xl bg-[#0F6E63] hover:bg-[#0C5A50] disabled:opacity-40 text-white text-xs font-semibold transition-colors"
                >
                  确认重置
                </button>
              </div>
            </div>
          </div>
        )}
      </div>
    );
  }

  // ==========================================
  // SCREEN 3: Main Member Workspace (Sidebar + Clean Workspace + Mobile Bottom Nav)
  // ==========================================
  const navItems: Array<{ id: MemberFeatureTab; label: string; icon: typeof MessageSquare }> =
    unifiedAppMode
      ? [
          { id: 'chat', label: '聊天', icon: MessageSquare },
          { id: 'contacts', label: '联系人与视频', icon: Users },
          { id: 'ai', label: 'AI 工坊', icon: Sparkles },
          { id: 'profile', label: '设置与节点', icon: Settings },
        ]
      : [
          { id: 'chat', label: '加密聊天', icon: MessageSquare },
          { id: 'contacts', label: '联系人', icon: Users },
          { id: 'ai', label: 'AI 工坊', icon: Sparkles },
          ...(effectiveShowDomainsTab ? [{ id: 'domains' as const, label: '域名与我', icon: Globe }] : []),
          ...(adminConsoleContent && !memberOnlyMode
            ? [{ id: 'admin-console' as const, label: adminConsoleLabel, icon: Settings }]
            : []),
        ];

  const handleAddBackupDomain = (e: React.FormEvent) => {
    e.preventDefault();
    const norm = normalizeMemberDomainInput(customBackupInput);
    if (!norm) {
      setDomainNotice({ ok: false, text: '请输入合法的 HTTPS 域名（如 https://bak.example.com）' });
      return;
    }
    const merged = Array.from(new Set([...receivedFallbackDomains, norm]));
    onSaveMemberFallbackDomains(merged);
    setCustomBackupInput('');
    setDomainNotice({ ok: true, text: `已将 ${norm} 加密存入本机兜底域名库` });
  };

  return (
    <div className="bg-[#F6F7F5] min-h-[calc(100vh-3.5rem)] flex flex-col md:flex-row">
      {/* Desktop Left Navigation Rail */}
      <aside className="hidden md:flex md:w-60 lg:w-64 shrink-0 bg-white border-r border-[#E1E5E0] flex-col justify-between p-4">
        <div className="space-y-5">
          {/* Family Card Switcher */}
          <button
            type="button"
            onClick={() => setShowFamilySwitcherModal(true)}
            className="w-full text-left p-3 rounded-xl border border-[#E1E5E0] bg-[#FAFBF9] hover:border-[#0F6E63] transition-colors flex items-center justify-between gap-2"
          >
            <div className="min-w-0">
              <div className="text-sm font-bold text-[#111827] truncate">{currentFamilyHeaderLabel}</div>
              <div className="text-[11px] text-[#5D6660] font-mono truncate">
                {resolvedActiveDomain.replace(/^https?:\/\//i, '')}
              </div>
            </div>
            <ArrowLeftRight className="w-4 h-4 text-[#0F6E63] shrink-0" />
          </button>

          {/* Navigation Links */}
          <nav className="space-y-1" aria-label="HearthChat 功能导航">
            {navItems.map((item) => {
              const Icon = item.icon;
              const active = effectiveMemberTab === item.id;
              return (
                <button
                  key={item.id}
                  type="button"
                  onClick={() => setMemberTab(item.id)}
                  className={`w-full h-10 px-3 rounded-xl text-sm font-semibold flex items-center justify-between gap-2 transition-colors whitespace-nowrap shrink-0 ${
                    active
                      ? 'bg-[#E3F3F0] text-[#0F6E63]'
                      : 'text-[#5D6660] hover:text-[#111827] hover:bg-[#F6F7F5]'
                  }`}
                >
                  <span className="inline-flex items-center gap-2.5">
                    <Icon className="w-4 h-4 shrink-0" />
                    <span>{item.label}</span>
                  </span>
                  {item.id === 'contacts' && videoParticipants.length > 0 && (
                    <span className="text-[11px] font-mono tabular-nums text-[#0F6E63]">
                      视频{videoParticipants.length}人
                    </span>
                  )}
                  {item.id === 'domains' && isUsingBackupDomain && (
                    <span className="text-[10px] font-semibold text-[#B45309]">备线</span>
                  )}
                </button>
              );
            })}

            {canAccessQuickAdmin && (
              <button
                type="button"
                onClick={() => setMode('admin')}
                className="w-full h-10 px-3 rounded-xl text-sm font-semibold text-[#5D6660] hover:text-[#111827] hover:bg-[#F6F7F5] flex items-center gap-2.5 transition-colors whitespace-nowrap shrink-0"
              >
                <ShieldCheck className="w-4 h-4 shrink-0" />
                <span>家庭授权管理</span>
              </button>
            )}
          </nav>
        </div>

        {/* Bottom Current Member Footer */}
        <div className="border-t border-[#E1E5E0] pt-3 space-y-2.5">
          <div className="flex items-center gap-2.5 px-1">
            <div className="w-8 h-8 rounded-lg bg-[#0F6E63] text-white text-xs font-bold flex items-center justify-center shrink-0">
              {currentUser?.displayName.slice(0, 1) || '我'}
            </div>
            <div className="min-w-0 flex-1">
              <div className="text-xs font-bold text-[#111827] truncate">{currentUser?.displayName}</div>
              <div className="text-[11px] text-[#5D6660] truncate">
                {unifiedAppMode
                  ? `${isAdmin ? '我自建的网络 · 管理员' : '已加入的网络 · 成员'}${hasAppLock ? ' · 应用锁已开启' : ''}`
                  : canAccessQuickAdmin
                    ? `管理员 · ${receivedFallbackDomains.length} 域名已存`
                    : '家庭成员 · 已接入加密空间'}
              </div>
            </div>
          </div>
          {unifiedAppMode && hasAppLock && onLockAppLocally && (
            <button
              type="button"
              onClick={onLockAppLocally}
              className="w-full h-9 px-3 rounded-xl bg-[#E3F3F0] hover:bg-[#D1ECE7] text-xs font-semibold text-[#0F6E63] inline-flex items-center justify-center gap-1.5 transition-colors whitespace-nowrap"
            >
              <Lock className="w-3.5 h-3.5" />
              锁定应用
            </button>
          )}
          {!unifiedAppMode && (onToggleMemoryOnlyChat || onChangeLocalAutoCleanMinutes || onClearAllLocalHistory) && (
            <button
              type="button"
              onClick={() => {
                setHistoryPolicyNotice(null);
                setConfirmClearLocalAll(false);
                setShowHistorySettingsModal(true);
              }}
              className="w-full h-9 px-3 rounded-xl border border-[#E1E5E0] hover:border-[#0F6E63] text-xs font-semibold text-[#111827] inline-flex items-center justify-center gap-1.5 transition-colors whitespace-nowrap"
            >
              <SlidersHorizontal className="w-3.5 h-3.5 text-[#0F6E63]" />
              <span>记录设置</span>
              {(memoryOnlyChat || localAutoCleanMinutes > 0) && (
                <span className="text-[10px] font-semibold text-[#0F6E63]">
                  · {memoryOnlyChat ? '仅内存' : formatClientRetentionLabel(localAutoCleanMinutes)}
                </span>
              )}
            </button>
          )}
          {!unifiedAppMode && !effectiveShowDomainsTab && onChangeMemberPin && (
            <button
              type="button"
              onClick={() => {
                setPinChangeNotice(null);
                setShowChangePinModal(true);
              }}
              className="w-full h-8 px-3 rounded-xl border border-[#E1E5E0] hover:border-[#0F6E63] text-xs font-semibold text-[#111827] inline-flex items-center justify-center gap-1.5 transition-colors whitespace-nowrap"
            >
              <KeyRound className="w-3.5 h-3.5 text-[#0F6E63]" />
              {memberOnlyMode ? '修改本机应用锁' : '修改登录密码'}
            </button>
          )}
          <button
            type="button"
            onClick={onLogoutCurrentAccount}
            className="w-full h-9 px-3 rounded-xl border border-[#E1E5E0] hover:border-[#FECACA] hover:bg-[#FEF2F2] text-xs font-semibold text-[#5D6660] hover:text-[#B91C1C] inline-flex items-center justify-center gap-1.5 transition-colors whitespace-nowrap"
          >
            <LogOut className="w-3.5 h-3.5" />
            退出当前登录
          </button>
        </div>
      </aside>

      {/* Main Content Canvas */}
      <div className="flex-1 min-w-0 flex flex-col pb-16 md:pb-0">
        {/* Compact Mobile Top Header */}
        <div className="md:hidden bg-white border-b border-[#E1E5E0] px-4 h-12 flex items-center justify-between gap-2 shrink-0">
          <button
            type="button"
            onClick={() => setShowFamilySwitcherModal(true)}
            className="flex items-center gap-1.5 min-w-0 text-left"
          >
            <span className="text-sm font-bold text-[#111827] truncate">{currentFamilyHeaderLabel}</span>
            <ArrowLeftRight className="w-3.5 h-3.5 text-[#0F6E63] shrink-0" />
          </button>
          <div className="flex items-center gap-1.5 shrink-0">
            {canAccessQuickAdmin && (
              <button
                type="button"
                onClick={() => setMode('admin')}
                className="px-2.5 h-8 rounded-lg bg-[#E3F3F0] text-[#0F6E63] text-xs font-semibold whitespace-nowrap"
              >
                授权管理
              </button>
            )}
            {unifiedAppMode && hasAppLock && onLockAppLocally && (
              <button
                type="button"
                onClick={onLockAppLocally}
                className="px-2.5 h-8 rounded-lg bg-[#E3F3F0] text-[#0F6E63] text-xs font-semibold inline-flex items-center gap-1 whitespace-nowrap"
                title="锁定应用"
              >
                <Lock className="w-3.5 h-3.5" />
                锁屏
              </button>
            )}
            {!unifiedAppMode && (onToggleMemoryOnlyChat || onChangeLocalAutoCleanMinutes || onClearAllLocalHistory) && (
              <button
                type="button"
                onClick={() => {
                  setHistoryPolicyNotice(null);
                  setConfirmClearLocalAll(false);
                  setShowHistorySettingsModal(true);
                }}
                className="p-1.5 rounded-lg text-[#5D6660] hover:text-[#0F6E63]"
                title="聊天记录与隐私设置"
              >
                <SlidersHorizontal className="w-4 h-4" />
              </button>
            )}
            <button
              type="button"
              onClick={onLogoutCurrentAccount}
              className="p-1.5 rounded-lg text-[#5D6660] hover:text-[#B91C1C]"
              title="退出当前登录"
            >
              <LogOut className="w-4 h-4" />
            </button>
          </div>
        </div>

        {/* Failover / P2P Notice Strip */}
        {(p2pOnlyActive || standbyFailoverActive || isUsingBackupDomain || simulatedPrimaryDown) && (
          <div
            className={`border-b px-4 py-2 flex flex-wrap items-center justify-between gap-2 text-xs ${
              p2pOnlyActive
                ? 'bg-[#ECFEFF] border-[#A5F3FC] text-[#155E75]'
                : 'bg-[#FFFBEB] border-[#FDE68A] text-[#92400E]'
            }`}
          >
            <div className="flex items-center gap-1.5 min-w-0">
              <AlertTriangle className="w-3.5 h-3.5 shrink-0" />
              <span className="truncate">
                {p2pOnlyActive
                  ? `主备管理端均离线 · 已切换 tsnet 成员无中心 P2P 加密转发（待回传 ${p2pOutboxCount} 条，iPhone 网页端需等隧道恢复）`
                  : standbyFailoverActive
                    ? `家中主端离线 · 备用管理端已启动接管隧道（临时存 ${standbyBufferedCount} 条，主端上线后自动迁移并清零备用缓存）`
                    : isUsingBackupDomain
                      ? `已自动启用兜底备用域名：${resolvedActiveDomain}`
                      : effectiveShowDomainsTab
                        ? '主域名当前模拟失联，可在「域名与我」中探测并切换可用备用域名'
                        : '主域名当前不可达，客户端已在后台自动探测并切换备用线路'}
              </span>
            </div>
            {effectiveShowDomainsTab && (
              <button
                type="button"
                onClick={() => setMemberTab('domains')}
                className="font-semibold text-[#0F6E63] hover:underline whitespace-nowrap shrink-0"
              >
                查看兜底列表
              </button>
            )}
          </div>
        )}

        {/* TAB 1: Encrypted Chat */}
        {effectiveMemberTab === 'chat' && (
          <div className="flex-1 p-3 sm:p-5 flex flex-col">
            <div className="max-w-4xl w-full mx-auto bg-white rounded-2xl border border-[#E1E5E0] overflow-hidden flex flex-col flex-1 min-h-[540px] max-h-[calc(100vh-8.5rem)]">
              {/* Channel & DM Strip */}
              <div className="bg-white border-b border-[#E1E5E0] px-4 py-2.5 flex items-center justify-between gap-2 shrink-0">
                <div className="flex-1 min-w-0 flex items-center gap-1.5 overflow-x-auto">
                  {(rooms.length > 0
                    ? rooms
                    : [
                        {
                          id: 'channel-family',
                          name: '家庭',
                          description: '家庭日常沟通交流，默认全体成员可见',
                          createdAt: 1,
                          visibleToAll: true,
                          channelKey: 'family',
                          aiEnabled: false,
                        },
                      ]
                  ).map((room) => {
                    const selected = room.id === activeRoom?.id;
                    const isDm = room.id.startsWith('dm:');
                    return (
                      <button
                        key={room.id}
                        type="button"
                        onClick={() => {
                          setSelectedRoomId(room.id);
                          setManualMentionOpen(false);
                        }}
                        className={`px-3.5 py-1.5 rounded-xl text-xs font-semibold whitespace-nowrap shrink-0 inline-flex items-center gap-1.5 transition-colors ${
                          selected
                            ? 'bg-[#0F6E63] text-white'
                            : 'bg-[#F0F2EE] text-[#111827] hover:bg-[#E5E8E3]'
                        }`}
                      >
                        {room.isPrivate && <Lock className="w-3 h-3 shrink-0" />}
                        <span>{room.name}</span>
                        {isDm && (
                          <span className={`text-[10px] font-bold ${selected ? 'text-[#A7F3D0]' : 'text-[#0F6E63]'}`}>
                            私聊
                          </span>
                        )}
                        {room.aiEnabled && (
                          <span className={`text-[10px] font-bold ${selected ? 'text-[#A7F3D0]' : 'text-[#0F6E63]'}`}>
                            AI
                          </span>
                        )}
                      </button>
                    );
                  })}
                </div>
              </div>

              {/* Online Members + @Me Jump */}
              <div className="bg-[#FAFBF9] border-b border-[#E1E5E0] px-4 py-1.5 flex items-center justify-between gap-2 text-xs text-[#5D6660] shrink-0">
                <span className="truncate">
                  {p2pOnlyActive
                    ? '当前模式：tsnet 成员无中心 P2P 直连转发'
                    : onlineNames
                      ? `当前在线：${onlineNames}`
                      : '暂无其他成员在线'}
                </span>
                <div className="flex items-center gap-2 shrink-0">
                  {p2pOnlyActive && onSimulateIncomingP2pMessage && activeRoom && (
                    <button
                      type="button"
                      onClick={() => onSimulateIncomingP2pMessage(activeRoom.id)}
                      className="text-[11px] font-bold text-[#155E75] bg-[#CFFAFE] hover:bg-[#A5F3FC] px-2 py-0.5 rounded-lg shrink-0 transition-colors"
                    >
                      模拟收到成员 P2P 消息
                    </button>
                  )}
                  {mentionedRoomMessages.length > 0 ? (
                    <button
                      type="button"
                      onClick={() => {
                        const latestMention = mentionedRoomMessages[mentionedRoomMessages.length - 1];
                        messageRefs.current[latestMention.id]?.scrollIntoView({
                          behavior: 'smooth',
                          block: 'center',
                        });
                      }}
                      className="text-[11px] font-bold text-[#0F6E63] bg-[#E3F3F0] border border-[#A7F3D0] hover:bg-[#D1FAE5] px-2 py-0.5 rounded-lg shrink-0 transition-colors"
                    >
                      有人@你 ({mentionedRoomMessages.length})
                    </button>
                  ) : (
                    <span className="text-[11px] font-mono shrink-0">
                      {p2pOnlyActive ? 'p2p-mesh:3000' : resolvedActiveDomain.replace(/^https?:\/\//i, '')}
                    </span>
                  )}
                </div>
              </div>

              {/* Security & Tiered Storage Guard Bar */}
              {activeRoom && (() => {
                const isPrivateRoom = Boolean(activeRoom.isPrivate);
                const isDmRoom = activeRoom.id.startsWith('dm:');
                const policySuffix = isPrivateRoom
                  ? ''
                  : memoryOnlyChat
                    ? ' · 仅内存(下线即空)'
                    : localAutoCleanMinutes > 0
                      ? ` · ${formatClientRetentionLabel(localAutoCleanMinutes)}自动清理`
                      : '';
                return (
                  <div
                    className={`border-b px-4 py-1.5 flex flex-wrap items-center justify-between gap-2 text-[11px] shrink-0 ${
                      isPrivateRoom
                        ? 'bg-[#FFFBEB] border-[#FDE68A] text-[#92400E]'
                        : 'bg-[#F0F7F5] border-[#D1E7E0] text-[#0F6E63]'
                    }`}
                  >
                    <div className="flex items-center gap-1.5 min-w-0 font-semibold">
                      <ShieldCheck className="w-3.5 h-3.5 shrink-0" />
                      <span className="truncate">
                        {isPrivateRoom
                          ? '防截屏保护 · 私密频道（主管理端加密存储）'
                          : isDmRoom
                            ? `防截屏保护 · 1对1分布式私聊${policySuffix} · 禁止下载`
                            : `防截屏保护 · 分布式自存${policySuffix} · 禁止下载`}
                      </span>
                    </div>
                    <div className="flex items-center gap-1.5 shrink-0">
                      {(onToggleMemoryOnlyChat || onChangeLocalAutoCleanMinutes || onClearAllLocalHistory) && (
                        <button
                          type="button"
                          onClick={() => {
                            setHistoryPolicyNotice(null);
                            setConfirmClearLocalAll(false);
                            setShowHistorySettingsModal(true);
                          }}
                          className="px-2 py-0.5 rounded-md border border-[#E1E5E0] bg-white hover:border-[#0F6E63] text-[#0F6E63] font-semibold inline-flex items-center gap-1 shrink-0 transition-colors"
                        >
                          <SlidersHorizontal className="w-3 h-3" />
                          记录设置
                        </button>
                      )}
                      {!isPrivateRoom && onWipeRoomMessages && (
                        <button
                          type="button"
                          onClick={() => setConfirmWipeRoom(activeRoom)}
                          className="px-2 py-0.5 rounded-md border border-[#FECACA] bg-white hover:bg-[#FEE2E2] text-[#B91C1C] font-semibold inline-flex items-center gap-1 shrink-0 transition-colors"
                        >
                          <Trash2 className="w-3 h-3" />
                          {isDmRoom ? '删除双方记录' : '清理我的记录'}
                        </button>
                      )}
                    </div>
                  </div>
                );
              })()}

              {/* AI Channel Banner */}
              {activeRoom?.aiEnabled && (
                <div className="bg-[#E3F3F0]/70 border-b border-[#A7F3D0] px-4 py-1.5 flex items-center gap-1.5 text-[11px] font-medium text-[#0F6E63] shrink-0">
                  <Sparkles className="w-3.5 h-3.5 shrink-0" />
                  <span className="truncate">{aiHintForRoom(activeRoom)}</span>
                </div>
              )}

              {aiError && (
                <div className="bg-[#FEE2E2] border-b border-[#FECACA] px-4 py-1.5 flex items-center justify-between gap-2 text-xs text-[#B91C1C] shrink-0">
                  <span className="truncate">AI 处理失败：{aiError}</span>
                  {onDismissAiError && (
                    <button type="button" onClick={onDismissAiError} className="p-0.5 hover:bg-[#FECACA] rounded">
                      <X className="w-3.5 h-3.5" />
                    </button>
                  )}
                </div>
              )}

              {/* Message Stream (Anti-copy/select protection in distributed & DM chats) */}
              <div
                onContextMenu={(e) => {
                  if (!activeRoom?.isPrivate) e.preventDefault();
                }}
                onCopy={(e) => {
                  if (!activeRoom?.isPrivate) e.preventDefault();
                }}
                className={`flex-1 overflow-y-auto px-4 sm:px-6 py-5 space-y-4 bg-[#F6F7F5] ${
                  !activeRoom?.isPrivate ? 'select-none' : ''
                }`}
              >
                {roomMessages.length === 0 ? (
                  <div className="h-full flex items-center justify-center">
                    <div className="bg-white rounded-2xl border border-[#E1E5E0] p-5 max-w-sm text-center space-y-1.5">
                      <div className="text-sm font-bold text-[#111827]">{activeRoom?.name ?? '家庭'}</div>
                      <div className="text-xs text-[#5D6660]">
                        {activeRoom?.aiEnabled
                          ? '可上传照片或发送文本内容，AI 将自动识别并回复到当前频道。'
                          : '在下方输入文字、图片或按住右侧“长按录音”按钮，与家人开始加密对话。'}
                      </div>
                    </div>
                  </div>
                ) : (
                  <>
                    {roomMessages.map((msg) => {
                      const isMine = msg.senderId === currentUser?.id;
                      const isAiMessage =
                        !isMine && (msg.senderId === AI_SENDER_ID || msg.senderRole === AI_SENDER_ROLE);
                      const voice = parseVoicePayload(msg.plaintext);
                      const image = parseImagePayload(msg.plaintext);
                      const sharedFile = parseFilePayload(msg.plaintext);
                      const segments = !voice && !image && !sharedFile ? splitMessageIntoSegments(msg.plaintext) : [];
                      const isPlaying = playingMessageId === msg.id;
                      const checkMentionText = image ? image.caption : sharedFile ? sharedFile.caption : msg.plaintext;
                      const isMentioningMe = Boolean(
                        !isMine &&
                          myDisplayName &&
                          containsMemberMention(checkMentionText, myDisplayName, knownMentionNames)
                      );
                      const canMentionSender = !isMine && !isAiMessage && Boolean(msg.senderName.trim());

                      return (
                        <div
                          key={msg.id}
                          ref={(el) => {
                            messageRefs.current[msg.id] = el;
                          }}
                          className={`flex items-end gap-2 ${isMine ? 'justify-end' : 'justify-start'}`}
                        >
                          {!isMine &&
                            (canMentionSender ? (
                              <button
                                type="button"
                                onClick={() => {
                                  setDraft((prev) =>
                                    applyMemberMention(
                                      prev,
                                      msg.senderName,
                                      extractMentionQuery(prev) !== null
                                    )
                                  );
                                  setManualMentionOpen(false);
                                }}
                                title={`点击 @${msg.senderName}`}
                                className="w-8 h-8 rounded-xl text-xs font-bold flex items-center justify-center shrink-0 bg-[#E3F3F0] text-[#0F6E63] hover:bg-[#D1FAE5] transition-colors"
                              >
                                {msg.senderName.slice(0, 1)}
                              </button>
                            ) : (
                              <div className="w-8 h-8 rounded-xl text-xs font-bold flex items-center justify-center shrink-0 bg-[#0F6E63] text-white">
                                <Sparkles className="w-4 h-4" />
                              </div>
                            ))}
                          <div className={`flex flex-col ${isMine ? 'items-end' : 'items-start'} max-w-[82%]`}>
                            <div className="flex items-center gap-1.5 mb-1">
                              <span
                                className={`text-[11px] ${
                                  isAiMessage ? 'text-[#0F6E63] font-medium' : 'text-[#5D6660]'
                                }`}
                              >
                                {msg.senderName}
                                {isAiMessage
                                  ? ' · 自动识别回复'
                                  : msg.senderRole === '管理员'
                                    ? ' · 管理员'
                                    : ''}{' '}
                                · {formatTime(msg.createdAt, hydrated)}
                              </span>
                              {isMentioningMe && (
                                <span className="px-1.5 py-0.5 rounded bg-[#E3F3F0] text-[10px] font-bold text-[#0F6E63]">
                                  有人@你
                                </span>
                              )}
                            </div>

                            {voice ? (
                              <button
                                type="button"
                                onClick={() => toggleVoicePlayback(msg.id, voice.seconds, voice.dataBase64)}
                                className={`px-4 py-2.5 text-sm leading-relaxed inline-flex items-center gap-2 transition-colors ${
                                  isMine
                                    ? 'bg-[#0F6E63] hover:bg-[#0C5A50] text-white rounded-2xl rounded-br-sm'
                                    : 'bg-white text-[#111827] border border-[#E1E5E0] rounded-2xl rounded-bl-sm'
                                }`}
                              >
                                {isPlaying ? (
                                  <Square className="w-4 h-4 shrink-0" />
                                ) : (
                                  <Play className={`w-4 h-4 shrink-0 ${isMine ? 'text-white' : 'text-[#0F6E63]'}`} />
                                )}
                                <span className="font-medium tabular-nums">
                                  {isPlaying ? `正在播放 ${voice.seconds}″` : `语音消息 ${voice.seconds}″`}
                                </span>
                              </button>
                            ) : image ? (
                              <div
                                className={`p-2.5 space-y-2 ${
                                  isMine
                                    ? 'bg-[#0F6E63] text-white rounded-2xl rounded-br-sm'
                                    : isMentioningMe
                                      ? 'bg-white text-[#111827] border-[1.5px] border-[#0F6E63] rounded-2xl rounded-bl-sm'
                                      : 'bg-white text-[#111827] border border-[#E1E5E0] rounded-2xl rounded-bl-sm'
                                }`}
                              >
                                {image.base64Data ? (
                                  // eslint-disable-next-line @next/next/no-img-element
                                  <img
                                    src={`data:${image.mimeType};base64,${image.base64Data}`}
                                    alt="图片消息"
                                    draggable={Boolean(activeRoom?.isPrivate && !activeRoom.id.startsWith('dm:'))}
                                    onClick={() =>
                                      setPreviewImageSrc(`data:${image.mimeType};base64,${image.base64Data}`)
                                    }
                                    className="max-w-[240px] max-h-[220px] rounded-xl object-cover cursor-pointer hover:opacity-95"
                                  />
                                ) : (
                                  <div className="text-xs opacity-75">[图片数据为空]</div>
                                )}
                                {image.caption && (
                                  <div className="text-sm leading-relaxed px-1 whitespace-pre-wrap">
                                    {renderTextWithMentions(
                                      image.caption,
                                      knownMentionNames,
                                      isMine,
                                      myDisplayName
                                    )}
                                  </div>
                                )}
                              </div>
                            ) : sharedFile ? (
                              <div
                                className={`p-3 space-y-2 ${
                                  isMine
                                    ? 'bg-[#0F6E63] text-white rounded-2xl rounded-br-sm'
                                    : isMentioningMe
                                      ? 'bg-white text-[#111827] border-[1.5px] border-[#0F6E63] rounded-2xl rounded-bl-sm'
                                      : 'bg-white text-[#111827] border border-[#E1E5E0] rounded-2xl rounded-bl-sm'
                                }`}
                              >
                                {sharedFile.mimeType.startsWith('video/') && sharedFile.mediaSrc && (
                                  <video
                                    controls
                                    playsInline
                                    preload="metadata"
                                    controlsList={
                                      !activeRoom?.isPrivate || activeRoom.id.startsWith('dm:')
                                        ? 'nodownload'
                                        : undefined
                                    }
                                    src={sharedFile.mediaSrc}
                                    onError={() =>
                                      showTempVoiceHint('当前浏览器暂不支持此视频编码，建议转为 MP4(H.264) 播放')
                                    }
                                    className="max-w-[260px] max-h-[200px] rounded-xl bg-black"
                                  />
                                )}
                                {sharedFile.mimeType.startsWith('audio/') && sharedFile.mediaSrc && (
                                  <audio
                                    controls
                                    controlsList={
                                      !activeRoom?.isPrivate || activeRoom.id.startsWith('dm:')
                                        ? 'nodownload'
                                        : undefined
                                    }
                                    src={sharedFile.mediaSrc}
                                    className="max-w-[240px]"
                                  />
                                )}
                                <div
                                  className={`flex items-center gap-2.5 px-2.5 py-2 rounded-xl ${
                                    isMine ? 'bg-[#0C5A50]' : 'bg-[#F6F7F5] border border-[#E1E5E0]'
                                  }`}
                                >
                                  {sharedFile.mimeType.startsWith('video/') ? (
                                    <Film className={`w-5 h-5 shrink-0 ${isMine ? 'text-white' : 'text-[#0F6E63]'}`} />
                                  ) : sharedFile.mimeType.startsWith('audio/') ? (
                                    <Music className={`w-5 h-5 shrink-0 ${isMine ? 'text-white' : 'text-[#0F6E63]'}`} />
                                  ) : (
                                    <FileText className={`w-5 h-5 shrink-0 ${isMine ? 'text-white' : 'text-[#0F6E63]'}`} />
                                  )}
                                  <div className="min-w-0 flex-1">
                                    <div className="text-xs font-semibold truncate max-w-[180px]">
                                      {sharedFile.fileName}
                                    </div>
                                    <div className={`text-[10px] ${isMine ? 'text-white/75' : 'text-[#5D6660]'}`}>
                                      {formatFileSize(sharedFile.sizeBytes)} · {sharedFile.mimeType}
                                    </div>
                                  </div>
                                  {sharedFile.mediaSrc &&
                                    (activeRoom?.isPrivate && !activeRoom.id.startsWith('dm:') ? (
                                      <a
                                        href={sharedFile.mediaSrc}
                                        download={sharedFile.fileName}
                                        className={`px-2 py-1 rounded-lg text-[11px] font-semibold inline-flex items-center gap-1 shrink-0 ${
                                          isMine
                                            ? 'bg-white text-[#0F6E63] hover:bg-[#E3F3F0]'
                                            : 'bg-[#0F6E63] text-white hover:bg-[#0C5A50]'
                                        }`}
                                      >
                                        <Download className="w-3 h-3" />
                                        保存
                                      </a>
                                    ) : (
                                      <span
                                        className={`px-2 py-1 rounded-lg text-[10px] font-semibold shrink-0 ${
                                          isMine
                                            ? 'bg-white/15 text-white'
                                            : 'bg-[#FEE2E2] text-[#B91C1C]'
                                        }`}
                                      >
                                        禁止下载
                                      </span>
                                    ))}
                                </div>
                                {sharedFile.caption && (
                                  <div className="text-sm leading-relaxed px-1 whitespace-pre-wrap">
                                    {renderTextWithMentions(
                                      sharedFile.caption,
                                      knownMentionNames,
                                      isMine,
                                      myDisplayName
                                    )}
                                  </div>
                                )}
                              </div>
                            ) : (
                              <div
                                className={`px-4 py-2.5 text-sm leading-relaxed space-y-2.5 ${
                                  isMine
                                    ? 'bg-[#0F6E63] text-white rounded-2xl rounded-br-sm'
                                    : isAiMessage
                                      ? 'bg-[#E3F3F0]/60 text-[#111827] border border-[#A7F3D0] rounded-2xl rounded-bl-sm'
                                      : isMentioningMe
                                        ? 'bg-white text-[#111827] border-[1.5px] border-[#0F6E63] rounded-2xl rounded-bl-sm'
                                        : 'bg-white text-[#111827] border border-[#E1E5E0] rounded-2xl rounded-bl-sm'
                                }`}
                              >
                                {segments.map((seg, idx) =>
                                  seg.type === 'text' ? (
                                    <div key={idx} className="whitespace-pre-wrap break-words">
                                      {renderTextWithMentions(
                                        seg.text,
                                        knownMentionNames,
                                        isMine,
                                        myDisplayName
                                      )}
                                    </div>
                                  ) : (
                                    <div
                                      key={idx}
                                      className="overflow-x-auto rounded-xl border border-[#CBD5E1] bg-white text-[#111827]"
                                    >
                                      <table className="min-w-full border-collapse text-xs">
                                        <thead className="bg-[#F1F5F9]">
                                          <tr>
                                            {seg.headers.map((h, hIdx) => (
                                              <th
                                                key={hIdx}
                                                className="border-b border-r last:border-r-0 border-[#E2E8F0] px-3 py-2 text-left font-bold whitespace-nowrap"
                                              >
                                                {h || '-'}
                                              </th>
                                            ))}
                                          </tr>
                                        </thead>
                                        <tbody>
                                          {seg.rows.map((row, rIdx) => (
                                            <tr key={rIdx} className="odd:bg-white even:bg-[#FAFBF9]">
                                              {row.map((cell, cIdx) => (
                                                <td
                                                  key={cIdx}
                                                  className="border-b last:border-b-0 border-r last:border-r-0 border-[#E2E8F0] px-3 py-1.5 whitespace-nowrap"
                                                >
                                                  {cell || '-'}
                                                </td>
                                              ))}
                                            </tr>
                                          ))}
                                        </tbody>
                                      </table>
                                    </div>
                                  )
                                )}
                              </div>
                            )}
                          </div>
                        </div>
                      );
                    })}

                    {aiPendingRoomId === activeRoom?.id && (
                      <div className="flex items-center gap-2 text-xs text-[#0F6E63] pl-10">
                        <Sparkles className="w-3.5 h-3.5" />
                        <span>AI 正在识别内容并整理回复...</span>
                      </div>
                    )}
                  </>
                )}
              </div>

              {voiceHint && (
                <div className="bg-[#111827] text-white text-xs text-center py-1.5 px-3 shrink-0">
                  {voiceHint}
                </div>
              )}

              {mediaCompressStatus && (
                <div className="bg-[#E3F3F0] border-t border-[#A7F3D0] text-[#0F6E63] text-xs font-semibold py-1.5 px-4 shrink-0">
                  {mediaCompressStatus}
                </div>
              )}

              {pendingAttachment && (
                <div className="bg-white border-t border-[#E1E5E0] px-4 py-2 flex items-center gap-3 shrink-0">
                  {pendingAttachment.kind === 'image' ? (
                    // eslint-disable-next-line @next/next/no-img-element
                    <img
                      src={pendingAttachment.previewUrl}
                      alt="待发送图片"
                      className="w-11 h-11 rounded-lg object-cover border border-[#E1E5E0]"
                    />
                  ) : (
                    <div className="w-10 h-10 rounded-lg bg-[#E3F3F0] text-[#0F6E63] flex items-center justify-center shrink-0">
                      {pendingAttachment.kind === 'video' ? (
                        <Film className="w-5 h-5" />
                      ) : pendingAttachment.kind === 'audio' ? (
                        <Music className="w-5 h-5" />
                      ) : (
                        <FileText className="w-5 h-5" />
                      )}
                    </div>
                  )}
                  <div className="flex-1 min-w-0">
                    <div className="text-xs font-semibold text-[#111827] truncate">
                      {pendingAttachment.fileName}
                    </div>
                    <div className="text-[11px] text-[#5D6660] truncate">
                      {formatFileSize(pendingAttachment.sizeBytes)} · 可附带说明后点击发送
                    </div>
                  </div>
                  <button
                    type="button"
                    onClick={() => setPendingAttachment(null)}
                    className="p-1.5 text-[#5D6660] hover:text-[#111827] rounded-lg"
                    title="移除分享文件"
                  >
                    <X className="w-4 h-4" />
                  </button>
                </div>
              )}

              {(mentionQuery !== null || manualMentionOpen) && filteredMentionCandidates.length > 0 && (
                <div className="bg-white border-t border-[#E1E5E0] px-3.5 py-2 space-y-1.5 shrink-0">
                  <div className="flex items-center justify-between">
                    <span className="text-[11px] font-semibold text-[#0F6E63]">选择要 @ 的家庭成员</span>
                    <button
                      type="button"
                      onClick={() => setManualMentionOpen(false)}
                      className="text-[11px] text-[#5D6660] hover:text-[#111827] px-1.5 py-0.5 rounded"
                    >
                      关闭
                    </button>
                  </div>
                  <div className="flex items-center gap-2 overflow-x-auto pb-0.5">
                    {filteredMentionCandidates.map((member) => (
                      <button
                        key={member.id}
                        type="button"
                        onClick={() => {
                          setDraft((prev) =>
                            applyMemberMention(prev, member.displayName, mentionQuery !== null)
                          );
                          setManualMentionOpen(false);
                        }}
                        className="inline-flex items-center gap-1.5 px-2.5 py-1 rounded-xl bg-[#E3F3F0] hover:bg-[#D1FAE5] border border-[#A7F3D0] text-xs font-semibold text-[#0F6E63] whitespace-nowrap shrink-0 transition-colors"
                      >
                        <span className="w-5 h-5 rounded-full bg-[#0F6E63] text-white text-[10px] font-bold flex items-center justify-center">
                          {member.displayName.slice(0, 1)}
                        </span>
                        <span>@{member.displayName}</span>
                      </button>
                    ))}
                  </div>
                </div>
              )}

              <form
                onSubmit={(e) => {
                  e.preventDefault();
                  if (!activeRoom) return;
                  const trimmed = draft.trim();
                  if (!pendingAttachment && !trimmed) return;
                  if (pendingAttachment) {
                    if (pendingAttachment.kind === 'image') {
                      const payload = `${IMAGE_MSG_PREFIX}${pendingAttachment.mimeType};${pendingAttachment.payloadValue}|${trimmed}`;
                      onSendMessage(activeRoom.id, payload, activePassphrase);
                    } else {
                      const safeMime = pendingAttachment.mimeType.replace(/[;|]/g, '_');
                      const safeName = pendingAttachment.fileName.replace(/[;|]/g, '_');
                      const payload = `${FILE_MSG_PREFIX}${safeMime};${pendingAttachment.sizeBytes};${safeName};${pendingAttachment.payloadValue}|${trimmed}`;
                      onSendMessage(activeRoom.id, payload, activePassphrase);
                    }
                    setPendingAttachment(null);
                  } else {
                    onSendMessage(activeRoom.id, trimmed, activePassphrase);
                  }
                  setDraft('');
                  setManualMentionOpen(false);
                }}
                className="bg-white border-t border-[#E1E5E0] px-3.5 py-2.5 flex items-center gap-2 shrink-0"
              >
                <input
                  ref={mediaInputRef}
                  type="file"
                  accept="image/*,video/*,audio/*,*/*"
                  className="hidden"
                  onChange={async (e) => {
                    const file = e.target.files?.[0];
                    e.target.value = '';
                    if (!file) return;
                    const inferredMime = inferWebMimeType(file.name, file.type);
                    try {
                      if (inferredMime.startsWith('image/')) {
                        setMediaCompressStatus('正在压缩图片...');
                        const compressed = await compressImageToJpegBase64(file);
                        setPendingAttachment({
                          kind: 'image',
                          mimeType: compressed.mimeType,
                          fileName: file.name || 'image.jpg',
                          sizeBytes: file.size,
                          payloadValue: compressed.base64,
                          previewUrl: `data:${compressed.mimeType};base64,${compressed.base64}`,
                        });
                      } else if (inferredMime.startsWith('video/')) {
                        setMediaCompressStatus('正在检查并压缩视频...');
                        const comp = await compressVideoForPreview(file, setMediaCompressStatus);
                        if (comp.blob.size > 64 * 1024 * 1024) {
                          showTempVoiceHint('视频压缩后仍超过 64MB 预览上限，请裁剪后发送');
                          return;
                        }
                        if (comp.blob.size <= 3 * 1024 * 1024) {
                          const raw = await readFileAsBase64(
                            comp.blob instanceof File
                              ? comp.blob
                              : new File([comp.blob], comp.fileName, { type: comp.mimeType })
                          );
                          setPendingAttachment({
                            kind: 'video',
                            mimeType: comp.mimeType,
                            fileName: comp.fileName,
                            sizeBytes: comp.blob.size,
                            payloadValue: raw.base64,
                            previewUrl: `data:${comp.mimeType};base64,${raw.base64}`,
                          });
                        } else {
                          const objUrl = URL.createObjectURL(comp.blob);
                          setPendingAttachment({
                            kind: 'video',
                            mimeType: comp.mimeType,
                            fileName: comp.fileName,
                            sizeBytes: comp.blob.size,
                            payloadValue: objUrl,
                            previewUrl: objUrl,
                          });
                        }
                        if (comp.compressed) {
                          showTempVoiceHint(`视频已压缩至 ${formatFileSize(comp.blob.size)}，可点击发送`);
                        }
                      } else {
                        if (file.size > 64 * 1024 * 1024) {
                          showTempVoiceHint('浏览器预览单文件上限 64MB');
                          return;
                        }
                        if (file.size <= 3 * 1024 * 1024) {
                          const raw = await readFileAsBase64(file);
                          const kind: 'audio' | 'file' = raw.mimeType.startsWith('audio/') ? 'audio' : 'file';
                          setPendingAttachment({
                            kind,
                            mimeType: raw.mimeType,
                            fileName: raw.fileName,
                            sizeBytes: raw.sizeBytes,
                            payloadValue: raw.base64,
                            previewUrl: `data:${raw.mimeType};base64,${raw.base64}`,
                          });
                        } else {
                          const kind: 'audio' | 'file' = inferredMime.startsWith('audio/') ? 'audio' : 'file';
                          const objUrl = URL.createObjectURL(file);
                          setPendingAttachment({
                            kind,
                            mimeType: inferredMime,
                            fileName: file.name || 'shared_file',
                            sizeBytes: file.size,
                            payloadValue: objUrl,
                            previewUrl: objUrl,
                          });
                        }
                      }
                    } catch {
                      showTempVoiceHint('读取分享文件失败，请重试');
                    } finally {
                      setMediaCompressStatus(null);
                    }
                  }}
                />
                <button
                  type="button"
                  onClick={() => mediaInputRef.current?.click()}
                  className="w-10 h-10 rounded-full border border-[#E1E5E0] bg-[#FAFBF9] hover:bg-[#E3F3F0] hover:border-[#0F6E63] text-[#111827] hover:text-[#0F6E63] flex items-center justify-center shrink-0 transition-colors"
                  title="分享媒体或文件"
                  aria-label="分享媒体或文件"
                >
                  <Share2 className="w-4 h-4" />
                </button>
                {mentionableMembers.length > 0 && (
                  <button
                    type="button"
                    onClick={() => setManualMentionOpen((prev) => !prev)}
                    className={`w-10 h-10 rounded-full border flex items-center justify-center shrink-0 transition-colors ${
                      manualMentionOpen || mentionQuery !== null
                        ? 'bg-[#E3F3F0] border-[#0F6E63] text-[#0F6E63]'
                        : 'border-[#E1E5E0] bg-[#FAFBF9] hover:bg-[#E3F3F0] hover:border-[#0F6E63] text-[#111827] hover:text-[#0F6E63]'
                    }`}
                    title="@提醒家庭成员"
                    aria-label="@提醒家庭成员"
                  >
                    <AtSign className="w-4 h-4" />
                  </button>
                )}
                <input
                  type="text"
                  value={draft}
                  onChange={(e) => {
                    const nextVal = e.target.value;
                    setDraft(nextVal);
                    if (extractMentionQuery(nextVal) === null && manualMentionOpen && !nextVal.endsWith('@')) {
                      setManualMentionOpen(false);
                    }
                  }}
                  placeholder={
                    pendingAttachment
                      ? '添加说明（可选，支持 @成员）...'
                      : activeRoom?.aiEnabled
                        ? '输入内容、@成员或分享文件（AI 自动回复）...'
                        : '输入消息、分享媒体或 @成员...'
                  }
                  className="flex-1 min-w-0 h-11 px-4 rounded-full border border-[#E1E5E0] bg-[#FAFBF9] text-sm text-[#111827] focus:outline-none focus:border-[#0F6E63]"
                />
                {draft.trim() || pendingAttachment ? (
                  <button
                    type="submit"
                    className="min-w-[100px] h-11 px-4 rounded-full bg-[#0F6E63] hover:bg-[#0C5A50] text-white text-xs font-semibold inline-flex items-center justify-center gap-1.5 transition-colors shrink-0 whitespace-nowrap"
                  >
                    <Send className="w-4 h-4" />
                    发送
                  </button>
                ) : (
                  <button
                    type="button"
                    onPointerDown={handleVoicePointerDown}
                    onPointerMove={handleVoicePointerMove}
                    onPointerUp={finishVoiceRecording}
                    onPointerCancel={finishVoiceRecording}
                    className={`min-w-[116px] h-11 px-4 rounded-full text-xs font-semibold inline-flex items-center justify-center gap-1.5 transition-colors shrink-0 select-none touch-none whitespace-nowrap ${
                      isRecording && cancelVoicePending
                        ? 'bg-[#B45309] text-white'
                        : isRecording
                          ? 'bg-[#DC2626] text-white'
                          : 'bg-[#0F6E63] hover:bg-[#0C5A50] text-white'
                    }`}
                  >
                    <Mic className="w-4 h-4" />
                    {isRecording && cancelVoicePending
                      ? '松开取消'
                      : isRecording
                        ? `松开发送 ${recordingSeconds}″`
                        : '长按录音'}
                  </button>
                )}
              </form>
            </div>
          </div>
        )}

        {/* TAB 2: Contacts & Invite-Only Multi-Party Video */}
        {effectiveMemberTab === 'contacts' && (
          <div className="flex-1 p-4 sm:p-6">
            <div className="max-w-4xl mx-auto space-y-4">
              {inVideoRoom ? (
                <div className="bg-white rounded-2xl border border-[#E1E5E0] p-5 space-y-4">
                  <div className="flex flex-wrap items-center justify-between gap-3">
                    <div>
                      <h2 className="text-lg font-bold text-[#111827]">家庭多人视频聊天室</h2>
                      <p className="text-xs text-[#5D6660] mt-0.5">
                        在线 {videoParticipants.length} 人 · {formatDurationClock(videoDurationSeconds)}
                        {videoRoomHostName ? ` · 发起人：${videoRoomHostName}` : ''}
                      </p>
                    </div>
                    <div className="flex flex-wrap items-center gap-2 shrink-0">
                      <button
                        type="button"
                        onClick={() => {
                          setInviteModalSearch('');
                          setInviteModalSelection([]);
                          setShowInviteModal(true);
                        }}
                        className="h-9 px-3 rounded-xl bg-[#E3F3F0] hover:bg-[#D1FAE5] text-xs font-semibold text-[#0F6E63] inline-flex items-center gap-1.5 whitespace-nowrap"
                      >
                        <UserPlus className="w-3.5 h-3.5" />
                        邀请联系人
                      </button>
                      <button
                        type="button"
                        onClick={() => triggerCopy('safari-video-url', `${safariWebUrl}/`)}
                        className="h-9 px-3 rounded-xl border border-[#E1E5E0] bg-[#FAFBF9] hover:border-[#0F6E63] text-xs font-semibold text-[#111827] inline-flex items-center gap-1.5 whitespace-nowrap"
                      >
                        {copiedKey === 'safari-video-url' ? (
                          <Check className="w-3.5 h-3.5 text-[#0F6E63]" />
                        ) : (
                          <Copy className="w-3.5 h-3.5 text-[#0F6E63]" />
                        )}
                        {copiedKey === 'safari-video-url' ? '已复制 Safari 网址' : '复制 Safari 网址'}
                      </button>
                    </div>
                  </div>

                  {/* Multi-Party Video Grid Stage */}
                  <div className="rounded-2xl bg-[#0F172A] p-4 space-y-4 text-white">
                    <div className="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-3 gap-3">
                      {videoParticipants.map((p) => {
                        const showLocalCam = Boolean(p.isLocal && inVideoRoom && !p.camOff && localPreviewActive);
                        return (
                          <div
                            key={p.id}
                            className="relative aspect-[4/3] rounded-xl bg-[#1E293B] border border-[#334155] overflow-hidden flex flex-col items-center justify-center p-4"
                          >
                            {showLocalCam ? (
                              <video
                                ref={localVideoRef}
                                autoPlay
                                playsInline
                                muted
                                className="absolute inset-0 w-full h-full object-cover"
                              />
                            ) : !p.camOff && !p.isLocal ? (
                              <LiveRemoteVideoCanvas
                                peerId={p.id}
                                displayName={p.displayName}
                                roleLabel={p.roleLabel}
                                compact={true}
                                getSelfInstanceId={() => previewInstanceIdRef.current}
                              />
                            ) : (
                              <div className="flex flex-col items-center gap-2">
                                <div className="w-14 h-14 rounded-2xl bg-[#0F6E63] text-white text-lg font-bold flex items-center justify-center">
                                  {p.displayName.slice(0, 1)}
                                </div>
                                <span className="text-[11px] text-[#94A3B8]">
                                  {p.camOff ? '摄像头已关闭' : '语音/画面已就绪'}
                                </span>
                              </div>
                            )}

                            <div className="absolute bottom-2.5 left-2.5 right-2.5 flex items-center justify-between gap-2 bg-[#0F172A]/85 backdrop-blur-sm rounded-lg px-2.5 py-1.5 text-xs">
                              <div className="min-w-0 truncate">
                                <span className="font-semibold text-white">
                                  {p.displayName}
                                  {p.isLocal ? ' (我)' : ''}
                                </span>
                                <span className="text-[10px] text-[#94A3B8] ml-1.5">{p.roleLabel}</span>
                              </div>
                              <div className="flex items-center gap-1.5 shrink-0">
                                {p.micMuted ? (
                                  <MicOff className="w-3.5 h-3.5 text-[#FCA5A5]" />
                                ) : (
                                  <Mic className="w-3.5 h-3.5 text-[#5EEAD4]" />
                                )}
                                {p.camOff ? (
                                  <VideoOff className="w-3.5 h-3.5 text-[#FCA5A5]" />
                                ) : (
                                  <Video className="w-3.5 h-3.5 text-[#5EEAD4]" />
                                )}
                              </div>
                            </div>
                          </div>
                        );
                      })}
                    </div>

                    {localCameraError && inVideoRoom && !myVideoCamOff && (
                      <div className="text-[11px] text-[#CBD5E1] text-center">{localCameraError}</div>
                    )}

                    {/* Call Controls Bar */}
                    <div className="flex flex-wrap items-center justify-center gap-2.5 pt-1">
                      <button
                        type="button"
                        onClick={onToggleVideoMic}
                        className={`h-10 px-4 rounded-xl text-xs font-semibold inline-flex items-center gap-1.5 whitespace-nowrap transition-colors ${
                          myVideoMicMuted
                            ? 'bg-[#334155] text-[#FCA5A5]'
                            : 'bg-[#1E293B] border border-[#334155] text-white hover:border-[#5EEAD4]'
                        }`}
                      >
                        {myVideoMicMuted ? <MicOff className="w-4 h-4" /> : <Mic className="w-4 h-4" />}
                        {myVideoMicMuted ? '已静音' : '麦克风开启'}
                      </button>

                      <button
                        type="button"
                        onClick={onToggleVideoCam}
                        className={`h-10 px-4 rounded-xl text-xs font-semibold inline-flex items-center gap-1.5 whitespace-nowrap transition-colors ${
                          myVideoCamOff
                            ? 'bg-[#334155] text-[#FCA5A5]'
                            : 'bg-[#1E293B] border border-[#334155] text-white hover:border-[#5EEAD4]'
                        }`}
                      >
                        {myVideoCamOff ? <VideoOff className="w-4 h-4" /> : <Video className="w-4 h-4" />}
                        {myVideoCamOff ? '摄像头关闭' : '摄像头开启'}
                      </button>

                      {onToggleSimulatedRemoteParticipant && (
                        <button
                          type="button"
                          onClick={onToggleSimulatedRemoteParticipant}
                          className="h-10 px-4 rounded-xl bg-[#1E293B] border border-[#334155] hover:border-[#5EEAD4] text-xs font-semibold text-white inline-flex items-center gap-1.5 whitespace-nowrap transition-colors"
                        >
                          <Users className="w-4 h-4 text-[#5EEAD4]" />
                          增减在线家人模拟
                        </button>
                      )}

                      <button
                        type="button"
                        onClick={onLeaveVideoRoom}
                        className="h-10 px-4 rounded-xl bg-[#DC2626] hover:bg-[#B91C1C] text-white text-xs font-semibold inline-flex items-center gap-1.5 whitespace-nowrap transition-colors"
                      >
                        <PhoneOff className="w-4 h-4" />
                        挂断离开
                      </button>
                    </div>
                  </div>
                </div>
              ) : (
                (() => {
                  const allContacts = members.filter(
                    (m) => m.id !== currentUser?.id && m.id !== AI_SENDER_ID
                  );
                  const queryLower = contactSearchQuery.trim().toLowerCase();
                  const filteredContacts = queryLower
                    ? allContacts.filter(
                        (m) =>
                          m.displayName.toLowerCase().includes(queryLower) ||
                          m.roleLabel.toLowerCase().includes(queryLower) ||
                          (m.phone ?? '').toLowerCase().includes(queryLower)
                      )
                    : allContacts;
                  const canJoinActiveRoom =
                    invitedVideoMemberIds.length === 0 ||
                    Boolean(currentUser?.id && invitedVideoMemberIds.includes(currentUser.id));

                  return (
                    <>
                      {/* Top Multi-Party Video Launcher Card */}
                      <div className="bg-white rounded-2xl border border-[#E1E5E0] p-4 sm:p-5 space-y-3">
                        <div className="flex flex-wrap items-center justify-between gap-3">
                          <div className="min-w-0">
                            <h2 className="text-base font-bold text-[#111827]">联系人与视频通话</h2>
                            <p className="text-xs text-[#5D6660] mt-0.5">
                              {selectingForGroupVideo
                                ? '请在下方勾选要邀请加入本次多人视频的家人联系人'
                                : '可搜索全部家庭成员发起一对一音视频，或点击右侧先选人再发起多人视频'}
                            </p>
                          </div>
                          {!selectingForGroupVideo && (
                            <button
                              type="button"
                              onClick={() => {
                                setSelectingForGroupVideo(true);
                                setSelectedGroupMemberIds([]);
                              }}
                              className="h-10 px-4 rounded-xl bg-[#0F6E63] hover:bg-[#0C5A50] text-white text-xs font-semibold inline-flex items-center gap-1.5 whitespace-nowrap shrink-0 transition-colors"
                            >
                              <Video className="w-4 h-4" />
                              多人视频
                            </button>
                          )}
                        </div>

                        {selectingForGroupVideo && (
                          <div className="flex flex-wrap items-center justify-between gap-2 pt-2 border-t border-[#E1E5E0]">
                            <span className="text-xs font-semibold text-[#0F6E63]">
                              已选择 {selectedGroupMemberIds.length} 位联系人
                            </span>
                            <div className="flex flex-wrap items-center gap-2">
                              <button
                                type="button"
                                onClick={() => {
                                  const visibleIds = filteredContacts.map((m) => m.id);
                                  const allChecked =
                                    visibleIds.length > 0 &&
                                    visibleIds.every((id) => selectedGroupMemberIds.includes(id));
                                  setSelectedGroupMemberIds(allChecked ? [] : visibleIds);
                                }}
                                className="h-8 px-3 rounded-lg border border-[#E1E5E0] bg-[#FAFBF9] text-xs font-semibold text-[#111827] hover:border-[#0F6E63]"
                              >
                                {filteredContacts.length > 0 &&
                                filteredContacts.every((m) => selectedGroupMemberIds.includes(m.id))
                                  ? '取消全选'
                                  : '全选当前'}
                              </button>
                              <button
                                type="button"
                                onClick={() => {
                                  setSelectingForGroupVideo(false);
                                  setSelectedGroupMemberIds([]);
                                }}
                                className="h-8 px-3 rounded-lg border border-[#E1E5E0] bg-white text-xs font-semibold text-[#5D6660] hover:text-[#111827]"
                              >
                                取消
                              </button>
                              <button
                                type="button"
                                disabled={selectedGroupMemberIds.length === 0}
                                onClick={() => {
                                  onJoinVideoRoom(selectedGroupMemberIds);
                                  setSelectingForGroupVideo(false);
                                  setSelectedGroupMemberIds([]);
                                }}
                                className="h-8 px-4 rounded-lg bg-[#0F6E63] hover:bg-[#0C5A50] disabled:opacity-45 text-white text-xs font-semibold inline-flex items-center gap-1.5 whitespace-nowrap"
                              >
                                <Video className="w-3.5 h-3.5" />
                                开始视频 ({selectedGroupMemberIds.length})
                              </button>
                            </div>
                          </div>
                        )}
                      </div>

                      {/* Active Invitation Banner (when an invite-only multi-party room has online members) */}
                      {videoParticipants.length > 0 && (
                        <div className="bg-[#E3F3F0] rounded-2xl border border-[#A7F3D0] px-4 py-3 flex flex-wrap items-center justify-between gap-3">
                          <div className="min-w-0">
                            <div className="text-xs font-bold text-[#0F6E63]">
                              {canJoinActiveRoom
                                ? `正在进行多人视频（${videoParticipants.length} 人在线）`
                                : `当前有其他成员正在进行私密多人视频（需受邀才可加入）`}
                            </div>
                            <div className="text-[11px] text-[#0F6E63]/80 mt-0.5 truncate">
                              参与者：{videoParticipants.map((p) => p.displayName).join('、')}
                              {videoRoomHostName ? ` · 发起人：${videoRoomHostName}` : ''}
                            </div>
                          </div>
                          {canJoinActiveRoom ? (
                            <button
                              type="button"
                              onClick={() => onJoinVideoRoom()}
                              className="h-9 px-4 rounded-xl bg-[#0F6E63] hover:bg-[#0C5A50] text-white text-xs font-semibold inline-flex items-center gap-1.5 whitespace-nowrap shrink-0"
                            >
                              <Phone className="w-3.5 h-3.5" />
                              加入通话
                            </button>
                          ) : (
                            <span className="inline-flex items-center gap-1 text-[11px] font-semibold text-[#0F6E63]">
                              <Lock className="w-3.5 h-3.5" />
                              仅限受邀人加入
                            </span>
                          )}
                        </div>
                      )}

                      {/* Search Contacts + Full List */}
                      <div className="bg-white rounded-2xl border border-[#E1E5E0] p-4 sm:p-5 space-y-3">
                        <div className="relative">
                          <Search className="w-4 h-4 text-[#5D6660] absolute left-3.5 top-1/2 -translate-y-1/2" />
                          <input
                            type="text"
                            value={contactSearchQuery}
                            onChange={(e) => setContactSearchQuery(e.target.value)}
                            placeholder="搜索联系人姓名、角色或手机号..."
                            className="w-full h-10 pl-10 pr-9 rounded-xl border border-[#E1E5E0] bg-[#FAFBF9] text-xs text-[#111827] focus:outline-none focus:border-[#0F6E63]"
                          />
                          {contactSearchQuery && (
                            <button
                              type="button"
                              onClick={() => setContactSearchQuery('')}
                              className="absolute right-2.5 top-1/2 -translate-y-1/2 p-1 text-[#5D6660] hover:text-[#111827]"
                              aria-label="清空搜索"
                            >
                              <X className="w-3.5 h-3.5" />
                            </button>
                          )}
                        </div>

                        <div className="text-[11px] font-semibold text-[#5D6660] flex items-center justify-between">
                          <span>全部家庭联系人 ({filteredContacts.length})</span>
                          <span>在线 {filteredContacts.filter((m) => m.online).length} 人</span>
                        </div>

                        {filteredContacts.length === 0 ? (
                          <div className="py-10 text-center text-xs text-[#5D6660]">
                            {contactSearchQuery.trim()
                              ? `未找到匹配「${contactSearchQuery.trim()}」的联系人`
                              : '暂无其他家庭联系人'}
                          </div>
                        ) : (
                          <div className="divide-y divide-[#E1E5E0] border border-[#E1E5E0] rounded-xl bg-[#FAFBF9] overflow-hidden">
                            {filteredContacts.map((member) => {
                              const isChecked = selectedGroupMemberIds.includes(member.id);
                              const toggleMember = () => {
                                setSelectedGroupMemberIds((prev) =>
                                  prev.includes(member.id)
                                    ? prev.filter((id) => id !== member.id)
                                    : [...prev, member.id]
                                );
                              };
                              return (
                                <div
                                  key={member.id}
                                  onClick={selectingForGroupVideo ? toggleMember : undefined}
                                  className={`px-3.5 py-3 flex items-center justify-between gap-3 transition-colors ${
                                    selectingForGroupVideo
                                      ? isChecked
                                        ? 'bg-[#E3F3F0]/70 cursor-pointer'
                                        : 'hover:bg-white cursor-pointer'
                                      : 'hover:bg-white'
                                  }`}
                                >
                                  <div className="flex items-center gap-3 min-w-0 flex-1">
                                    {selectingForGroupVideo && (
                                      <input
                                        type="checkbox"
                                        checked={isChecked}
                                        onChange={toggleMember}
                                        onClick={(e) => e.stopPropagation()}
                                        className="w-4 h-4 accent-[#0F6E63] rounded shrink-0"
                                      />
                                    )}
                                    <div className="relative shrink-0">
                                      <div className="w-10 h-10 rounded-xl bg-[#0F6E63] text-white text-sm font-bold flex items-center justify-center">
                                        {member.displayName.slice(0, 1)}
                                      </div>
                                      <span
                                        className={`w-2.5 h-2.5 rounded-full border-2 border-white absolute -bottom-0.5 -right-0.5 ${
                                          member.online ? 'bg-[#10B981]' : 'bg-[#94A3B8]'
                                        }`}
                                      />
                                    </div>
                                    <div className="min-w-0 flex-1">
                                      <div className="flex items-center gap-1.5">
                                        <span className="text-sm font-bold text-[#111827] truncate">
                                          {member.displayName}
                                        </span>
                                        <span className="text-[11px] text-[#5D6660] shrink-0">
                                          · {member.roleLabel}
                                        </span>
                                      </div>
                                      <div className="text-[11px] text-[#5D6660] font-mono truncate">
                                        {member.phone || (member.online ? '在线' : '离线')}
                                        {member.phone ? (member.online ? ' · 在线' : ' · 离线') : ''}
                                      </div>
                                    </div>
                                  </div>

                                  {!selectingForGroupVideo && (
                                    <div className="flex items-center gap-1.5 shrink-0">
                                      {onOpenDirectRoom && (
                                        <button
                                          type="button"
                                          onClick={() => {
                                            const res = onOpenDirectRoom(member.id);
                                            if (res.ok) {
                                              setSelectedRoomId(res.roomId);
                                              setMemberTab('chat');
                                            }
                                          }}
                                          className="h-8 px-2.5 rounded-lg border border-[#E1E5E0] bg-white hover:border-[#0F6E63] text-[#0F6E63] text-xs font-semibold inline-flex items-center gap-1 whitespace-nowrap"
                                          title={`向 ${member.displayName} 发起 1 对 1 分布式私聊`}
                                        >
                                          <MessageSquare className="w-3.5 h-3.5" />
                                          私聊
                                        </button>
                                      )}
                                      <button
                                        type="button"
                                        onClick={() =>
                                          setActiveOneToOneCall({
                                            peer: member,
                                            mediaType: 'audio',
                                            micMuted: false,
                                            camOff: true,
                                            durationSeconds: 0,
                                          })
                                        }
                                        className="h-8 px-2.5 rounded-lg border border-[#E1E5E0] bg-white hover:border-[#0F6E63] text-[#0F6E63] text-xs font-semibold inline-flex items-center gap-1 whitespace-nowrap"
                                        title={`向 ${member.displayName} 发起语音通话`}
                                      >
                                        <Phone className="w-3.5 h-3.5" />
                                        语音
                                      </button>
                                      <button
                                        type="button"
                                        onClick={() =>
                                          setActiveOneToOneCall({
                                            peer: member,
                                            mediaType: 'video',
                                            micMuted: false,
                                            camOff: false,
                                            durationSeconds: 0,
                                          })
                                        }
                                        className="h-8 px-2.5 rounded-lg bg-[#0F6E63] hover:bg-[#0C5A50] text-white text-xs font-semibold inline-flex items-center gap-1 whitespace-nowrap"
                                        title={`向 ${member.displayName} 发起视频通话`}
                                      >
                                        <Video className="w-3.5 h-3.5" />
                                        视频
                                      </button>
                                    </div>
                                  )}
                                </div>
                              );
                            })}
                          </div>
                        )}
                      </div>
                    </>
                  );
                })()
              )}
            </div>
          </div>
        )}

        {/* TAB 3: Personal Multimodal AI Studio */}
        {effectiveMemberTab === 'ai' && (
          <div className="flex-1 p-4 sm:p-6">
            <div className="max-w-4xl mx-auto bg-white rounded-2xl border border-[#E1E5E0] p-5 space-y-4">
              <div className="flex flex-wrap items-center justify-between gap-3">
                <div>
                  <h2 className="text-base font-bold text-[#111827]">个人多模态 AI 工坊（本机私密运行）</h2>
                  <p className="text-xs text-[#5D6660] mt-0.5">
                    模型下载后仅归当前手机个人调用，不上传公网；支持对话问答、海报生成与音频合成。
                  </p>
                </div>
                <div className="inline-flex p-1 rounded-xl bg-[#F6F7F5] border border-[#E1E5E0]">
                  {(
                    [
                      { id: 'chat', label: '对话', icon: Sparkles },
                      { id: 'image', label: '文生图', icon: Film },
                      { id: 'music', label: 'AI 音乐', icon: Music },
                      { id: 'models', label: '模型中心', icon: Cpu },
                    ] as const
                  ).map((t) => {
                    const Icon = t.icon;
                    return (
                      <button
                        key={t.id}
                        type="button"
                        onClick={() => setPersonalAiTab(t.id)}
                        className={`px-3 py-1.5 rounded-lg text-xs font-semibold inline-flex items-center gap-1.5 whitespace-nowrap transition-colors ${
                          personalAiTab === t.id ? 'bg-[#0F6E63] text-white' : 'text-[#5D6660] hover:text-[#111827]'
                        }`}
                      >
                        <Icon className="w-3.5 h-3.5" />
                        {t.label}
                      </button>
                    );
                  })}
                </div>
              </div>

              {personalAiTab === 'chat' && (
                <div className="space-y-3">
                  <div className="flex items-center justify-between text-xs text-[#5D6660]">
                    <span>
                      当前端侧模型：<strong className="text-[#111827] font-mono">{personalModelId}</strong>
                    </span>
                    <span>离线状态：已就绪（0 数据外发）</span>
                  </div>
                  <div className="rounded-xl border border-[#E1E5E0] bg-[#FAFBF9] p-3.5 space-y-2.5 max-h-64 overflow-y-auto">
                    {personalChatLog.map((item) => (
                      <div
                        key={item.id}
                        className={`text-xs p-3 rounded-xl ${
                          item.role === 'user'
                            ? 'bg-[#0F6E63] text-white ml-8'
                            : 'bg-white border border-[#E1E5E0] text-[#111827] mr-8'
                        }`}
                      >
                        <div className="font-bold mb-0.5">
                          {item.role === 'user' ? '我' : `本机 AI (${personalModelId})`}
                        </div>
                        <div>{item.text}</div>
                      </div>
                    ))}
                  </div>
                  <form onSubmit={handlePersonalChatSubmit} className="flex gap-2">
                    <input
                      type="text"
                      value={personalChatInput}
                      onChange={(e) => setPersonalChatInput(e.target.value)}
                      placeholder="向手机本地下载的大模型提问..."
                      className="flex-1 h-10 px-3.5 rounded-xl border border-[#E1E5E0] bg-[#FAFBF9] text-xs"
                    />
                    <button
                      type="submit"
                      className="h-10 px-4 rounded-xl bg-[#0F6E63] text-white text-xs font-semibold whitespace-nowrap"
                    >
                      本机推理
                    </button>
                  </form>
                </div>
              )}

              {personalAiTab === 'image' && (
                <div className="space-y-3">
                  <div className="flex gap-2">
                    <input
                      type="text"
                      value={imagePrompt}
                      onChange={(e) => setImagePrompt(e.target.value)}
                      placeholder="输入想生成的海报或插画描述..."
                      className="flex-1 h-10 px-3.5 rounded-xl border border-[#E1E5E0] bg-[#FAFBF9] text-xs"
                    />
                    <button
                      type="button"
                      onClick={() => setGeneratedArtSeed((s) => s + 1)}
                      className="h-10 px-4 rounded-xl bg-[#0F6E63] text-white text-xs font-semibold shrink-0 whitespace-nowrap"
                    >
                      生成 PNG 海报
                    </button>
                  </div>
                  <div
                    className="rounded-2xl p-6 text-white flex flex-col justify-between min-h-[180px] border border-[#E1E5E0]"
                    style={{
                      background: `linear-gradient(${(generatedArtSeed * 57) % 360}deg, #0F172A 0%, #0F6E63 55%, #D97706 100%)`,
                    }}
                  >
                    <div className="text-[11px] font-mono opacity-80">
                      本地端侧风格海报渲染引擎 · 512×512 PNG · Seed #{generatedArtSeed}
                    </div>
                    <div className="space-y-1">
                      <div className="text-base font-bold">{imagePrompt || '家庭纪念画作'}</div>
                      <div className="text-xs opacity-90">
                        已保存至手机本地相册与私密素材库，可随时分享到家庭频道
                      </div>
                    </div>
                  </div>
                </div>
              )}

              {personalAiTab === 'music' && (
                <div className="space-y-3">
                  <div className="grid grid-cols-3 gap-2">
                    {(
                      [
                        { id: 'piano', label: '轻快钢琴曲' },
                        { id: 'guitar', label: '温馨木吉他' },
                        { id: 'rain', label: '深夜助眠白噪' },
                      ] as const
                    ).map((m) => (
                      <button
                        key={m.id}
                        type="button"
                        onClick={() => setMusicMood(m.id)}
                        className={`p-3 rounded-xl border text-xs font-semibold ${
                          musicMood === m.id
                            ? 'bg-[#E3F3F0] border-[#0F6E63] text-[#0F6E63]'
                            : 'bg-[#FAFBF9] border-[#E1E5E0] text-[#111827]'
                        }`}
                      >
                        {m.label}
                      </button>
                    ))}
                  </div>
                  <div className="rounded-2xl bg-[#0F172A] text-white p-4 flex items-center justify-between gap-3">
                    <div>
                      <div className="text-sm font-bold">
                        本机 PCM / WAV 合成器 (
                        {musicMood === 'piano' ? '轻快钢琴' : musicMood === 'guitar' ? '温馨吉他' : '助眠雨声'})
                      </div>
                      <div className="text-[11px] text-[#94A3B8] mt-0.5">
                        离线生成 44.1kHz 立体声家庭舒缓音轨，完全不依赖外网曲库
                      </div>
                    </div>
                    <button
                      type="button"
                      onClick={() => playGentleChord(musicMood)}
                      className="h-10 px-4 rounded-xl bg-[#0F6E63] hover:bg-[#0C5A50] text-white text-xs font-semibold shrink-0 inline-flex items-center gap-1.5 whitespace-nowrap"
                    >
                      <Play className="w-3.5 h-3.5" />
                      {isPlayingSynth ? '正在播放...' : '合成并试听'}
                    </button>
                  </div>
                </div>
              )}

              {personalAiTab === 'models' && (
                <div className="space-y-2.5">
                  <div className="text-xs text-[#5D6660]">
                    当前检测机型内存：<strong className="text-[#111827]">8 GB RAM</strong>（推荐 Qwen2.5 1.5B 中文均衡版；文生图与音频合成为内置端侧引擎）
                  </div>
                  {[
                    { id: 'gemma-3-1b-int4', label: 'Gemma-3 1B Int4（轻量极速版）', size: '554 MB', ram: '4GB+' },
                    { id: 'qwen2.5-1.5b-int4', label: 'Qwen2.5 1.5B Int4（中文均衡版）', size: '980 MB', ram: '6GB+' },
                    { id: 'qwen2.5-3b-int4', label: 'Qwen2.5 3B Int4（旗舰中文版）', size: '2.1 GB', ram: '12GB+ 旗舰' },
                  ].map((m) => {
                    const installed = Boolean(downloadedPersonalModels[m.id]);
                    const active = personalModelId === m.id;
                    return (
                      <div
                        key={m.id}
                        className="p-3 rounded-xl border border-[#E1E5E0] bg-[#FAFBF9] flex items-center justify-between gap-2"
                      >
                        <div className="min-w-0">
                          <div className="text-xs font-bold text-[#111827]">{m.label}</div>
                          <div className="text-[11px] text-[#5D6660] font-mono">
                            {m.size} · 建议 {m.ram}
                          </div>
                        </div>
                        <div className="flex items-center gap-1.5 shrink-0">
                          <button
                            type="button"
                            onClick={() => {
                              setDownloadedPersonalModels((prev) => ({ ...prev, [m.id]: !installed }));
                              if (!installed) setPersonalModelId(m.id);
                            }}
                            className={`px-2.5 py-1 rounded-lg text-[11px] font-semibold whitespace-nowrap ${
                              installed ? 'bg-[#E3F3F0] text-[#0F6E63]' : 'bg-[#0F6E63] text-white'
                            }`}
                          >
                            {installed ? (active ? '使用中' : '已安装') : '下载模型'}
                          </button>
                          {installed && !active && (
                            <button
                              type="button"
                              onClick={() => setPersonalModelId(m.id)}
                              className="px-2 py-1 rounded-lg border border-[#E1E5E0] bg-white text-[11px] font-semibold"
                            >
                              切换
                            </button>
                          )}
                        </div>
                      </div>
                    );
                  })}
                </div>
              )}
            </div>
          </div>
        )}

        {/* TAB 4: Fallback Domain Storage & Safari Web Entry (Admin Shell only) */}
        {effectiveMemberTab === 'domains' && effectiveShowDomainsTab && (
          <div className="flex-1 p-4 sm:p-6">
            <div className="max-w-4xl mx-auto space-y-4">
              {/* Active Connection & Auto-Failover Card */}
              <div className="bg-white rounded-2xl border border-[#E1E5E0] p-5 space-y-4">
                <div className="flex flex-wrap items-start justify-between gap-3">
                  <div>
                    <h2 className="text-base font-bold text-[#111827]">域名接收与加密兜底存储</h2>
                    <p className="text-xs text-[#5D6660] mt-0.5">
                      客户端自动接收并加密保存主节点下发的主备 HTTPS 域名；当主域名失联或被阻断时，按顺位自动探测并切换到可用备用域名。
                    </p>
                  </div>
                  <button
                    type="button"
                    onClick={() => {
                      const res = onProbeFallbackFailover();
                      setDomainNotice({ ok: res.ok, text: res.message });
                    }}
                    className="h-9 px-3.5 rounded-xl bg-[#0F6E63] hover:bg-[#0C5A50] text-white text-xs font-semibold inline-flex items-center gap-1.5 whitespace-nowrap shrink-0"
                  >
                    <RefreshCw className="w-3.5 h-3.5" />
                    探测域名连通性 / 兜底切换
                  </button>
                </div>

                <div className="grid grid-cols-1 sm:grid-cols-2 gap-3 text-xs">
                  <div className="p-3.5 rounded-xl bg-[#FAFBF9] border border-[#E1E5E0] space-y-1">
                    <div className="text-[#5D6660]">当前正在使用的连接域名</div>
                    <div className="font-mono font-bold text-[#111827] break-all">{resolvedActiveDomain}</div>
                    <div className={`text-[11px] font-medium ${isUsingBackupDomain ? 'text-[#B45309]' : 'text-[#0F6E63]'}`}>
                      {isUsingBackupDomain ? '当前为备用兜底线路运行' : '当前为主域名直连'}
                    </div>
                  </div>
                  <div className="p-3.5 rounded-xl bg-[#FAFBF9] border border-[#E1E5E0] space-y-1">
                    <div className="text-[#5D6660]">本机加密兜底域名库存</div>
                    <div className="font-mono font-bold text-[#0F6E63] tabular-nums">
                      共 {receivedFallbackDomains.length} 个域名（已同步 localStorage 密钥库）
                    </div>
                    <div className="text-[11px] text-[#5D6660]">
                      主域名状态：{simulatedPrimaryDown ? '模拟失联中（自动优先备用）' : '运行正常'}
                    </div>
                  </div>
                </div>

                {domainNotice && (
                  <div
                    className={`text-xs font-medium px-3.5 py-2.5 rounded-xl flex items-center gap-2 ${
                      domainNotice.ok ? 'bg-[#E3F3F0] text-[#0F6E63]' : 'bg-[#FEE2E2] text-[#B91C1C]'
                    }`}
                  >
                    {domainNotice.ok ? (
                      <CheckCircle2 className="w-4 h-4 shrink-0" />
                    ) : (
                      <AlertTriangle className="w-4 h-4 shrink-0" />
                    )}
                    <span>{domainNotice.text}</span>
                  </div>
                )}

                {/* Encrypted Stored Domain Priority List */}
                <div className="border-t border-[#E1E5E0] pt-4 space-y-2">
                  <div className="text-xs font-bold text-[#111827]">
                    已存储域名优先级列表（断线时从上至下依次自动探测）：
                  </div>
                  {receivedFallbackDomains.length === 0 ? (
                    <div className="text-xs text-[#5D6660] py-2">暂无已缓存域名，请连接服务端或在下方添加。</div>
                  ) : (
                    <div className="divide-y divide-[#E1E5E0] border border-[#E1E5E0] rounded-xl bg-[#FAFBF9] px-3.5">
                      {receivedFallbackDomains.map((domain, idx) => {
                        const isActive = domain.toLowerCase() === resolvedActiveDomain.toLowerCase();
                        const isPrimarySlot = idx === 0;
                        return (
                          <div key={domain} className="py-2.5 flex flex-wrap items-center justify-between gap-2">
                            <div className="min-w-0 flex items-center gap-2">
                              <span className="text-[11px] font-mono tabular-nums text-[#5D6660] shrink-0">
                                #{idx + 1}
                              </span>
                              <span className="text-xs font-mono font-semibold text-[#111827] truncate">
                                {domain}
                              </span>
                              <span className="text-[11px] text-[#5D6660] shrink-0">
                                {isPrimarySlot ? '· 主域名' : '· 备用兜底'}
                              </span>
                              {isActive && (
                                <span className="text-[11px] font-semibold text-[#0F6E63] shrink-0">
                                  · 当前使用
                                </span>
                              )}
                            </div>
                            <div className="flex items-center gap-1.5 shrink-0">
                              {!isActive && (
                                <button
                                  type="button"
                                  onClick={() => {
                                    onSwitchActiveDomain(domain);
                                    setDomainNotice({ ok: true, text: `已手动切换至：${domain}` });
                                  }}
                                  className="px-2.5 h-7 rounded-lg border border-[#E1E5E0] bg-white hover:border-[#0F6E63] text-[11px] font-semibold text-[#111827]"
                                >
                                  切换使用
                                </button>
                              )}
                              {!isPrimarySlot && (
                                <button
                                  type="button"
                                  onClick={() => {
                                    onSaveMemberFallbackDomains(
                                      receivedFallbackDomains.filter((d) => d !== domain)
                                    );
                                    setDomainNotice({ ok: true, text: `已移除备用域名：${domain}` });
                                  }}
                                  className="p-1.5 text-[#B91C1C] hover:bg-[#FEE2E2] rounded-lg"
                                  title="删除备用域名"
                                >
                                  <Trash2 className="w-3.5 h-3.5" />
                                </button>
                              )}
                            </div>
                          </div>
                        );
                      })}
                    </div>
                  )}

                  <form onSubmit={handleAddBackupDomain} className="flex flex-col sm:flex-row gap-2 pt-2">
                    <input
                      type="text"
                      value={customBackupInput}
                      onChange={(e) => setCustomBackupInput(e.target.value)}
                      placeholder="手动补充备用 HTTPS 域名（如 https://bak3.example.com）"
                      className="flex-1 h-10 px-3.5 rounded-xl border border-[#E1E5E0] bg-[#FAFBF9] text-xs font-mono"
                    />
                    <button
                      type="submit"
                      className="h-10 px-4 rounded-xl bg-[#111827] hover:bg-[#1E293B] text-white text-xs font-semibold whitespace-nowrap shrink-0"
                    >
                      添加到本地兜底库
                    </button>
                  </form>
                </div>
              </div>

              {/* Apple Safari Web Portal */}
              <div className="bg-white rounded-2xl border border-[#E1E5E0] p-5 space-y-3">
                <div>
                  <h3 className="text-sm font-bold text-[#111827]">Apple iPhone / iPad Safari Web 入口</h3>
                  <p className="text-xs text-[#5D6660] mt-0.5">
                    苹果设备无需安装客户端，直接用 Safari 打开当前可用域名即可加密聊天、加入多人视频通话及发送语音图片。
                  </p>
                </div>
                <div className="rounded-xl bg-[#FAFBF9] border border-[#E1E5E0] p-3 flex flex-wrap items-center justify-between gap-2">
                  <div className="font-mono text-xs font-bold text-[#111827] break-all">
                    {safariWebUrl}/
                  </div>
                  <div className="flex items-center gap-2 shrink-0">
                    <button
                      type="button"
                      onClick={() => triggerCopy('safari-url', `${safariWebUrl}/`)}
                      className="px-3 h-8 rounded-lg bg-[#0F6E63] text-white text-xs font-semibold inline-flex items-center gap-1.5 whitespace-nowrap"
                    >
                      {copiedKey === 'safari-url' ? <Check className="w-3.5 h-3.5" /> : <Copy className="w-3.5 h-3.5" />}
                      {copiedKey === 'safari-url' ? '已复制 Safari 地址' : '复制 Safari 网址'}
                    </button>
                  </div>
                </div>
              </div>

              {/* Member Chat History & Privacy Storage Settings Card */}
              {(onToggleMemoryOnlyChat || onChangeLocalAutoCleanMinutes || onClearAllLocalHistory) && (
                <div className="bg-white rounded-2xl border border-[#E1E5E0] p-5 space-y-4">
                  <div>
                    <h3 className="text-sm font-bold text-[#111827]">聊天记录与隐私存储设置</h3>
                    <p className="text-xs text-[#5D6660] mt-0.5">
                      控制本机分布式消息及私聊记录的留存方式；私密频道仍按家庭规则由主节点加密保管。
                    </p>
                  </div>

                  {onToggleMemoryOnlyChat && (
                    <div className="rounded-xl border border-[#E1E5E0] bg-[#FAFBF9] p-3.5 flex items-center justify-between gap-3">
                      <div className="min-w-0">
                        <div className="text-xs font-bold text-[#111827]">
                          只用内存聊天（不落盘·下线即空）
                        </div>
                        <div className="text-[11px] text-[#5D6660] mt-0.5 leading-relaxed">
                          开启后消息仅保存在运行内存中，退出登录、切换账号或关闭页面后不留任何本机聊天记录。
                        </div>
                      </div>
                      <button
                        type="button"
                        role="switch"
                        aria-checked={memoryOnlyChat}
                        onClick={() => onToggleMemoryOnlyChat(!memoryOnlyChat)}
                        className={`relative w-11 h-6 rounded-full transition-colors shrink-0 ${
                          memoryOnlyChat ? 'bg-[#0F6E63]' : 'bg-[#CBD5E1]'
                        }`}
                      >
                        <span
                          className={`block w-5 h-5 rounded-full bg-white transition-transform ${
                            memoryOnlyChat ? 'translate-x-5.5' : 'translate-x-0.5'
                          }`}
                        />
                      </button>
                    </div>
                  )}

                  {onChangeLocalAutoCleanMinutes && (
                    <div className="space-y-2">
                      <div className="text-xs font-semibold text-[#111827]">定时自动清理本机记录</div>
                      <div className="flex flex-wrap gap-2">
                        {[
                          { min: 0, label: '关闭' },
                          { min: 15, label: '15分钟' },
                          { min: 60, label: '1小时' },
                          { min: 1440, label: '24小时' },
                          { min: 10080, label: '7天' },
                          { min: 43200, label: '30天' },
                        ].map((opt) => (
                          <button
                            key={opt.min}
                            type="button"
                            onClick={() => onChangeLocalAutoCleanMinutes(opt.min)}
                            className={`h-9 px-3 rounded-xl border text-xs font-semibold transition-colors ${
                              localAutoCleanMinutes === opt.min
                                ? 'bg-[#E3F3F0] border-[#0F6E63] text-[#0F6E63]'
                                : 'bg-[#FAFBF9] border-[#E1E5E0] text-[#5D6660] hover:border-[#0F6E63]'
                            }`}
                          >
                            {opt.label}
                          </button>
                        ))}
                      </div>
                    </div>
                  )}

                  {onClearAllLocalHistory && (
                    <button
                      type="button"
                      onClick={() => {
                        setConfirmClearLocalAll(true);
                        setShowHistorySettingsModal(true);
                      }}
                      className="h-10 px-4 rounded-xl border border-[#FECACA] bg-[#FEF2F2] hover:bg-[#FEE2E2] text-[#B91C1C] text-xs font-semibold inline-flex items-center gap-1.5 transition-colors"
                    >
                      <Trash2 className="w-3.5 h-3.5" />
                      立即清空本机全部分布式聊天记录
                    </button>
                  )}
                </div>
              )}

              {/* Password Change Card */}
              {onChangeMemberPin && (
                <form
                  onSubmit={(e) => {
                    e.preventDefault();
                    if (!currentPinInput) {
                      setPinChangeNotice({ ok: false, text: '请输入当前登录密码' });
                      return;
                    }
                    if (newPinInput.trim().length < 4) {
                      setPinChangeNotice({ ok: false, text: '新登录密码至少需要 4 位' });
                      return;
                    }
                    if (newPinInput !== confirmNewPinInput) {
                      setPinChangeNotice({ ok: false, text: '两次输入的新密码不一致' });
                      return;
                    }
                    const err = onChangeMemberPin(currentPinInput, newPinInput.trim());
                    if (err) {
                      setPinChangeNotice({ ok: false, text: err });
                      return;
                    }
                    setCurrentPinInput('');
                    setNewPinInput('');
                    setConfirmNewPinInput('');
                    setPinChangeNotice({ ok: true, text: '登录密码已更新并同步本机账号凭证' });
                  }}
                  className="bg-white rounded-2xl border border-[#E1E5E0] p-5 space-y-3"
                >
                  <div>
                    <h3 className="text-sm font-bold text-[#111827]">修改登录密码</h3>
                    <p className="text-xs text-[#5D6660] mt-0.5">
                      修改当前账号密码后，下次退出重登或控制台解锁将直接使用新密码。
                    </p>
                  </div>
                  <div className="grid grid-cols-1 sm:grid-cols-3 gap-2.5">
                    <input
                      type="password"
                      value={currentPinInput}
                      onChange={(e) => setCurrentPinInput(e.target.value)}
                      placeholder="当前登录密码"
                      className="h-10 px-3.5 rounded-xl border border-[#E1E5E0] bg-[#FAFBF9] text-xs"
                    />
                    <input
                      type="password"
                      value={newPinInput}
                      onChange={(e) => setNewPinInput(e.target.value)}
                      placeholder="新密码（至少 4 位）"
                      className="h-10 px-3.5 rounded-xl border border-[#E1E5E0] bg-[#FAFBF9] text-xs"
                    />
                    <input
                      type="password"
                      value={confirmNewPinInput}
                      onChange={(e) => setConfirmNewPinInput(e.target.value)}
                      placeholder="确认新密码"
                      className="h-10 px-3.5 rounded-xl border border-[#E1E5E0] bg-[#FAFBF9] text-xs"
                    />
                  </div>
                  {pinChangeNotice && (
                    <div
                      className={`text-xs font-medium px-3 py-2 rounded-xl ${
                        pinChangeNotice.ok ? 'bg-[#E3F3F0] text-[#0F6E63]' : 'bg-[#FEE2E2] text-[#B91C1C]'
                      }`}
                    >
                      {pinChangeNotice.text}
                    </div>
                  )}
                  <button
                    type="submit"
                    className="h-9 px-4 rounded-xl bg-[#0F6E63] hover:bg-[#0C5A50] text-white text-xs font-semibold transition-colors"
                  >
                    确认修改密码
                  </button>
                </form>
              )}
            </div>
          </div>
        )}

        {/* TAB 4B: Unified Settings & Node Pane (ProfileAndDomainPane mirror) */}
        {effectiveMemberTab === 'profile' && (
          <div className="flex-1 p-4 sm:p-6">
            <div className="max-w-3xl mx-auto space-y-4">
              {/* 0. Switch Network Circle */}
              <div className="bg-white rounded-2xl border border-[#E1E5E0] p-5 space-y-3">
                <div className="flex items-center gap-2">
                  <ArrowLeftRight className="w-4 h-4 text-[#0F6E63]" />
                  <h2 className="text-sm font-bold text-[#111827]">
                    切换网络圈 / 账号（{orderedSavedAccounts.length}）
                  </h2>
                </div>
                <p className="text-xs text-[#5D6660]">
                  可同时保有已加入的亲友网络与自己授权的自建网络圈；点击即可一键切换（各网络 tsnet 通道相互隔离）。
                </p>
                <div className="space-y-2">
                  {orderedSavedAccounts.map((acc) => {
                    const isCurrent = acc.accountKey === activeAccountKey && acc.loggedIn;
                    const isHostAcc = acc.isAdmin;
                    const roleBadge = isHostAcc ? '我自建的网络 · 管理员' : '已加入的网络 · 成员';
                    return (
                      <div
                        key={acc.accountKey}
                        className={`rounded-xl border p-3 flex items-center justify-between gap-3 ${
                          isCurrent
                            ? 'bg-[#ECFDF5] border-[#A7F3D0]'
                            : 'bg-[#FAFBF9] border-[#E1E5E0]'
                        }`}
                      >
                        <div className="min-w-0 space-y-0.5">
                          <div className="flex items-center gap-2 flex-wrap">
                            <span className="text-sm font-bold text-[#111827] truncate">
                              {acc.familyName || 'HearthChat 网络'}
                            </span>
                            <span
                              className={`text-xs font-semibold ${
                                isHostAcc ? 'text-[#1E3A5F]' : 'text-[#0F6E63]'
                              }`}
                            >
                              · {roleBadge}
                            </span>
                          </div>
                          <div className="text-[11px] text-[#5D6660] truncate">
                            我的身份：{acc.displayName} · {isHostAcc ? '本机自建节点' : 'tsnet 家庭专线'}
                          </div>
                        </div>
                        {isCurrent ? (
                          <span className="text-xs font-bold text-[#0F6E63] whitespace-nowrap shrink-0">
                            当前网络
                          </span>
                        ) : (
                          <button
                            type="button"
                            onClick={() => onSwitchSavedAccount(acc.accountKey)}
                            className="px-3 h-8 rounded-lg border border-[#E1E5E0] bg-white hover:border-[#0F6E63] text-xs font-semibold text-[#111827] whitespace-nowrap shrink-0"
                          >
                            {acc.loggedIn ? '切换' : '进入登录'}
                          </button>
                        )}
                      </div>
                    );
                  })}

                  {localHostAdminAccount &&
                    !orderedSavedAccounts.some((a) => a.isAdmin) &&
                    onSwitchToLocalHost && (
                      <div className="rounded-xl border border-[#E1E5E0] bg-[#FAFBF9] p-3 flex items-center justify-between gap-3">
                        <div className="min-w-0 space-y-0.5">
                          <div className="text-sm font-bold text-[#111827] truncate">
                            {localHostFamilyName || '我的自建网络'}
                          </div>
                          <div className="text-[11px] text-[#5D6660]">
                            我自建的网络 · 主管理员账号：{localHostAdminAccount}
                          </div>
                        </div>
                        <button
                          type="button"
                          onClick={onSwitchToLocalHost}
                          className="px-3 h-8 rounded-lg border border-[#E1E5E0] bg-white hover:border-[#0F6E63] text-xs font-semibold text-[#111827] whitespace-nowrap shrink-0"
                        >
                          切至自建
                        </button>
                      </div>
                    )}
                </div>
              </div>

              {/* 1. My Nickname & Identity */}
              <div className="bg-white rounded-2xl border border-[#E1E5E0] p-5 space-y-3">
                <div className="flex items-center gap-2">
                  <Users className="w-4 h-4 text-[#0F6E63]" />
                  <h3 className="text-sm font-bold text-[#111827]">我的昵称与身份</h3>
                </div>
                <form
                  onSubmit={(e) => {
                    e.preventDefault();
                    if (!onUpdateNickname) return;
                    const err = onUpdateNickname(nicknameDraft);
                    setNicknameNotice(
                      err
                        ? { ok: false, text: err }
                        : { ok: true, text: `已保存聊天昵称：${nicknameDraft.trim()}` }
                    );
                  }}
                  className="flex flex-col sm:flex-row gap-2"
                >
                  <input
                    type="text"
                    value={nicknameDraft}
                    onChange={(e) => {
                      setNicknameEditState({ userId: activeUserKey, value: e.target.value });
                      setNicknameNotice(null);
                    }}
                    placeholder="我的聊天昵称（支持与家人重名）"
                    className="flex-1 h-10 px-3.5 rounded-xl border border-[#E1E5E0] bg-[#FAFBF9] text-sm"
                  />
                  <button
                    type="submit"
                    className="h-10 px-4 rounded-xl bg-[#0F6E63] hover:bg-[#0C5A50] text-white text-xs font-semibold whitespace-nowrap shrink-0"
                  >
                    保存昵称
                  </button>
                </form>
                {nicknameNotice && (
                  <div
                    className={`text-xs font-medium px-3 py-2 rounded-xl ${
                      nicknameNotice.ok ? 'bg-[#E3F3F0] text-[#0F6E63]' : 'bg-[#FEE2E2] text-[#B91C1C]'
                    }`}
                  >
                    {nicknameNotice.text}
                  </div>
                )}
                <div className="text-xs text-[#0F6E63] font-medium">
                  当前传输通道：{isAdmin ? '本机自建节点 · tsnet 直连 / 隧道守护中' : 'tsnet 家庭专线直连'}
                </div>
                <div className="text-[11px] text-[#5D6660]">
                  {(adminAuthorized || isAdmin)
                    ? `当前主用地址：${resolvedActiveDomain}`
                    : receivedFallbackDomains.length > 0
                      ? `兜底域名：已后台自动接收并加密存储 ${receivedFallbackDomains.length} 条（失联自动切换）`
                      : '兜底域名：主端配置隧道后将经 tsnet 自动推送存储'}
                </div>
                <div className="flex flex-wrap items-center gap-2 pt-1">
                  {hasAppLock && onLockAppLocally && (
                    <button
                      type="button"
                      onClick={onLockAppLocally}
                      className="h-9 px-3.5 rounded-xl bg-[#0F6E63] text-white text-xs font-semibold inline-flex items-center gap-1.5 whitespace-nowrap"
                    >
                      <Lock className="w-3.5 h-3.5" />
                      锁定应用
                    </button>
                  )}
                  <button
                    type="button"
                    onClick={onLogoutCurrentAccount}
                    className="h-9 px-3.5 rounded-xl border border-[#E1E5E0] bg-white hover:border-[#FECACA] hover:text-[#B91C1C] text-xs font-semibold text-[#5D6660] inline-flex items-center gap-1.5 whitespace-nowrap"
                  >
                    <LogOut className="w-3.5 h-3.5" />
                    {isAdmin ? '退出管理员登录' : '退出当前登录'}
                  </button>
                </div>
              </div>

              {/* 2. Join Another Network (Single-use HC2 / tskey-auth) */}
              {onConnectWithTsnetCode && (
                <form
                  onSubmit={(e) => {
                    e.preventDefault();
                    setProfileEnrollNotice(null);
                    const res = onConnectWithTsnetCode({
                      code: profileEnrollCodeInput,
                      displayName: nicknameDraft,
                      appLockPin: '',
                    });
                    if (!res.ok) {
                      setProfileEnrollNotice({ ok: false, text: res.error });
                      return;
                    }
                    setProfileEnrollCodeInput('');
                    setProfileEnrollNotice({ ok: true, text: '已核销授权码并加入新网络圈，可在上方随时切换。' });
                  }}
                  className="bg-white rounded-2xl border border-[#E1E5E0] p-5 space-y-3"
                >
                  <div className="flex items-center gap-2">
                    <Globe className="w-4 h-4 text-[#0F6E63]" />
                    <h3 className="text-sm font-bold text-[#111827]">加入他人网络圈（一次性授权码）</h3>
                  </div>
                  <p className="text-xs text-[#5D6660] leading-relaxed">
                    粘贴亲友发放的一次性 HC2: 或 tskey-auth- 授权码即可加入对方网络；即使本机已自建网络，也可加入其它朋友的网络圈并在上方「切换网络圈」切换。
                  </p>
                  {availableBackendTargets.some((t) => t.unusedHc2Code) && (
                    <div className="flex flex-wrap gap-2">
                      {availableBackendTargets.map(
                        (target) =>
                          target.unusedHc2Code && (
                            <button
                              key={`profile-hc2-${target.familyKey}`}
                              type="button"
                              onClick={() => setProfileEnrollCodeInput(target.unusedHc2Code!)}
                              className="px-3 py-1.5 rounded-lg border border-[#A7F3D0] bg-[#E3F3F0] hover:border-[#0F6E63] text-xs font-semibold text-[#0F6E63] inline-flex items-center gap-1.5 whitespace-nowrap"
                            >
                              <KeyRound className="w-3.5 h-3.5" />
                              填入授权码 · {target.unusedHc2Label ?? target.familyName}
                            </button>
                          )
                      )}
                    </div>
                  )}
                  <input
                    type="text"
                    value={profileEnrollCodeInput}
                    onChange={(e) => {
                      setProfileEnrollCodeInput(e.target.value);
                      setProfileEnrollNotice(null);
                    }}
                    placeholder="粘贴 HC2: 或 tskey-auth-..."
                    className="w-full h-10 px-3.5 rounded-xl border border-[#E1E5E0] bg-[#FAFBF9] text-xs font-mono"
                  />
                  {profileEnrollNotice && (
                    <div
                      className={`text-xs font-medium px-3 py-2 rounded-xl ${
                        profileEnrollNotice.ok
                          ? 'bg-[#E3F3F0] text-[#0F6E63]'
                          : 'bg-[#FEE2E2] text-[#B91C1C]'
                      }`}
                    >
                      {profileEnrollNotice.text}
                    </div>
                  )}
                  <button
                    type="submit"
                    disabled={!profileEnrollCodeInput.trim()}
                    className="w-full h-10 rounded-xl bg-[#0F6E63] hover:bg-[#0C5A50] disabled:opacity-45 text-white text-xs font-semibold transition-colors"
                  >
                    加入网络圈（tsnet）
                  </button>
                </form>
              )}

              {/* 3. Authorize Self-Hosted Network (OTP-Unlocked Admin Entry) */}
              {onVerifyAdminOtp && (
                <div
                  className={`bg-white rounded-2xl border p-5 space-y-3 ${
                    adminAuthorized ? 'border-[#A7F3D0]' : 'border-[#E1E5E0]'
                  }`}
                >
                  <div className="flex items-center justify-between gap-2">
                    <div className="flex items-center gap-2">
                      <ShieldCheck
                        className={`w-5 h-5 ${adminAuthorized ? 'text-[#0F6E63]' : 'text-[#1E3A5F]'}`}
                      />
                      <h3 className="text-sm font-bold text-[#111827]">授权自建网络</h3>
                    </div>
                    <span
                      className={`text-xs font-semibold ${
                        adminAuthorized ? 'text-[#0F6E63]' : 'text-[#1E3A5F]'
                      }`}
                    >
                      {adminAuthorized ? '已授权' : '需口令授权'}
                    </span>
                  </div>
                  <p className="text-xs text-[#5D6660] leading-relaxed">
                    {adminAuthorized
                      ? hasAppLock
                        ? '本机自建网络与管理能力已激活；开启本机应用锁后，每次进入管理中心均需校验应用锁密码。'
                        : '本机自建网络与管理能力已激活，可在此进入主控台配置域名、隧道、签发 HC2 / 16 位 iPhone 口令、ACL 与主备协同。'
                      : '需要自建家庭主节点与管理家庭成员时，点击下方输入管理员一次性口令码即可激活自建网络管理功能；普通成员加入无需授权此项。'}
                  </p>
                  {!adminAuthorized && !isAdmin && (
                    <div className="rounded-xl bg-[#F0FDF4] border border-[#BBF7D0] px-3 py-2 text-[11px] text-[#0F6E63]">
                      当前您已加入他人网络。如果您也注册了 Tailscale 或自建了 Headscale，仍可在下方授权并建立自己的自建网络圈，之后可在上方「切换网络圈」随时切换。
                    </div>
                  )}
                  <button
                    type="button"
                    onClick={handleRequestOpenSelfHosted}
                    className={`w-full h-11 rounded-xl text-white text-xs font-semibold inline-flex items-center justify-center gap-1.5 transition-colors ${
                      adminAuthorized
                        ? 'bg-[#0F6E63] hover:bg-[#0C5A50]'
                        : 'bg-[#1E3A5F] hover:bg-[#162C49]'
                    }`}
                  >
                    <Lock className="w-3.5 h-3.5" />
                    {adminAuthorized ? '进入自建网络管理中心' : '输入口令码授权自建网络'}
                  </button>
                </div>
              )}

              {/* 4. Independent Local App Lock Settings */}
              {onSetOrUpdateAppLock && (
                <div className="bg-white rounded-2xl border border-[#E1E5E0] p-5 space-y-3">
                  <div className="flex items-center justify-between gap-2">
                    <div className="flex items-center gap-2">
                      <Lock className="w-4 h-4 text-[#0F6E63]" />
                      <h3 className="text-sm font-bold text-[#111827]">本机应用锁</h3>
                    </div>
                    <span className={`text-xs font-semibold ${hasAppLock ? 'text-[#0F6E63]' : 'text-[#5D6660]'}`}>
                      {hasAppLock ? '已开启' : '未开启'}
                    </span>
                  </div>
                  <p className="text-xs text-[#5D6660]">
                    可随时独立开启、修改或关闭本机应用锁，保护本机聊天内容与「授权自建网络」入口。
                  </p>
                  <form
                    onSubmit={(e) => {
                      e.preventDefault();
                      if (appLockNewPin.trim().length < 4) {
                        setAppLockNotice({ ok: false, text: '新应用锁密码至少需要 4 位' });
                        return;
                      }
                      if (appLockNewPin !== appLockConfirmPin) {
                        setAppLockNotice({ ok: false, text: '两次输入的应用锁密码不一致' });
                        return;
                      }
                      const err = onSetOrUpdateAppLock(hasAppLock ? appLockCurrentPin : '', appLockNewPin.trim());
                      if (err) {
                        setAppLockNotice({ ok: false, text: err });
                        return;
                      }
                      setAppLockCurrentPin('');
                      setAppLockNewPin('');
                      setAppLockConfirmPin('');
                      setAppLockNotice({
                        ok: true,
                        text: hasAppLock ? '本机应用锁密码已更新' : '已开启本机应用锁',
                      });
                    }}
                    className="space-y-2.5"
                  >
                    <div className={`grid grid-cols-1 ${hasAppLock ? 'sm:grid-cols-3' : 'sm:grid-cols-2'} gap-2.5`}>
                      {hasAppLock && (
                        <input
                          type="password"
                          value={appLockCurrentPin}
                          onChange={(e) => setAppLockCurrentPin(e.target.value)}
                          placeholder="当前应用锁密码"
                          className="h-10 px-3.5 rounded-xl border border-[#E1E5E0] bg-[#FAFBF9] text-xs"
                        />
                      )}
                      <input
                        type="password"
                        value={appLockNewPin}
                        onChange={(e) => setAppLockNewPin(e.target.value)}
                        placeholder={hasAppLock ? '新应用锁密码（至少 4 位）' : '设置应用锁密码（至少 4 位）'}
                        className="h-10 px-3.5 rounded-xl border border-[#E1E5E0] bg-[#FAFBF9] text-xs"
                      />
                      <input
                        type="password"
                        value={appLockConfirmPin}
                        onChange={(e) => setAppLockConfirmPin(e.target.value)}
                        placeholder="确认应用锁密码"
                        className="h-10 px-3.5 rounded-xl border border-[#E1E5E0] bg-[#FAFBF9] text-xs"
                      />
                    </div>
                    {appLockNotice && (
                      <div
                        className={`text-xs font-medium px-3 py-2 rounded-xl ${
                          appLockNotice.ok ? 'bg-[#E3F3F0] text-[#0F6E63]' : 'bg-[#FEE2E2] text-[#B91C1C]'
                        }`}
                      >
                        {appLockNotice.text}
                      </div>
                    )}
                    <div className="flex flex-wrap items-center gap-2">
                      <button
                        type="submit"
                        className="h-9 px-4 rounded-xl bg-[#0F6E63] hover:bg-[#0C5A50] text-white text-xs font-semibold transition-colors"
                      >
                        {hasAppLock ? '修改应用锁密码' : '开启本机应用锁'}
                      </button>
                      {hasAppLock && onLockAppLocally && (
                        <button
                          type="button"
                          onClick={onLockAppLocally}
                          className="h-9 px-3.5 rounded-xl border border-[#E1E5E0] bg-white hover:border-[#0F6E63] text-xs font-semibold text-[#111827]"
                        >
                          立即锁屏
                        </button>
                      )}
                      {hasAppLock && onDisableAppLock && (
                        <button
                          type="button"
                          onClick={() => {
                            setDisableAppLockPin('');
                            setDisableAppLockError(null);
                            setShowDisableAppLockModal(true);
                          }}
                          className="h-9 px-3.5 rounded-xl border border-[#FECACA] bg-[#FEF2F2] text-xs font-semibold text-[#B91C1C]"
                        >
                          关闭本机应用锁
                        </button>
                      )}
                    </div>
                  </form>
                </div>
              )}

              {/* 5. Chat History & Privacy Storage Settings */}
              {(onToggleMemoryOnlyChat || onChangeLocalAutoCleanMinutes || onClearAllLocalHistory) && (
                <div className="bg-white rounded-2xl border border-[#E1E5E0] p-5 space-y-4">
                  <div>
                    <h3 className="text-sm font-bold text-[#111827]">聊天记录与隐私存储设置</h3>
                    <p className="text-xs text-[#5D6660] mt-0.5">
                      控制本机分布式消息及私聊记录的留存方式；私密频道仍按家庭规则由主节点加密保管。
                    </p>
                  </div>

                  {onToggleMemoryOnlyChat && (
                    <div className="rounded-xl border border-[#E1E5E0] bg-[#FAFBF9] p-3.5 flex items-center justify-between gap-3">
                      <div className="min-w-0">
                        <div className="text-xs font-bold text-[#111827]">
                          只用内存聊天（不落盘·下线即空）
                        </div>
                        <div className="text-[11px] text-[#5D6660] mt-0.5 leading-relaxed">
                          开启后普通频道与私聊仅保留在内存，退出登录、切换账号或下线后不保留任何记录。
                        </div>
                      </div>
                      <button
                        type="button"
                        role="switch"
                        aria-checked={memoryOnlyChat}
                        onClick={() => onToggleMemoryOnlyChat(!memoryOnlyChat)}
                        className={`relative w-11 h-6 rounded-full transition-colors shrink-0 ${
                          memoryOnlyChat ? 'bg-[#0F6E63]' : 'bg-[#CBD5E1]'
                        }`}
                      >
                        <span
                          className={`block w-5 h-5 rounded-full bg-white transition-transform ${
                            memoryOnlyChat ? 'translate-x-5.5' : 'translate-x-0.5'
                          }`}
                        />
                      </button>
                    </div>
                  )}

                  {onChangeLocalAutoCleanMinutes && (
                    <div className="space-y-2">
                      <div className="text-xs font-semibold text-[#111827]">定时自动清理本机记录</div>
                      <div className="flex flex-wrap gap-2">
                        {[
                          { min: 0, label: '关闭' },
                          { min: 15, label: '15分钟' },
                          { min: 60, label: '1小时' },
                          { min: 1440, label: '24小时' },
                          { min: 10080, label: '7天' },
                          { min: 43200, label: '30天' },
                        ].map((opt) => (
                          <button
                            key={opt.min}
                            type="button"
                            onClick={() => onChangeLocalAutoCleanMinutes(opt.min)}
                            className={`h-9 px-3 rounded-xl border text-xs font-semibold transition-colors ${
                              localAutoCleanMinutes === opt.min
                                ? 'bg-[#E3F3F0] border-[#0F6E63] text-[#0F6E63]'
                                : 'bg-[#FAFBF9] border-[#E1E5E0] text-[#5D6660] hover:border-[#0F6E63]'
                            }`}
                          >
                            {opt.label}
                          </button>
                        ))}
                      </div>
                    </div>
                  )}

                  {onClearAllLocalHistory && (
                    <button
                      type="button"
                      onClick={() => {
                        setConfirmClearLocalAll(true);
                        setShowHistorySettingsModal(true);
                      }}
                      className="h-10 px-4 rounded-xl border border-[#FECACA] bg-[#FEF2F2] hover:bg-[#FEE2E2] text-[#B91C1C] text-xs font-semibold inline-flex items-center gap-1.5 transition-colors"
                    >
                      <Trash2 className="w-3.5 h-3.5" />
                      立即清空本机全部分布式聊天记录
                    </button>
                  )}
                </div>
              )}

              {/* 6. Admin-only Domain Storage & Safari URL (Visible when authorized or admin) */}
              {(adminAuthorized || isAdmin) && (
                <>
                  <div className="bg-white rounded-2xl border border-[#E1E5E0] p-5 space-y-3">
                    <div className="flex flex-wrap items-center justify-between gap-2">
                      <div>
                        <h3 className="text-sm font-bold text-[#111827]">域名接收与加密兜底存储</h3>
                        <p className="text-xs text-[#5D6660] mt-0.5">
                          已缓存 {receivedFallbackDomains.length} 个主备 HTTPS 域名，主线失联自动探测切换。
                        </p>
                      </div>
                      <button
                        type="button"
                        onClick={() => {
                          const res = onProbeFallbackFailover();
                          setDomainNotice({ ok: res.ok, text: res.message });
                        }}
                        className="h-9 px-3 rounded-xl bg-[#0F6E63] text-white text-xs font-semibold inline-flex items-center gap-1.5 whitespace-nowrap"
                      >
                        <RefreshCw className="w-3.5 h-3.5" />
                        探测并切换兜底
                      </button>
                    </div>
                    {domainNotice && (
                      <div
                        className={`text-xs font-medium px-3 py-2 rounded-xl ${
                          domainNotice.ok ? 'bg-[#E3F3F0] text-[#0F6E63]' : 'bg-[#FEE2E2] text-[#B91C1C]'
                        }`}
                      >
                        {domainNotice.text}
                      </div>
                    )}
                    <div className="rounded-xl bg-[#FAFBF9] border border-[#E1E5E0] p-3 flex flex-wrap items-center justify-between gap-2">
                      <div className="min-w-0">
                        <div className="text-[11px] text-[#5D6660]">Apple iPhone Safari 免装网页入口</div>
                        <div className="font-mono text-xs font-bold text-[#111827] break-all">
                          {safariWebUrl}/
                        </div>
                      </div>
                      <button
                        type="button"
                        onClick={() => triggerCopy('safari-url', `${safariWebUrl}/`)}
                        className="px-3 h-8 rounded-lg bg-[#0F6E63] text-white text-xs font-semibold inline-flex items-center gap-1.5 whitespace-nowrap"
                      >
                        {copiedKey === 'safari-url' ? <Check className="w-3.5 h-3.5" /> : <Copy className="w-3.5 h-3.5" />}
                        {copiedKey === 'safari-url' ? '已复制 Safari 地址' : '复制 Safari 网址'}
                      </button>
                    </div>
                  </div>

                  {onChangeMemberPin && (
                    <form
                      onSubmit={(e) => {
                        e.preventDefault();
                        if (!currentPinInput) {
                          setPinChangeNotice({ ok: false, text: '请输入当前登录密码' });
                          return;
                        }
                        if (newPinInput.trim().length < 4) {
                          setPinChangeNotice({ ok: false, text: '新登录密码至少需要 4 位' });
                          return;
                        }
                        if (newPinInput !== confirmNewPinInput) {
                          setPinChangeNotice({ ok: false, text: '两次输入的新密码不一致' });
                          return;
                        }
                        const err = onChangeMemberPin(currentPinInput, newPinInput.trim());
                        if (err) {
                          setPinChangeNotice({ ok: false, text: err });
                          return;
                        }
                        setCurrentPinInput('');
                        setNewPinInput('');
                        setConfirmNewPinInput('');
                        setPinChangeNotice({ ok: true, text: '管理员密码已更新并同步本机账号凭证' });
                      }}
                      className="bg-white rounded-2xl border border-[#E1E5E0] p-5 space-y-3"
                    >
                      <h3 className="text-sm font-bold text-[#111827]">修改管理员密码</h3>
                      <div className="grid grid-cols-1 sm:grid-cols-3 gap-2.5">
                        <input
                          type="password"
                          value={currentPinInput}
                          onChange={(e) => setCurrentPinInput(e.target.value)}
                          placeholder="当前密码"
                          className="h-10 px-3.5 rounded-xl border border-[#E1E5E0] bg-[#FAFBF9] text-xs"
                        />
                        <input
                          type="password"
                          value={newPinInput}
                          onChange={(e) => setNewPinInput(e.target.value)}
                          placeholder="新密码（至少 4 位）"
                          className="h-10 px-3.5 rounded-xl border border-[#E1E5E0] bg-[#FAFBF9] text-xs"
                        />
                        <input
                          type="password"
                          value={confirmNewPinInput}
                          onChange={(e) => setConfirmNewPinInput(e.target.value)}
                          placeholder="确认新密码"
                          className="h-10 px-3.5 rounded-xl border border-[#E1E5E0] bg-[#FAFBF9] text-xs"
                        />
                      </div>
                      {pinChangeNotice && (
                        <div
                          className={`text-xs font-medium px-3 py-2 rounded-xl ${
                            pinChangeNotice.ok ? 'bg-[#E3F3F0] text-[#0F6E63]' : 'bg-[#FEE2E2] text-[#B91C1C]'
                          }`}
                        >
                          {pinChangeNotice.text}
                        </div>
                      )}
                      <button
                        type="submit"
                        className="h-9 px-4 rounded-xl bg-[#1E3A5F] hover:bg-[#162C49] text-white text-xs font-semibold transition-colors"
                      >
                        确认修改密码
                      </button>
                    </form>
                  )}
                </>
              )}
            </div>
          </div>
        )}

        {/* TAB 5: Admin Settings Console (Only rendered when Admin shell passes adminConsoleContent) */}
        {effectiveMemberTab === 'admin-console' && adminConsoleContent && (
          <div className="flex-1 min-w-0">
            {adminConsoleContent}
          </div>
        )}
      </div>

      {/* Mobile Bottom Navigation Bar */}
      <nav
        aria-label="移动端功能导航"
        className={`md:hidden fixed bottom-0 left-0 right-0 z-30 bg-white border-t border-[#E1E5E0] grid h-16 ${
          navItems.length === 5
            ? 'grid-cols-5'
            : navItems.length === 3
              ? 'grid-cols-3'
              : 'grid-cols-4'
        }`}
      >
        {navItems.map((item) => {
          const Icon = item.icon;
          const active = effectiveMemberTab === item.id;
          return (
            <button
              key={item.id}
              type="button"
              onClick={() => setMemberTab(item.id)}
              className={`flex flex-col items-center justify-center gap-1 text-[11px] font-semibold whitespace-nowrap ${
                active ? 'text-[#0F6E63]' : 'text-[#5D6660]'
              }`}
            >
              <Icon className="w-4 h-4" />
              <span>{item.label}</span>
            </button>
          );
        })}
      </nav>

      {/* Family Switcher Modal */}
      {showFamilySwitcherModal && (
        <div className="fixed inset-0 z-50 bg-black/40 flex items-center justify-center p-4">
          <div className="w-full max-w-sm bg-white rounded-2xl border border-[#E1E5E0] p-5 space-y-4">
            <h3 className="text-base font-bold text-[#111827]">切换家庭与账号</h3>
            <div className="divide-y divide-[#E1E5E0]">
              {orderedSavedAccounts.map((acc) => {
                const isCurrent = acc.accountKey === activeAccountKey && acc.loggedIn;
                const familyTitle = formatFamilyLabel(acc, savedAccounts);
                return (
                  <div key={acc.accountKey} className="py-2.5 flex items-center justify-between gap-2">
                    <button
                      type="button"
                      onClick={() => {
                        setShowFamilySwitcherModal(false);
                        if (acc.loggedIn) {
                          onSwitchSavedAccount(acc.accountKey);
                        } else {
                          setReloginTarget(acc);
                          setMode('connect');
                        }
                      }}
                      className="flex-1 text-left"
                    >
                      <div className={`text-sm font-semibold ${isCurrent ? 'text-[#0F6E63]' : 'text-[#111827]'}`}>
                        {familyTitle}
                      </div>
                      <div className="text-xs text-[#5D6660]">
                        {acc.displayName}
                        {acc.isAdmin ? ' · 管理员' : ''}
                      </div>
                    </button>
                    {isCurrent && <Check className="w-4 h-4 text-[#0F6E63]" />}
                  </div>
                );
              })}
            </div>
            <div className="flex justify-between items-center pt-1">
              <button
                type="button"
                onClick={() => setShowFamilySwitcherModal(false)}
                className="px-3 py-2 text-xs font-semibold text-[#5D6660]"
              >
                关闭
              </button>
              <button
                type="button"
                onClick={() => {
                  setShowFamilySwitcherModal(false);
                  setMode('connect');
                }}
                className="px-4 py-2 rounded-xl bg-[#0F6E63] hover:bg-[#0C5A50] text-white text-xs font-semibold inline-flex items-center gap-1.5 transition-colors"
              >
                <UserPlus className="w-3.5 h-3.5" />
                加入新家庭
              </button>
            </div>
          </div>
        </div>
      )}

      {/* Image Preview Modal */}
      {previewImageSrc && (
        <div
          className="fixed inset-0 z-50 bg-black/70 flex items-center justify-center p-4 select-none"
          onContextMenu={(e) => {
            if (!activeRoom?.isPrivate) e.preventDefault();
          }}
          onClick={() => setPreviewImageSrc(null)}
        >
          <div
            className="bg-white rounded-2xl p-3 max-w-lg w-full space-y-2"
            onClick={(e) => e.stopPropagation()}
          >
            {/* eslint-disable-next-line @next/next/no-img-element */}
            <img
              src={previewImageSrc}
              alt="图片预览"
              draggable={Boolean(activeRoom?.isPrivate && !activeRoom.id.startsWith('dm:'))}
              className="w-full max-h-[70vh] object-contain rounded-xl"
            />
            <div className="flex items-center justify-between gap-2">
              <span className="text-[11px] text-[#5D6660]">
                {!activeRoom?.isPrivate ? '分布式聊天受防截屏与禁止下载保护' : ''}
              </span>
              <button
                type="button"
                onClick={() => setPreviewImageSrc(null)}
                className="px-4 py-1.5 rounded-xl bg-[#0F6E63] hover:bg-[#0C5A50] text-white text-xs font-semibold transition-colors"
              >
                关闭
              </button>
            </div>
          </div>
        </div>
      )}

      {/* Wipe Distributed / DM Chat Confirmation Modal */}
      {confirmWipeRoom && onWipeRoomMessages && (
        <div className="fixed inset-0 z-50 bg-black/45 flex items-center justify-center p-4">
          <div className="w-full max-w-sm bg-white rounded-2xl border border-[#E1E5E0] p-5 space-y-4">
            <div className="space-y-1.5">
              <h3 className="text-base font-bold text-[#111827]">
                {confirmWipeRoom.id.startsWith('dm:')
                  ? `删除「${confirmWipeRoom.name}」双方聊天记录？`
                  : `清理我在「${confirmWipeRoom.name}」的聊天记录？`}
              </h3>
              <p className="text-xs text-[#5D6660] leading-relaxed">
                {confirmWipeRoom.id.startsWith('dm:')
                  ? '确定删除后，你与对方双方的本地设备及视图都将同步清空该私聊对话记录，且不可恢复。'
                  : '确定清理后，你在该频道发送过的消息将被彻底撤回清理，所有其他成员设备也将同步不可见你的历史发言。'}
              </p>
            </div>
            <div className="flex justify-end gap-2">
              <button
                type="button"
                onClick={() => setConfirmWipeRoom(null)}
                className="px-4 py-2 rounded-xl border border-[#E1E5E0] text-xs font-semibold text-[#5D6660]"
              >
                取消
              </button>
              <button
                type="button"
                onClick={() => {
                  const targetId = confirmWipeRoom.id;
                  const isDm = targetId.startsWith('dm:');
                  onWipeRoomMessages(targetId);
                  setConfirmWipeRoom(null);
                  showTempVoiceHint(
                    isDm ? '已删除双方该私聊全部聊天记录' : '已清理你的历史发言并同步撤销其他成员可见记录'
                  );
                }}
                className="px-4 py-2 rounded-xl bg-[#B91C1C] hover:bg-[#991B1B] text-white text-xs font-semibold"
              >
                确认删除
              </button>
            </div>
          </div>
        </div>
      )}
      {/* Member Change Password Modal (when Domains & Me tab is hidden on member app) */}
      {showChangePinModal && onChangeMemberPin && (
        <div className="fixed inset-0 z-50 bg-black/45 flex items-center justify-center p-4">
          <form
            onSubmit={(e) => {
              e.preventDefault();
              if (!currentPinInput) {
                setPinChangeNotice({ ok: false, text: '请输入当前登录密码' });
                return;
              }
              if (newPinInput.trim().length < 4) {
                setPinChangeNotice({ ok: false, text: '新登录密码至少需要 4 位' });
                return;
              }
              if (newPinInput !== confirmNewPinInput) {
                setPinChangeNotice({ ok: false, text: '两次输入的新密码不一致' });
                return;
              }
              const err = onChangeMemberPin(currentPinInput, newPinInput.trim());
              if (err) {
                setPinChangeNotice({ ok: false, text: err });
                return;
              }
              setCurrentPinInput('');
              setNewPinInput('');
              setConfirmNewPinInput('');
              setPinChangeNotice({ ok: true, text: '登录密码已更新并同步本机账号凭证' });
            }}
            className="w-full max-w-sm bg-white rounded-2xl border border-[#E1E5E0] p-5 space-y-3"
          >
            <div className="flex items-center justify-between">
              <h3 className="text-base font-bold text-[#111827]">
                {memberOnlyMode ? '修改本机应用锁密码' : '修改登录密码'}
              </h3>
              <button
                type="button"
                onClick={() => setShowChangePinModal(false)}
                className="p-1.5 rounded-lg text-[#5D6660] hover:bg-[#F0F2EE]"
              >
                <X className="w-4 h-4" />
              </button>
            </div>
            <p className="text-xs text-[#5D6660]">
              {memberOnlyMode
                ? '更新本机防偷看应用锁密码，仅保存在本机。'
                : '更新当前账号登录密码，退出重登时将使用新密码校验。'}
            </p>
            <div className="space-y-2.5">
              <input
                type="password"
                value={currentPinInput}
                onChange={(e) => setCurrentPinInput(e.target.value)}
                placeholder={memberOnlyMode ? '当前应用锁密码' : '当前登录密码'}
                className="w-full h-10 px-3.5 rounded-xl border border-[#E1E5E0] bg-[#FAFBF9] text-xs"
              />
              <input
                type="password"
                value={newPinInput}
                onChange={(e) => setNewPinInput(e.target.value)}
                placeholder="新密码（至少 4 位）"
                className="w-full h-10 px-3.5 rounded-xl border border-[#E1E5E0] bg-[#FAFBF9] text-xs"
              />
              <input
                type="password"
                value={confirmNewPinInput}
                onChange={(e) => setConfirmNewPinInput(e.target.value)}
                placeholder="确认新密码"
                className="w-full h-10 px-3.5 rounded-xl border border-[#E1E5E0] bg-[#FAFBF9] text-xs"
              />
            </div>
            {pinChangeNotice && (
              <div
                className={`text-xs font-medium px-3 py-2 rounded-xl ${
                  pinChangeNotice.ok ? 'bg-[#E3F3F0] text-[#0F6E63]' : 'bg-[#FEE2E2] text-[#B91C1C]'
                }`}
              >
                {pinChangeNotice.text}
              </div>
            )}
            <div className="flex justify-end gap-2 pt-1">
              <button
                type="button"
                onClick={() => setShowChangePinModal(false)}
                className="px-3 py-2 text-xs font-semibold text-[#5D6660]"
              >
                关闭
              </button>
              <button
                type="submit"
                className="px-4 py-2 rounded-xl bg-[#0F6E63] hover:bg-[#0C5A50] text-white text-xs font-semibold transition-colors"
              >
                确认修改
              </button>
            </div>
          </form>
        </div>
      )}
      {/* Mid-Call Invite Contacts Modal */}
      {showInviteModal && (
        <div className="fixed inset-0 z-50 bg-black/45 flex items-center justify-center p-4">
          <div className="w-full max-w-md bg-white rounded-2xl border border-[#E1E5E0] p-5 space-y-3">
            <div className="flex items-center justify-between">
              <h3 className="text-base font-bold text-[#111827]">邀请联系人加入多人视频</h3>
              <button
                type="button"
                onClick={() => setShowInviteModal(false)}
                className="p-1.5 rounded-lg text-[#5D6660] hover:bg-[#F0F2EE]"
              >
                <X className="w-4 h-4" />
              </button>
            </div>
            <div className="relative">
              <Search className="w-4 h-4 text-[#5D6660] absolute left-3 top-1/2 -translate-y-1/2" />
              <input
                type="text"
                value={inviteModalSearch}
                onChange={(e) => setInviteModalSearch(e.target.value)}
                placeholder="搜索姓名或角色..."
                className="w-full h-9 pl-9 pr-3 rounded-xl border border-[#E1E5E0] bg-[#FAFBF9] text-xs"
              />
            </div>
            {(() => {
              const activeIds = new Set(videoParticipants.map((p) => p.id));
              const q = inviteModalSearch.trim().toLowerCase();
              const candidates = members
                .filter((m) => m.id !== currentUser?.id && m.id !== AI_SENDER_ID && !activeIds.has(m.id))
                .filter(
                  (m) =>
                    !q ||
                    m.displayName.toLowerCase().includes(q) ||
                    m.roleLabel.toLowerCase().includes(q)
                );
              return candidates.length === 0 ? (
                <div className="py-6 text-center text-xs text-[#5D6660]">
                  没有可额外邀请的联系人
                </div>
              ) : (
                <div className="max-h-56 overflow-y-auto divide-y divide-[#E1E5E0] border border-[#E1E5E0] rounded-xl">
                  {candidates.map((m) => {
                    const checked = inviteModalSelection.includes(m.id);
                    const toggle = () =>
                      setInviteModalSelection((prev) =>
                        prev.includes(m.id) ? prev.filter((id) => id !== m.id) : [...prev, m.id]
                      );
                    return (
                      <div
                        key={m.id}
                        onClick={toggle}
                        className={`px-3 py-2.5 flex items-center gap-2.5 cursor-pointer ${
                          checked ? 'bg-[#E3F3F0]/70' : 'hover:bg-[#FAFBF9]'
                        }`}
                      >
                        <input
                          type="checkbox"
                          checked={checked}
                          onChange={toggle}
                          onClick={(e) => e.stopPropagation()}
                          className="w-4 h-4 accent-[#0F6E63]"
                        />
                        <div className="min-w-0 flex-1">
                          <div className="text-xs font-bold text-[#111827] truncate">{m.displayName}</div>
                          <div className="text-[11px] text-[#5D6660]">
                            {m.roleLabel} · {m.online ? '在线' : '离线'}
                          </div>
                        </div>
                      </div>
                    );
                  })}
                </div>
              );
            })()}
            <div className="flex justify-end gap-2 pt-1">
              <button
                type="button"
                onClick={() => setShowInviteModal(false)}
                className="px-3 py-2 text-xs font-semibold text-[#5D6660]"
              >
                取消
              </button>
              <button
                type="button"
                disabled={inviteModalSelection.length === 0}
                onClick={() => {
                  onInviteVideoMembers?.(inviteModalSelection);
                  showTempVoiceHint(`已邀请 ${inviteModalSelection.length} 位联系人加入视频通话`);
                  setShowInviteModal(false);
                }}
                className="px-4 py-2 rounded-xl bg-[#0F6E63] hover:bg-[#0C5A50] disabled:opacity-45 text-white text-xs font-semibold"
              >
                发送邀请 ({inviteModalSelection.length})
              </button>
            </div>
          </div>
        </div>
      )}

      {/* 1-to-1 Voice / Video Call Modal */}
      {activeOneToOneCall && (
        <div className="fixed inset-0 z-50 bg-[#0B111E]/95 flex flex-col items-center justify-between p-6 text-white">
          <div className="text-center space-y-1 pt-4">
            <div className="text-xs text-[#5EEAD4] font-semibold">
              {activeOneToOneCall.mediaType === 'video' ? '端对端加密一对一视频通话' : '端对端加密一对一语音通话'}
            </div>
            <div className="text-xl font-bold">{activeOneToOneCall.peer.displayName}</div>
            <div className="text-xs text-[#94A3B8] font-mono tabular-nums">
              {activeOneToOneCall.peer.roleLabel} · {formatDurationClock(activeOneToOneCall.durationSeconds)}
            </div>
          </div>

          <div className="relative w-full max-w-md aspect-[4/3] rounded-2xl bg-[#1E293B] border border-[#334155] flex flex-col items-center justify-center overflow-hidden">
            {activeOneToOneCall.mediaType === 'video' ? (
              <LiveRemoteVideoCanvas
                peerId={activeOneToOneCall.peer.id}
                displayName={activeOneToOneCall.peer.displayName}
                roleLabel={activeOneToOneCall.peer.roleLabel}
                getSelfInstanceId={() => previewInstanceIdRef.current}
              />
            ) : (
              <>
                <div className="w-20 h-20 rounded-3xl bg-[#0F6E63] text-white text-2xl font-bold flex items-center justify-center">
                  {activeOneToOneCall.peer.displayName.slice(0, 1)}
                </div>
                <div className="text-xs text-[#CBD5E1] mt-3">
                  已启用 WebRTC P2P 加密语音通道
                </div>
              </>
            )}

            {activeOneToOneCall.mediaType === 'video' && !activeOneToOneCall.camOff && localPreviewActive && (
              <div className="absolute bottom-3 right-3 w-28 h-20 rounded-xl overflow-hidden border border-[#5EEAD4] bg-black">
                <video
                  ref={localVideoRef}
                  autoPlay
                  playsInline
                  muted
                  className="w-full h-full object-cover"
                />
              </div>
            )}
          </div>

          <div className="flex items-center gap-3 pb-4">
            <button
              type="button"
              onClick={() =>
                setActiveOneToOneCall((prev) =>
                  prev ? { ...prev, micMuted: !prev.micMuted } : null
                )
              }
              className={`h-11 px-4 rounded-xl text-xs font-semibold inline-flex items-center gap-1.5 ${
                activeOneToOneCall.micMuted
                  ? 'bg-[#334155] text-[#FCA5A5]'
                  : 'bg-[#1E293B] border border-[#334155] text-white'
              }`}
            >
              {activeOneToOneCall.micMuted ? <MicOff className="w-4 h-4" /> : <Mic className="w-4 h-4" />}
              {activeOneToOneCall.micMuted ? '已静音' : '麦克风'}
            </button>

            {activeOneToOneCall.mediaType === 'video' && (
              <button
                type="button"
                onClick={() =>
                  setActiveOneToOneCall((prev) =>
                    prev ? { ...prev, camOff: !prev.camOff } : null
                  )
                }
                className={`h-11 px-4 rounded-xl text-xs font-semibold inline-flex items-center gap-1.5 ${
                  activeOneToOneCall.camOff
                    ? 'bg-[#334155] text-[#FCA5A5]'
                    : 'bg-[#1E293B] border border-[#334155] text-white'
                }`}
              >
                {activeOneToOneCall.camOff ? <VideoOff className="w-4 h-4" /> : <Video className="w-4 h-4" />}
                {activeOneToOneCall.camOff ? '镜头已关' : '摄像头'}
              </button>
            )}

            <button
              type="button"
              onClick={() => setActiveOneToOneCall(null)}
              className="h-11 px-5 rounded-xl bg-[#DC2626] hover:bg-[#B91C1C] text-white text-xs font-semibold inline-flex items-center gap-1.5"
            >
              <PhoneOff className="w-4 h-4" />
              挂断
            </button>
          </div>
        </div>
      )}

      {/* Member Chat History & Privacy Settings Modal */}
      {showHistorySettingsModal && (
        <div className="fixed inset-0 z-50 bg-black/45 flex items-center justify-center p-4">
          <div className="w-full max-w-md bg-white rounded-2xl border border-[#E1E5E0] p-5 space-y-4">
            <div className="flex items-center justify-between gap-2">
              <div className="flex items-center gap-2">
                <SlidersHorizontal className="w-4 h-4 text-[#0F6E63]" />
                <h3 className="text-base font-bold text-[#111827]">聊天记录与隐私存储设置</h3>
              </div>
              <button
                type="button"
                onClick={() => {
                  setShowHistorySettingsModal(false);
                  setConfirmClearLocalAll(false);
                }}
                className="p-1.5 rounded-lg text-[#5D6660] hover:bg-[#F0F2EE]"
              >
                <X className="w-4 h-4" />
              </button>
            </div>

            {onToggleMemoryOnlyChat && (
              <div className="rounded-xl border border-[#E1E5E0] bg-[#FAFBF9] p-3.5 flex items-center justify-between gap-3">
                <div className="min-w-0">
                  <div className="text-xs font-bold text-[#111827]">
                    只用内存聊天（不落盘·下线即空）
                  </div>
                  <div className="text-[11px] text-[#5D6660] mt-0.5 leading-relaxed">
                    开启后普通频道与私聊仅保留在内存，退出或下线后不保留任何记录（管理端私密频道除外）。
                  </div>
                </div>
                <button
                  type="button"
                  role="switch"
                  aria-checked={memoryOnlyChat}
                  onClick={() => {
                    const next = !memoryOnlyChat;
                    onToggleMemoryOnlyChat(next);
                    setHistoryPolicyNotice(
                      next
                        ? '已开启仅内存聊天：本机已停止落盘，下线或退出即清空全部记录'
                        : '已关闭仅内存聊天：新收发分布式消息将按常规本地加密保存'
                    );
                  }}
                  className={`relative w-11 h-6 rounded-full transition-colors shrink-0 ${
                    memoryOnlyChat ? 'bg-[#0F6E63]' : 'bg-[#CBD5E1]'
                  }`}
                >
                  <span
                    className={`block w-5 h-5 rounded-full bg-white transition-transform ${
                      memoryOnlyChat ? 'translate-x-5.5' : 'translate-x-0.5'
                    }`}
                  />
                </button>
              </div>
            )}

            {onChangeLocalAutoCleanMinutes && (
              <div className="space-y-2">
                <div className="text-xs font-semibold text-[#111827]">定时自动清理本机记录</div>
                <div className="grid grid-cols-3 gap-2">
                  {[
                    { min: 0, label: '关闭' },
                    { min: 15, label: '15分钟' },
                    { min: 60, label: '1小时' },
                    { min: 1440, label: '24小时' },
                    { min: 10080, label: '7天' },
                    { min: 43200, label: '30天' },
                  ].map((opt) => (
                    <button
                      key={opt.min}
                      type="button"
                      onClick={() => {
                        onChangeLocalAutoCleanMinutes(opt.min);
                        setHistoryPolicyNotice(
                          opt.min === 0
                            ? '已关闭定时自动清理'
                            : `已开启定时清理：自动清除超过 ${opt.label} 的本机聊天记录`
                        );
                      }}
                      className={`h-10 px-3 rounded-xl border text-xs font-semibold transition-colors ${
                        localAutoCleanMinutes === opt.min
                          ? 'bg-[#E3F3F0] border-[#0F6E63] text-[#0F6E63]'
                          : 'bg-[#FAFBF9] border-[#E1E5E0] text-[#5D6660] hover:border-[#0F6E63]'
                      }`}
                    >
                      {opt.label}
                    </button>
                  ))}
                </div>
                <div className="text-[11px] text-[#5D6660]">
                  当前策略：{memoryOnlyChat ? '仅内存无痕模式' : '本机加密存储'}
                  {localAutoCleanMinutes > 0
                    ? ` · 自动清理超过 ${formatClientRetentionLabel(localAutoCleanMinutes)} 的消息`
                    : ''}
                </div>
              </div>
            )}

            {historyPolicyNotice && (
              <div className="text-xs font-medium px-3 py-2 rounded-xl bg-[#E3F3F0] text-[#0F6E63]">
                {historyPolicyNotice}
              </div>
            )}

            {onClearAllLocalHistory && (
              <div className="border-t border-[#E1E5E0] pt-3 space-y-2">
                {!confirmClearLocalAll ? (
                  <button
                    type="button"
                    onClick={() => setConfirmClearLocalAll(true)}
                    className="w-full h-11 rounded-xl border border-[#FECACA] bg-[#FEF2F2] hover:bg-[#FEE2E2] text-[#B91C1C] text-xs font-semibold inline-flex items-center justify-center gap-1.5 transition-colors"
                  >
                    <Trash2 className="w-3.5 h-3.5" />
                    立即清空本机全部分布式聊天记录
                  </button>
                ) : (
                  <div className="rounded-xl border border-[#FECACA] bg-[#FEF2F2] p-3 space-y-2.5">
                    <div className="text-xs font-semibold text-[#991B1B]">
                      确认清空本机所有普通频道与私聊历史？（不影响管理端私密频道服务器记录）
                    </div>
                    <div className="flex gap-2">
                      <button
                        type="button"
                        onClick={() => setConfirmClearLocalAll(false)}
                        className="flex-1 h-9 rounded-lg border border-[#E1E5E0] bg-white text-xs font-semibold text-[#5D6660]"
                      >
                        取消
                      </button>
                      <button
                        type="button"
                        onClick={() => {
                          onClearAllLocalHistory();
                          setConfirmClearLocalAll(false);
                          setHistoryPolicyNotice('已彻底清空本机分布式聊天记录与缓存');
                        }}
                        className="flex-1 h-9 rounded-lg bg-[#B91C1C] hover:bg-[#991B1B] text-white text-xs font-semibold"
                      >
                        确认清空
                      </button>
                    </div>
                  </div>
                )}
              </div>
            )}
          </div>
        </div>
      )}
      {/* OTP Self-Hosted Network Authorization Modal */}
      {showOtpModal && onVerifyAdminOtp && (
        <div className="fixed inset-0 z-50 bg-black/45 flex items-center justify-center p-4">
          <form
            onSubmit={(e) => {
              e.preventDefault();
              setOtpError(null);
              const res = onVerifyAdminOtp(otpCodeInput, otpVerifyUrlInput);
              if (!res.ok) {
                setOtpError(res.error);
                return;
              }
              setShowOtpModal(false);
              setOtpCodeInput('');
              onOpenSelfHostedConsole?.();
            }}
            className="w-full max-w-md bg-white rounded-2xl border border-[#E1E5E0] p-5 space-y-4"
          >
            <div className="flex items-center justify-between gap-2">
              <div className="flex items-center gap-2">
                <ShieldCheck className="w-5 h-5 text-[#1E3A5F]" />
                <h3 className="text-base font-bold text-[#111827]">授权自建网络 · 验证口令码</h3>
              </div>
              <button
                type="button"
                onClick={() => setShowOtpModal(false)}
                className="p-1.5 rounded-lg text-[#5D6660] hover:bg-[#F0F2EE]"
              >
                <X className="w-4 h-4" />
              </button>
            </div>
            <p className="text-xs text-[#5D6660] leading-relaxed">
              输入一次性管理员授权口令以激活本机主节点与自建网络管理中心。验证通过并核销后，即可配置域名、Tunnel、签发成员 HC2 授权码及主备协同。
            </p>
            <input
              type="text"
              value={otpCodeInput}
              onChange={(e) => {
                setOtpCodeInput(e.target.value);
                setOtpError(null);
              }}
              placeholder="输入一次性管理员授权口令"
              className="w-full h-11 px-3.5 rounded-xl border border-[#E1E5E0] bg-[#FAFBF9] text-sm font-mono focus:outline-none focus:border-[#0F6E63]"
            />
            <div className="flex items-center justify-between gap-2 text-[11px] text-[#5D6660]">
              <div className="flex items-center gap-2 flex-wrap">
                <span>演示口令：</span>
                <button
                  type="button"
                  onClick={() => {
                    setOtpCodeInput('HEARTH-2026-CODE-0001');
                    setOtpError(null);
                  }}
                  className="font-mono hover:text-[#0F6E63] hover:underline"
                >
                  0001
                </button>
                <span aria-hidden="true">·</span>
                <button
                  type="button"
                  onClick={() => {
                    setOtpCodeInput('HEARTH-2026-CODE-0002');
                    setOtpError(null);
                  }}
                  className="font-mono hover:text-[#0F6E63] hover:underline"
                >
                  0002
                </button>
                <span aria-hidden="true">·</span>
                <button
                  type="button"
                  onClick={() => {
                    setOtpCodeInput('USED-DEMO-CODE-999');
                    setOtpError(null);
                  }}
                  className="font-mono hover:text-[#B91C1C] hover:underline"
                >
                  已用码
                </button>
              </div>
              <button
                type="button"
                onClick={() => setShowOtpUrlField((v) => !v)}
                className="hover:text-[#111827] whitespace-nowrap"
              >
                {showOtpUrlField ? '收起地址' : '校验地址'}
              </button>
            </div>
            {showOtpUrlField && (
              <input
                type="text"
                value={otpVerifyUrlInput}
                onChange={(e) => setOtpVerifyUrlInput(e.target.value)}
                placeholder="https://v0v0.cc.cd"
                className="w-full h-10 px-3 rounded-xl border border-[#E1E5E0] bg-[#FAFBF9] text-xs font-mono"
              />
            )}
            {otpError && (
              <div className="text-xs font-medium text-[#B91C1C] bg-[#FEE2E2] rounded-xl px-3 py-2">
                {otpError}
              </div>
            )}
            <div className="flex justify-end gap-2 pt-1">
              <button
                type="button"
                onClick={() => setShowOtpModal(false)}
                className="px-4 py-2 text-xs font-semibold text-[#5D6660]"
              >
                取消
              </button>
              <button
                type="submit"
                className="px-4 py-2 rounded-xl bg-[#1E3A5F] hover:bg-[#162C49] text-white text-xs font-semibold transition-colors"
              >
                验证口令并进入管理中心
              </button>
            </div>
          </form>
        </div>
      )}

      {/* App Lock Gate Modal before Entering Self-Hosted Admin Console */}
      {showAdminPinGateModal && onUnlockAppLock && (
        <div className="fixed inset-0 z-50 bg-black/45 flex items-center justify-center p-4">
          <form
            onSubmit={(e) => {
              e.preventDefault();
              const err = onUnlockAppLock(adminPinGateInput);
              if (err) {
                setAdminPinGateError(err);
                return;
              }
              setShowAdminPinGateModal(false);
              setAdminPinGateInput('');
              setAdminPinGateError(null);
              onOpenSelfHostedConsole?.();
            }}
            className="w-full max-w-sm bg-white rounded-2xl border border-[#E1E5E0] p-5 space-y-4"
          >
            <h3 className="text-base font-bold text-[#111827]">验证本机应用锁</h3>
            <p className="text-xs text-[#5D6660]">
              当前已开启本机应用锁，请输入应用锁密码以进入「授权自建网络管理中心」。
            </p>
            <input
              type="password"
              value={adminPinGateInput}
              onChange={(e) => {
                setAdminPinGateInput(e.target.value);
                setAdminPinGateError(null);
              }}
              placeholder="输入应用锁密码（演示默认 1234）"
              className="w-full h-11 px-3.5 rounded-xl border border-[#E1E5E0] bg-[#FAFBF9] text-sm"
            />
            {adminPinGateError && <div className="text-xs text-[#B91C1C]">{adminPinGateError}</div>}
            <div className="flex justify-end gap-2">
              <button
                type="button"
                onClick={() => setShowAdminPinGateModal(false)}
                className="px-4 py-2 text-xs font-semibold text-[#5D6660]"
              >
                取消
              </button>
              <button
                type="submit"
                className="px-4 py-2 rounded-xl bg-[#0F6E63] text-white text-xs font-semibold"
              >
                确认进入
              </button>
            </div>
          </form>
        </div>
      )}

      {/* Confirm Disable App Lock Modal */}
      {showDisableAppLockModal && onDisableAppLock && (
        <div className="fixed inset-0 z-50 bg-black/45 flex items-center justify-center p-4">
          <form
            onSubmit={(e) => {
              e.preventDefault();
              const err = onDisableAppLock(disableAppLockPin);
              if (err) {
                setDisableAppLockError(err);
                return;
              }
              setShowDisableAppLockModal(false);
              setDisableAppLockPin('');
              setDisableAppLockError(null);
              setAppLockNotice({ ok: true, text: '已关闭本机应用锁' });
            }}
            className="w-full max-w-sm bg-white rounded-2xl border border-[#E1E5E0] p-5 space-y-4"
          >
            <h3 className="text-base font-bold text-[#111827]">关闭本机应用锁</h3>
            <p className="text-xs text-[#5D6660]">
              验证当前应用锁密码后即可关闭，下次打开应用与进入管理中心将不再要求密码。
            </p>
            <input
              type="password"
              value={disableAppLockPin}
              onChange={(e) => {
                setDisableAppLockPin(e.target.value);
                setDisableAppLockError(null);
              }}
              placeholder="当前应用锁密码"
              className="w-full h-11 px-3.5 rounded-xl border border-[#E1E5E0] bg-[#FAFBF9] text-sm"
            />
            {disableAppLockError && <div className="text-xs text-[#B91C1C]">{disableAppLockError}</div>}
            <div className="flex justify-end gap-2">
              <button
                type="button"
                onClick={() => setShowDisableAppLockModal(false)}
                className="px-4 py-2 text-xs font-semibold text-[#5D6660]"
              >
                取消
              </button>
              <button
                type="submit"
                className="px-4 py-2 rounded-xl bg-[#B91C1C] text-white text-xs font-semibold"
              >
                确认关闭
              </button>
            </div>
          </form>
        </div>
      )}
    </div>
  );
}
