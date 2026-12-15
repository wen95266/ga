'use client';

import { useEffect, useState } from 'react';
import {
  AlertTriangle,
  ArrowLeftRight,
  BookOpen,
  Check,
  CheckCircle2,
  Clock,
  Cloud,
  Copy,
  Download,
  Eye,
  EyeOff,
  FileDown,
  FolderOpen,
  Globe,
  Image as ImageIcon,
  KeyRound,
  Lock,
  MessageSquare,
  Network,
  Play,
  Settings,
  ShieldCheck,
  SlidersHorizontal,
  Sparkles,
  Square,
  Trash2,
  UserMinus,
  X,
} from 'lucide-react';
import type {
  AdminRole,
  ChatMessage,
  ChatRoom,
  FamilyMember,
  IssuedHc2Code,
  ServerState,
  TailscaleDevice,
} from './FrontendChatView';

export interface ConsoleAdminState {
  configured: boolean;
  unlocked: boolean;
  hasPassword: boolean;
  username: string;
  displayName: string;
  error: string | null;
}

type AdminSettingSectionId = 'domains' | 'access' | 'mesh' | 'ai' | 'cleanup';
type FormType = 'BILL' | 'TODO' | 'CHAT_SUMMARY';

interface AdminSettingMeta {
  id: AdminSettingSectionId;
  index: string;
  title: string;
  subtitle: string;
  icon: typeof Globe;
}

const ADMIN_SETTING_SECTIONS: AdminSettingMeta[] = [
  {
    id: 'domains',
    index: '01',
    title: '域名与兜底策略',
    subtitle: '隧道配置、主备域名下发与接入链路',
    icon: Globe,
  },
  {
    id: 'access',
    index: '02',
    title: '管理员与成员授权',
    subtitle: '本机口令、白名单与单次 HC2 签发',
    icon: KeyRound,
  },
  {
    id: 'mesh',
    index: '03',
    title: '主备协同与节点管理',
    subtitle: 'HCA1 主备同步、ACL 下发与踢人',
    icon: Network,
  },
  {
    id: 'ai',
    index: '04',
    title: '离线 AI 与表单提取',
    subtitle: '端侧模型中心与账单待办 CSV 归档',
    icon: Sparkles,
  },
  {
    id: 'cleanup',
    index: '05',
    title: '记录清理与定时策略',
    subtitle: '各频道消息清理与过期自动删除',
    icon: Trash2,
  },
];

const AUTO_CLEAN_OPTIONS: Array<{ days: number; label: string; desc: string }> = [
  { days: 0, label: '关闭定时清理', desc: '保留全部聊天记录，仅手动按需清理' },
  { days: 1, label: '每 1 天自动清理', desc: '仅保留最近 24 小时内的消息记录' },
  { days: 3, label: '每 3 天自动清理', desc: '自动清除 3 天前的历史消息' },
  { days: 7, label: '每 7 天自动清理', desc: '自动清除 7 天前的历史消息' },
  { days: 30, label: '每 30 天自动清理', desc: '自动清除 30 天前的历史消息' },
];

function formatAutoCleanLabel(days?: number): string {
  if (!days || days <= 0) return '定时清理：未开启';
  return `定时清理：每 ${days} 天自动清除`;
}

interface OfflineModelSpec {
  id: string;
  name: string;
  fileName: string;
  sizeMb: number;
  minRamGb: number;
  tier: 'low' | 'medium' | 'high';
  paramBadge: string;
  summary: string;
  highlights: string;
}

interface ExtractedForm {
  id: string;
  title: string;
  csvContent: string;
  modelUsed: string;
}

const OFFLINE_MODELS: OfflineModelSpec[] = [
  {
    id: 'gemma-3-1b-int4',
    name: 'Gemma-3 1B Int4（轻量极速版）',
    fileName: 'gemma3-1b-it-int4.task',
    sizeMb: 554,
    minRamGb: 4,
    tier: 'low',
    paramBadge: '1B 参数 · Int4',
    summary: '体积小、加载仅需数秒，适合 4GB 入门机快速提取买菜小票与日常采购清单。',
    highlights: '低内存占用 · 极速冷启动 · 基础账单与短消息待办整理',
  },
  {
    id: 'qwen2.5-1.5b-int4',
    name: 'Qwen2.5 1.5B Int4（中文均衡版）',
    fileName: 'Qwen2.5-1.5B-Instruct_multi-prefill-seq_q8_ekv1280.task',
    sizeMb: 980,
    minRamGb: 6,
    tier: 'medium',
    paramBadge: '1.5B 参数 · Int4',
    summary: '专为中文语义优化，外卖/商超票据金额分类及家庭群聊纪要准确率高，6-8GB 手机首选。',
    highlights: '中文语义强 · 账单分类精准 · 速度与准确度兼顾',
  },
  {
    id: 'gemma-2-2b-int4',
    name: 'Gemma-2 2B Int4（长文本增强版）',
    fileName: 'gemma2-2b-it-cpu-int4.bin',
    sizeMb: 1350,
    minRamGb: 8,
    tier: 'medium',
    paramBadge: '2B 参数 · Int4',
    summary: '推理更稳定，适合一次导入多段家庭对话、水电物业复合账单做结构化归档。',
    highlights: '多行复合票据 · 结构化 JSON 输出稳定 · 适合 8GB 机型',
  },
  {
    id: 'qwen2.5-3b-int4',
    name: 'Qwen2.5 3B Int4（旗舰中文版）',
    fileName: 'Qwen2.5-3B-Instruct_multi-prefill-seq_q8_ekv1280.task',
    sizeMb: 2100,
    minRamGb: 12,
    tier: 'high',
    paramBadge: '3B 参数 · Int4',
    summary: '端侧最高中文理解精度，支持复杂长聊天上下文提炼与精细多列账目拆解。',
    highlights: '复杂长对话总结 · 高精度多列账单 · 适合 12GB+ 旗舰机',
  },
];

const SAMPLE_BILL_TEXT = `永辉超市(滨江店) 2026-12-10
精选猪肋排 58.60元
有机西兰花 9.80元
鲜果礼盒 2盒 45.00元
家用燃气费代缴 120.00元`;

function stripCsvFence(raw: string): string {
  return raw
    .replace(/^```(?:csv)?\s*/i, '')
    .replace(/\s*```$/i, '')
    .trim();
}

function normalizeHttpsDomainInput(raw: string): string | null {
  const trimmed = raw.trim().replace(/\/+$/, '');
  if (!trimmed || /^http:\/\//i.test(trimmed)) return null;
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

interface BackendServerViewProps {
  server: ServerState;
  rooms: ChatRoom[];
  messages: ChatMessage[];
  members?: FamilyMember[];
  consoleAdmin: ConsoleAdminState;
  otpVerifyUrl?: string;
  familyOptions?: Array<{ key: string; label: string }>;
  selectedFamilyKey?: string;
  onSelectFamilyKey?: (key: string) => void;
  adminRole?: AdminRole;
  onChangeAdminRole?: (role: AdminRole) => void;
  hca1SyncCode?: string;
  onImportHca1SyncCode?: (code: string) => { ok: true; message: string } | { ok: false; error: string };
  aclPushed?: boolean;
  onPushAclPolicy?: (tailnet: string) => void;
  issuedHc2Codes?: IssuedHc2Code[];
  onMintHc2Code?: (memberLabel: string) => void;
  tsnetDevices?: TailscaleDevice[];
  newDeviceAlert?: { hostname: string; ip: string; code: string } | null;
  onDismissNewDeviceAlert?: () => void;
  onKickDevice?: (deviceId: string) => void;
  simulatedPrimaryDown?: boolean;
  onToggleSimulatedPrimaryDown?: (down: boolean) => void;
  simulatedStandbyDown?: boolean;
  onToggleSimulatedStandbyDown?: (down: boolean) => void;
  standbyBufferedCount?: number;
  p2pOutboxCount?: number;
  lastFailbackReport?: string | null;
  onSaveFallbackDomains?: (domains: string[]) => string | null;
  onActivateWithPasscode: (params: {
    passcode: string;
    otpVerifyUrl?: string;
  }) => void;
  onSaveLocalAdmin: (params: {
    adminAccount: string;
    displayName: string;
    password: string;
    confirmPassword: string;
  }) => string | null;
  onLoginConsoleAdmin: (account: string, password: string) => void;
  onLockConsole: () => void;
  onSaveTunnelConfig: (token: string, domain: string, familyName: string) => string | null;
  onStopTunnel: () => void;
  onRevokeAuthorizedPhone: (phone: string) => void;
  onUpdateRoomConfig?: (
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
  onClearRoomMessages: (roomId: string) => void;
  onClearAllMessages: () => void;
  onSetRoomAutoClean: (roomId: string, days: number) => void;
  onCopyToClipboard: (text: string) => void;
  embedded?: boolean;
  onToggleRegistrationLock?: (locked: boolean) => void;
  controlUrl?: string;
  hostTsTarget?: string;
  onSaveMeshConfig?: (params: {
    tailnet: string;
    clientId: string;
    clientSecret: string;
    apiKey: string;
    controlUrl: string;
    hostTsTarget: string;
  }) => void;
  onBackToSettings?: () => void;
  onEnterLocalChat?: () => void;
}

export default function BackendServerView({
  server,
  rooms,
  messages,
  members = [],
  consoleAdmin,
  otpVerifyUrl = 'https://v0v0.cc.cd',
  familyOptions,
  selectedFamilyKey,
  onSelectFamilyKey,
  adminRole = 'primary',
  onChangeAdminRole,
  hca1SyncCode = '',
  onImportHca1SyncCode,
  aclPushed = true,
  onPushAclPolicy,
  issuedHc2Codes = [],
  onMintHc2Code,
  tsnetDevices = [],
  newDeviceAlert = null,
  onDismissNewDeviceAlert,
  onKickDevice,
  simulatedPrimaryDown = false,
  onToggleSimulatedPrimaryDown,
  simulatedStandbyDown = false,
  onToggleSimulatedStandbyDown,
  standbyBufferedCount = 0,
  p2pOutboxCount = 0,
  lastFailbackReport = null,
  onSaveFallbackDomains,
  onActivateWithPasscode,
  onSaveLocalAdmin,
  onLoginConsoleAdmin,
  onLockConsole,
  onSaveTunnelConfig,
  onStopTunnel,
  onRevokeAuthorizedPhone,
  onUpdateRoomConfig,
  onCreatePrivateRoom,
  onDeletePrivateRoom,
  onClearRoomMessages,
  onClearAllMessages,
  onSetRoomAutoClean,
  onCopyToClipboard,
  embedded = false,
  onToggleRegistrationLock,
  controlUrl = '',
  hostTsTarget = 'hearth-family.ts.net',
  onSaveMeshConfig,
  onBackToSettings,
  onEnterLocalChat,
}: BackendServerViewProps) {
  const [activeSection, setActiveSection] = useState<AdminSettingSectionId>(() =>
    !consoleAdmin.hasPassword ? 'access' : 'domains'
  );
  const [confirmClearRoom, setConfirmClearRoom] = useState<ChatRoom | null>(null);
  const [confirmClearAll, setConfirmClearAll] = useState(false);
  const [schedulingRoom, setSchedulingRoom] = useState<ChatRoom | null>(null);
  const [cleanupNotice, setCleanupNotice] = useState<string | null>(null);
  const [showCreatePrivateModal, setShowCreatePrivateModal] = useState(false);
  const [privateRoomName, setPrivateRoomName] = useState('');
  const [privateRoomDesc, setPrivateRoomDesc] = useState('');
  const [privateRoomMemberIds, setPrivateRoomMemberIds] = useState<string[]>([]);
  const [createPrivateError, setCreatePrivateError] = useState<string | null>(null);
  const [editingRoomConfig, setEditingRoomConfig] = useState<ChatRoom | null>(null);
  const [editVisibleToAll, setEditVisibleToAll] = useState(true);
  const [editSelectedMemberIds, setEditSelectedMemberIds] = useState<string[]>([]);
  const [editAiEnabled, setEditAiEnabled] = useState(false);
  const [confirmDeletePrivateRoom, setConfirmDeletePrivateRoom] = useState<ChatRoom | null>(null);

  // Auth screen state
  const [passcodeInput, setPasscodeInput] = useState('');
  const [phone, setPhone] = useState(consoleAdmin.username || server.authorizedAdminAccount || '');
  const [displayName, setDisplayName] = useState(consoleAdmin.displayName || '');
  const [password, setPassword] = useState('');
  const [confirmPassword, setConfirmPassword] = useState('');
  const [showAdvancedOtpUrl, setShowAdvancedOtpUrl] = useState(false);
  const [otpUrlInput, setOtpUrlInput] = useState(otpVerifyUrl);
  const [localAdminNotice, setLocalAdminNotice] = useState<{ ok: boolean; text: string } | null>(null);
  const [lockWarnNotice, setLockWarnNotice] = useState<string | null>(null);

  // Domain + Fallback Domains + Tunnel state
  const [familyNameInput, setFamilyNameInput] = useState(server.familyName || '');
  const [domainInput, setDomainInput] = useState(server.tunnelPublicUrl || '');
  const [tunnelTokenInput, setTunnelTokenInput] = useState(server.tunnelToken || '');
  const [showTunnelToken, setShowTunnelToken] = useState(false);
  const [tunnelNotice, setTunnelNotice] = useState<{ ok: boolean; text: string } | null>(null);
  const [newBackupInput, setNewBackupInput] = useState('');
  const [backupDomainsDraft, setBackupDomainsDraft] = useState<string[]>(() =>
    (server.fallbackDomains ?? []).filter(
      (d) => d.toLowerCase() !== (server.tunnelPublicUrl ?? '').trim().replace(/\/+$/, '').toLowerCase()
    )
  );

  // Primary/Standby Admin + Tailscale tsnet controls state
  const [tailnetInput, setTailnetInput] = useState('hearth-family.ts.net');
  const [oauthClientIdInput, setOauthClientIdInput] = useState('');
  const [oauthClientSecretInput, setOauthClientSecretInput] = useState('');
  const [tailscaleApiInput, setTailscaleApiInput] = useState('');
  const [controlUrlInput, setControlUrlInput] = useState(controlUrl);
  const [hostTsTargetInput, setHostTsTargetInput] = useState(hostTsTarget);
  const [meshSavedNotice, setMeshSavedNotice] = useState<string | null>(null);
  const [hc2MemberLabelInput, setHc2MemberLabelInput] = useState('妈妈手机');
  const [hca1ImportInput, setHca1ImportInput] = useState('');
  const [hca1Notice, setHca1Notice] = useState<{ ok: boolean; text: string } | null>(null);
  const [showHca1SyncBox, setShowHca1SyncBox] = useState(false);
  const [showOAuthGuideModal, setShowOAuthGuideModal] = useState(false);
  const [confirmKickDevice, setConfirmKickDevice] = useState<TailscaleDevice | null>(null);
  const [copiedKey, setCopiedKey] = useState<string | null>(null);

  // Offline AI state
  const [deviceRamGb] = useState(8);
  const [useCnMirror, setUseCnMirror] = useState(true);
  const [downloadedModels, setDownloadedModels] = useState<
    Record<string, { id: string; name: string; badge: string }>
  >({
    'gemma-3-1b-int4': {
      id: 'gemma-3-1b-int4',
      name: 'Gemma-3 1B Int4（轻量极速版）',
      badge: '1B 参数 · Int4',
    },
    'qwen2.5-1.5b-int4': {
      id: 'qwen2.5-1.5b-int4',
      name: 'Qwen2.5 1.5B Int4（中文均衡版）',
      badge: '1.5B 参数 · Int4',
    },
  });
  const [loadedModelId, setLoadedModelId] = useState<string | null>('qwen2.5-1.5b-int4');
  const [downloadingModelId, setDownloadingModelId] = useState<string | null>(null);
  const [downloadProgress, setDownloadProgress] = useState<number>(0);
  const [aiStatusNotice, setAiStatusNotice] = useState<string | null>(null);
  const [aiErrorNotice, setAiErrorNotice] = useState<string | null>(null);
  const [isExtractingForm, setIsExtractingForm] = useState(false);
  const [formType, setFormType] = useState<FormType>('BILL');
  const [aiInputText, setAiInputText] = useState(SAMPLE_BILL_TEXT);
  const [forms, setForms] = useState<ExtractedForm[]>([]);

  useEffect(() => {
    if (!downloadingModelId) return;
    const spec = OFFLINE_MODELS.find((m) => m.id === downloadingModelId);
    if (!spec) return;

    const timer = setInterval(() => {
      setDownloadProgress((prev) => {
        const next = prev + 16;
        if (next >= 100) {
          clearInterval(timer);
          setDownloadedModels((cur) => ({
            ...cur,
            [spec.id]: {
              id: spec.id,
              name: spec.name,
              badge: spec.paramBadge,
            },
          }));
          setDownloadingModelId(null);
          setAiStatusNotice(`已完成下载「${spec.name}」，可随时一键切换使用`);
          return 100;
        }
        return next;
      });
    }, 260);

    return () => clearInterval(timer);
  }, [downloadingModelId]);

  const normAdmin = server.authorizedAdminAccount.trim().replace(/[\s-]+/g, '').toLowerCase();
  const normalizedDomain = (server.tunnelPublicUrl || '').trim().replace(/\/+$/, '');
  const savedFallbacks = (server.fallbackDomains ?? []).filter(
    (d) => d.toLowerCase() !== normalizedDomain.toLowerCase()
  );
  const fallbackQueryPart = savedFallbacks
    .map((d) => `&fallback=${encodeURIComponent(d)}`)
    .join('');
  const connectPayload = normalizedDomain
    ? `hearthchat://connect?domain=${encodeURIComponent(normalizedDomain)}&familyId=${encodeURIComponent(server.boundFamilyId)}&name=${encodeURIComponent(server.familyName || '我的家庭')}${fallbackQueryPart}`
    : '';
  const activeLoadedInfo = loadedModelId ? downloadedModels[loadedModelId] : null;

  const copyEntry = (key: string, text: string) => {
    onCopyToClipboard(text);
    if (typeof navigator !== 'undefined' && navigator.clipboard) {
      navigator.clipboard.writeText(text).catch(() => undefined);
    }
    setCopiedKey(key);
    setTimeout(() => setCopiedKey((prev) => (prev === key ? null : prev)), 1800);
  };

  const downloadCsv = (title: string, csv: string) => {
    const blob = new Blob(['\uFEFF' + csv], { type: 'text/csv;charset=utf-8;' });
    const url = URL.createObjectURL(blob);
    const link = document.createElement('a');
    link.href = url;
    link.download = `${title}.csv`;
    document.body.appendChild(link);
    link.click();
    document.body.removeChild(link);
    URL.revokeObjectURL(url);
  };

  const handleSwitchOrUnloadModel = (id: string) => {
    if (loadedModelId === id) {
      setLoadedModelId(null);
      setAiStatusNotice('已卸载端侧大模型，当前使用本地规则解析');
      return;
    }
    const target = downloadedModels[id];
    if (!target) return;
    setLoadedModelId(id);
    setAiStatusNotice(`当前已切换使用：${target.name}`);
  };

  const handleDeleteModel = (id: string) => {
    if (loadedModelId === id) {
      setLoadedModelId(null);
    }
    setDownloadedModels((prev) => {
      const next = { ...prev };
      delete next[id];
      return next;
    });
    setAiStatusNotice('已移除该离线模型文件');
  };

  const handleImportLocalMock = () => {
    const customId = 'custom-local';
    const customName = '本地导入模型 (family-custom-int4.task)';
    setDownloadedModels((prev) => ({
      ...prev,
      [customId]: {
        id: customId,
        name: customName,
        badge: '本地导入 · .task',
      },
    }));
    setLoadedModelId(customId);
    setAiStatusNotice(`已导入并自动切换至：${customName}`);
  };

  // ==========================================
  // LOCKED / UNACTIVATED CONSOLE GATE
  // ==========================================
  if (!consoleAdmin.unlocked) {
    return (
      <div className="bg-[#F6F7F5] min-h-[calc(100vh-3.5rem)] py-10 px-4 flex items-center justify-center">
        <div className="w-full max-w-md space-y-5">
          {familyOptions && familyOptions.length > 1 && onSelectFamilyKey && (
            <div className="flex flex-wrap items-center gap-1 p-1 rounded-xl bg-white border border-[#E1E5E0]">
              {familyOptions.map((opt) => {
                const selected = opt.key === selectedFamilyKey;
                return (
                  <button
                    key={opt.key}
                    type="button"
                    onClick={() => onSelectFamilyKey(opt.key)}
                    className={`flex-1 min-w-[84px] px-2.5 py-1.5 rounded-lg text-xs font-medium transition-colors whitespace-nowrap ${
                      selected
                        ? 'bg-[#0F6E63] text-white'
                        : 'text-[#5D6660] hover:text-[#111827]'
                    }`}
                  >
                    {opt.label}
                  </button>
                );
              })}
            </div>
          )}

          <form
            onSubmit={(e) => {
              e.preventDefault();
              if (consoleAdmin.configured) {
                onLoginConsoleAdmin(phone, password);
              } else {
                onActivateWithPasscode({
                  passcode: passcodeInput,
                  otpVerifyUrl: otpUrlInput,
                });
              }
            }}
            className="bg-white rounded-2xl border border-[#E1E5E0] p-6 space-y-5"
          >
            <div className="flex items-center gap-3">
              <div className="w-10 h-10 rounded-xl bg-[#0F6E63] flex items-center justify-center text-white shrink-0">
                <Cloud className="w-5 h-5" />
              </div>
              <div>
                <h1 className="text-lg font-bold text-[#111827] tracking-tight">
                  {consoleAdmin.configured ? '解锁管理设置台' : '服务端激活'}
                </h1>
                <p className="text-xs text-[#5D6660]">
                  {consoleAdmin.configured ? '验证管理员密码后进入模块化设置中心' : '输入单次激活口令进入管理设置'}
                </p>
              </div>
            </div>

            {!consoleAdmin.configured ? (
              <div className="space-y-3">
                <input
                  type="text"
                  value={passcodeInput}
                  onChange={(e) => setPasscodeInput(e.target.value)}
                  placeholder="请输入口令码"
                  aria-label="口令码"
                  className="w-full h-12 px-4 rounded-xl border border-[#E1E5E0] bg-[#FAFBF9] text-sm font-mono focus:outline-none focus:border-[#0F6E63]"
                />

                {consoleAdmin.error && (
                  <div className="text-xs text-[#B91C1C] bg-[#FEE2E2] rounded-xl px-3.5 py-2.5">
                    {consoleAdmin.error}
                  </div>
                )}

                <button
                  type="submit"
                  className="w-full h-12 rounded-xl bg-[#0F6E63] hover:bg-[#0C5A50] text-white text-sm font-semibold transition-colors"
                >
                  验证口令码并进入管理设置
                </button>

                <div className="pt-1 flex items-center justify-between gap-2 text-[11px] text-[#5D6660]">
                  <div className="flex items-center gap-2 flex-wrap">
                    <span>演示码：</span>
                    <button
                      type="button"
                      onClick={() => setPasscodeInput('HEARTH-2026-CODE-0001')}
                      className="font-mono hover:text-[#0F6E63] underline-offset-2 hover:underline"
                    >
                      0001
                    </button>
                    <span aria-hidden="true">·</span>
                    <button
                      type="button"
                      onClick={() => setPasscodeInput('HEARTH-2026-CODE-0002')}
                      className="font-mono hover:text-[#0F6E63] underline-offset-2 hover:underline"
                    >
                      0002
                    </button>
                    <span aria-hidden="true">·</span>
                    <button
                      type="button"
                      onClick={() => setPasscodeInput('USED-DEMO-CODE-999')}
                      className="font-mono hover:text-[#B91C1C] underline-offset-2 hover:underline"
                    >
                      已用码
                    </button>
                  </div>
                  <button
                    type="button"
                    onClick={() => setShowAdvancedOtpUrl((v) => !v)}
                    className="hover:text-[#111827] whitespace-nowrap shrink-0"
                  >
                    {showAdvancedOtpUrl ? '收起地址' : '校验地址'}
                  </button>
                </div>

                {showAdvancedOtpUrl && (
                  <input
                    type="text"
                    value={otpUrlInput}
                    onChange={(e) => setOtpUrlInput(e.target.value)}
                    placeholder="https://v0v0.cc.cd"
                    className="w-full h-10 px-3 rounded-xl border border-[#E1E5E0] bg-[#FAFBF9] text-xs font-mono"
                  />
                )}
              </div>
            ) : (
              <div className="space-y-3.5">
                <div>
                  <label className="block text-xs font-medium text-[#5D6660] mb-1">
                    管理员账号或昵称
                  </label>
                  <input
                    type="text"
                    value={phone}
                    onChange={(e) => setPhone(e.target.value)}
                    placeholder="例如 13800138000"
                    className="w-full h-11 px-3.5 rounded-xl border border-[#E1E5E0] bg-[#FAFBF9] text-sm"
                  />
                </div>

                <div>
                  <label className="block text-xs font-medium text-[#5D6660] mb-1">管理员密码</label>
                  <input
                    type="password"
                    value={password}
                    onChange={(e) => setPassword(e.target.value)}
                    placeholder="输入登录密码（演示默认 1234）"
                    className="w-full h-11 px-3.5 rounded-xl border border-[#E1E5E0] bg-[#FAFBF9] text-sm"
                  />
                </div>

                {consoleAdmin.error && (
                  <div className="text-xs text-[#B91C1C] bg-[#FEE2E2] rounded-xl px-3.5 py-2.5">
                    {consoleAdmin.error}
                  </div>
                )}

                <button
                  type="submit"
                  className="w-full h-12 rounded-xl bg-[#0F6E63] hover:bg-[#0C5A50] text-white text-sm font-semibold transition-colors"
                >
                  解锁进入管理设置
                </button>
              </div>
            )}
          </form>
        </div>
      </div>
    );
  }

  // ==========================================
  // EXTENSIBLE SETTINGS CONSOLE (管理设置中心)
  // ==========================================
  return (
    <div className={embedded ? 'bg-[#F6F7F5] flex flex-col' : 'bg-[#F6F7F5] min-h-[calc(100vh-3.5rem)] flex flex-col'}>
      {/* Top Bar */}
      <header className="bg-white border-b border-[#E1E5E0]">
        <div className="max-w-6xl mx-auto px-4 sm:px-6 h-16 flex items-center justify-between gap-3">
          <div className="min-w-0 flex items-center gap-3">
            {onBackToSettings && (
              <button
                type="button"
                onClick={onBackToSettings}
                className="h-9 px-3 rounded-xl border border-[#E1E5E0] bg-[#FAFBF9] hover:border-[#0F6E63] text-xs font-semibold text-[#1E3A5F] inline-flex items-center gap-1.5 whitespace-nowrap shrink-0"
              >
                ← 返回设置
              </button>
            )}
            <div className="w-9 h-9 rounded-xl bg-[#1E3A5F] flex items-center justify-center text-white shrink-0">
              <Settings className="w-4 h-4" />
            </div>
            <div className="min-w-0">
              <div className="text-sm font-bold text-[#111827] truncate">
                {server.familyName || 'HearthChat'} · 授权自建网络管理中心
              </div>
              <div className="text-xs text-[#5D6660] truncate">
                {adminRole === 'primary' ? '主用管理端 (家主机)' : '备用管理端 (随身机)'}
                {consoleAdmin.displayName ? ` · ${consoleAdmin.displayName}` : ''}
                {server.tunnelRunning && server.tunnelPublicUrl ? ' · 隧道运行中' : ''}
              </div>
            </div>
          </div>

          <div className="flex items-center gap-2 shrink-0">
            {familyOptions && familyOptions.length > 1 && onSelectFamilyKey && (
              <div className="hidden sm:inline-flex items-center p-0.5 rounded-xl bg-[#F6F7F5] border border-[#E1E5E0]">
                {familyOptions.map((opt) => {
                  const selected = opt.key === selectedFamilyKey;
                  return (
                    <button
                      key={opt.key}
                      type="button"
                      onClick={() => onSelectFamilyKey(opt.key)}
                      className={`px-2.5 py-1 rounded-lg text-xs font-medium transition-colors whitespace-nowrap ${
                        selected
                          ? 'bg-[#0F6E63] text-white'
                          : 'text-[#5D6660] hover:text-[#111827]'
                      }`}
                    >
                      {opt.label}
                    </button>
                  );
                })}
              </div>
            )}
            {onEnterLocalChat && (
              <button
                type="button"
                onClick={onEnterLocalChat}
                className="h-9 px-3 rounded-xl bg-[#0F6E63] hover:bg-[#0C5A50] text-white text-xs font-semibold inline-flex items-center gap-1.5 whitespace-nowrap transition-colors"
              >
                <MessageSquare className="w-3.5 h-3.5" />
                进入自建网络聊天
              </button>
            )}
            <button
              type="button"
              onClick={() => {
                if (!consoleAdmin.hasPassword) {
                  setActiveSection('access');
                  setLockWarnNotice('请先在「02. 管理员与成员授权」设置管理员账号与密码，再锁定控制台');
                  return;
                }
                setLockWarnNotice(null);
                onLockConsole();
              }}
              className="h-9 px-3 rounded-xl border border-[#E1E5E0] bg-[#FAFBF9] hover:border-[#0F6E63] text-xs font-semibold text-[#111827] inline-flex items-center gap-1.5 whitespace-nowrap transition-colors"
              title="锁定控制台"
            >
              <Lock className="w-3.5 h-3.5 text-[#5D6660]" />
              锁定
            </button>
          </div>
        </div>
      </header>

      {/* Mobile Settings Category Tabs */}
      <div className="md:hidden bg-white border-b border-[#E1E5E0] px-3 py-2 flex items-center gap-1.5 overflow-x-auto">
        {ADMIN_SETTING_SECTIONS.map((sec) => {
          const Icon = sec.icon;
          const active = activeSection === sec.id;
          return (
            <button
              key={sec.id}
              type="button"
              onClick={() => setActiveSection(sec.id)}
              className={`px-3 py-1.5 rounded-xl text-xs font-semibold inline-flex items-center gap-1.5 whitespace-nowrap shrink-0 transition-colors ${
                active ? 'bg-[#0F6E63] text-white' : 'bg-[#F6F7F5] text-[#5D6660]'
              }`}
            >
              <Icon className="w-3.5 h-3.5" />
              <span>{sec.title}</span>
            </button>
          );
        })}
      </div>

      {/* Main Split Workspace: Left Settings Registry Rail + Right Active Panel */}
      <div className="flex-1 max-w-6xl w-full mx-auto p-4 sm:p-6 flex flex-col md:flex-row gap-5 items-start">
        {/* Desktop Settings Navigation Rail */}
        <aside className="hidden md:block w-64 shrink-0 bg-white rounded-2xl border border-[#E1E5E0] p-2.5 space-y-1 sticky top-20">
          <div className="px-3 py-2 text-xs font-semibold text-[#5D6660]">
            管理端设置项
          </div>
          {ADMIN_SETTING_SECTIONS.map((sec) => {
            const Icon = sec.icon;
            const active = activeSection === sec.id;
            return (
              <button
                key={sec.id}
                type="button"
                onClick={() => setActiveSection(sec.id)}
                className={`w-full text-left px-3 py-2.5 rounded-xl transition-colors flex items-start gap-2.5 ${
                  active
                    ? 'bg-[#E3F3F0] text-[#0F6E63]'
                    : 'text-[#111827] hover:bg-[#F6F7F5]'
                }`}
              >
                <Icon className={`w-4 h-4 mt-0.5 shrink-0 ${active ? 'text-[#0F6E63]' : 'text-[#5D6660]'}`} />
                <div className="min-w-0">
                  <div className="text-xs font-bold truncate">
                    <span className="font-mono tabular-nums mr-1 opacity-75">{sec.index}.</span>
                    {sec.title}
                  </div>
                  <div className="text-[11px] text-[#5D6660] truncate mt-0.5">{sec.subtitle}</div>
                </div>
              </button>
            );
          })}
        </aside>

        {/* Right Detail Panel */}
        <div className="flex-1 min-w-0 w-full space-y-5">
          {lockWarnNotice && (
            <div className="rounded-xl bg-[#FFFBEB] border border-[#FDE68A] px-4 py-2.5 text-xs font-medium text-[#92400E] flex items-center justify-between gap-2">
              <span>{lockWarnNotice}</span>
              <button type="button" onClick={() => setLockWarnNotice(null)} className="text-[#92400E]/70 hover:text-[#92400E]">
                <X className="w-3.5 h-3.5" />
              </button>
            </div>
          )}

          {!consoleAdmin.hasPassword && activeSection !== 'access' && (
            <div className="rounded-xl bg-[#FFFBEB] border border-[#FDE68A] px-4 py-2.5 text-xs font-medium text-[#92400E] flex items-center justify-between gap-2">
              <span>当前管理端尚未设置本地管理员密码，建议前往「02. 管理员与成员授权」完成设置。</span>
              <button
                type="button"
                onClick={() => setActiveSection('access')}
                className="font-bold text-[#0F6E63] hover:underline whitespace-nowrap shrink-0"
              >
                立即设置
              </button>
            </div>
          )}

          {/* ========================================== */}
          {/* SECTION 01: Domains, Tunnel & Fallback Strategy */}
          {/* ========================================== */}
          {activeSection === 'domains' && (
            <div className="space-y-5">
              {/* Tunnel & Primary Domain Card */}
              <form
                onSubmit={(e) => {
                  e.preventDefault();
                  const err = onSaveTunnelConfig(tunnelTokenInput, domainInput, familyNameInput);
                  if (err) {
                    setTunnelNotice({ ok: false, text: err });
                    return;
                  }
                  setTunnelNotice({
                    ok: true,
                    text: '主域名与 Cloudflare Tunnel 已保存启动，并已通过 tsnet 专线自动下发给在线成员存储兜底',
                  });
                }}
                className="bg-white rounded-2xl border border-[#E1E5E0] p-5 space-y-4"
              >
                <div className="flex flex-wrap items-center justify-between gap-3">
                  <div>
                    <h2 className="text-base font-bold text-[#111827]">01. 家庭服务端主域名与隧道设置</h2>
                    <p className="text-xs text-[#5D6660] mt-0.5">
                      供 iPhone Safari 访问及成员断线兜底；保存启动后会自动通过 tsnet 后台传输域名给各已入网客户端加密保存（无需在 HC2 入网码中预填）。
                    </p>
                    {adminRole === 'standby' && (
                      <p className="text-[11px] text-[#0F6E63] font-medium mt-1">
                        {simulatedPrimaryDown && !simulatedStandbyDown
                          ? '当前备用管理端已自动开启接管隧道（主端恢复上线后将自动迁回消息并关闭备用隧道）。'
                          : '当前为备用管理端：主管理端在线时仅保存备用隧道配置，隧道保持关闭休眠以节省随身机资源。'}
                      </p>
                    )}
                  </div>
                  {server.tunnelRunning ? (
                    <button
                      type="button"
                      onClick={onStopTunnel}
                      className="h-9 px-3 rounded-xl border border-[#FECACA] bg-[#FEF2F2] text-xs font-semibold text-[#B91C1C] inline-flex items-center gap-1.5 whitespace-nowrap"
                    >
                      <Square className="w-3.5 h-3.5" />
                      停止隧道
                    </button>
                  ) : (
                    <span className="text-xs font-semibold text-[#B45309]">隧道未启动</span>
                  )}
                </div>

                <div className="grid grid-cols-1 sm:grid-cols-2 gap-3.5">
                  <div>
                    <label className="block text-xs font-medium text-[#5D6660] mb-1">家庭空间名称</label>
                    <input
                      type="text"
                      value={familyNameInput}
                      onChange={(e) => setFamilyNameInput(e.target.value)}
                      placeholder="例如：我的家庭空间"
                      className="w-full h-11 px-3.5 rounded-xl border border-[#E1E5E0] bg-[#FAFBF9] text-sm"
                    />
                  </div>
                  <div>
                    <label className="block text-xs font-medium text-[#5D6660] mb-1">主直连 HTTPS 域名</label>
                    <input
                      type="text"
                      value={domainInput}
                      onChange={(e) => setDomainInput(e.target.value)}
                      placeholder="https://chat.your-domain.com"
                      className="w-full h-11 px-3.5 rounded-xl border border-[#E1E5E0] bg-[#FAFBF9] text-sm font-mono"
                    />
                  </div>
                </div>

                <div>
                  <label className="block text-xs font-medium text-[#5D6660] mb-1">
                    Cloudflare Tunnel Token
                  </label>
                  <div className="relative">
                    <input
                      type={showTunnelToken ? 'text' : 'password'}
                      value={tunnelTokenInput}
                      onChange={(e) => setTunnelTokenInput(e.target.value)}
                      placeholder="粘贴 Cloudflare Tunnel Token"
                      className="w-full h-11 pl-3.5 pr-10 rounded-xl border border-[#E1E5E0] bg-[#FAFBF9] text-sm font-mono"
                    />
                    <button
                      type="button"
                      onClick={() => setShowTunnelToken((v) => !v)}
                      className="absolute right-2.5 top-1/2 -translate-y-1/2 p-1.5 text-[#5D6660] hover:text-[#111827]"
                    >
                      {showTunnelToken ? <EyeOff className="w-4 h-4" /> : <Eye className="w-4 h-4" />}
                    </button>
                  </div>
                </div>

                {tunnelNotice && (
                  <div
                    className={`text-xs font-medium px-3.5 py-2.5 rounded-xl flex items-center gap-2 ${
                      tunnelNotice.ok ? 'bg-[#E3F3F0] text-[#0F6E63]' : 'bg-[#FEE2E2] text-[#B91C1C]'
                    }`}
                  >
                    {tunnelNotice.ok ? (
                      <CheckCircle2 className="w-4 h-4 shrink-0" />
                    ) : (
                      <AlertTriangle className="w-4 h-4 shrink-0" />
                    )}
                    <span>{tunnelNotice.text}</span>
                  </div>
                )}

                <div className="flex flex-wrap items-center justify-between gap-3">
                  <button
                    type="submit"
                    className="h-10 px-5 rounded-xl bg-[#0F6E63] hover:bg-[#0C5A50] text-white text-xs font-semibold inline-flex items-center gap-1.5 whitespace-nowrap"
                  >
                    <Play className="w-3.5 h-3.5" />
                    保存并启动主域名隧道
                  </button>

                  {onToggleSimulatedPrimaryDown && (
                    <button
                      type="button"
                      onClick={() => onToggleSimulatedPrimaryDown(!simulatedPrimaryDown)}
                      className={`h-10 px-4 rounded-xl border text-xs font-semibold inline-flex items-center gap-1.5 whitespace-nowrap transition-colors ${
                        simulatedPrimaryDown
                          ? 'border-[#F59E0B] bg-[#FFFBEB] text-[#92400E]'
                          : 'border-[#E1E5E0] bg-[#FAFBF9] text-[#111827] hover:border-[#0F6E63]'
                      }`}
                    >
                      <AlertTriangle className="w-3.5 h-3.5" />
                      {simulatedPrimaryDown ? '模拟主域名失联中（点击恢复）' : '模拟主域名故障测试兜底'}
                    </button>
                  )}
                </div>
              </form>

              {/* Fallback Backup Domains Card */}
              <div className="bg-white rounded-2xl border border-[#E1E5E0] p-5 space-y-4">
                <div>
                  <h3 className="text-base font-bold text-[#111827]">备用兜底域名列表（自动下发并加密存入各已入网设备）</h3>
                  <p className="text-xs text-[#5D6660] mt-0.5">
                    添加多个备用 HTTPS 域名后点击同步，客户端会在实时连接与导入配置时接收并写入加密本地存储，主域名无法访问时按顺序自动切换。
                  </p>
                </div>

                <div className="flex flex-col sm:flex-row gap-2">
                  <input
                    type="text"
                    value={newBackupInput}
                    onChange={(e) => setNewBackupInput(e.target.value)}
                    placeholder="添加备用 HTTPS 域名（如 https://bak3-alpha.example.com）"
                    className="flex-1 h-10 px-3.5 rounded-xl border border-[#E1E5E0] bg-[#FAFBF9] text-xs font-mono"
                  />
                  <button
                    type="button"
                    onClick={() => {
                      const norm = normalizeHttpsDomainInput(newBackupInput);
                      if (!norm) {
                        setTunnelNotice({ ok: false, text: '请输入有效的备用 HTTPS 域名' });
                        return;
                      }
                      const nextList = Array.from(new Set([...backupDomainsDraft, norm]));
                      setBackupDomainsDraft(nextList);
                      setNewBackupInput('');
                      const err = onSaveFallbackDomains?.(nextList);
                      setTunnelNotice(
                        err
                          ? { ok: false, text: err }
                          : { ok: true, text: `已添加并下发备用域名 ${norm} 到客户端加密兜底存储` }
                      );
                    }}
                    className="h-10 px-4 rounded-xl bg-[#111827] hover:bg-[#1E293B] text-white text-xs font-semibold whitespace-nowrap shrink-0"
                  >
                    添加并同步客户端
                  </button>
                </div>

                {backupDomainsDraft.length === 0 ? (
                  <div className="text-xs text-[#5D6660]">暂无备用域名，建议至少配置 1-2 个备用隧道域名以防主域名阻断。</div>
                ) : (
                  <div className="divide-y divide-[#E1E5E0] border border-[#E1E5E0] rounded-xl bg-[#FAFBF9] px-3.5">
                    {backupDomainsDraft.map((d, idx) => (
                      <div key={d} className="py-2.5 flex items-center justify-between gap-2">
                        <div className="min-w-0 flex items-center gap-2">
                          <span className="text-[11px] font-mono tabular-nums text-[#5D6660]">备#{idx + 1}</span>
                          <span className="text-xs font-mono font-semibold text-[#111827] truncate">{d}</span>
                        </div>
                        <button
                          type="button"
                          onClick={() => {
                            const nextList = backupDomainsDraft.filter((x) => x !== d);
                            setBackupDomainsDraft(nextList);
                            onSaveFallbackDomains?.(nextList);
                          }}
                          className="p-1.5 text-[#B91C1C] hover:bg-[#FEE2E2] rounded-lg"
                          title="删除备用域名"
                        >
                          <Trash2 className="w-3.5 h-3.5" />
                        </button>
                      </div>
                    ))}
                  </div>
                )}
              </div>

              {/* Multi-Domain Connect Payload */}
              <div className="bg-white rounded-2xl border border-[#E1E5E0] p-5 space-y-4">
                <div>
                  <h3 className="text-base font-bold text-[#111827]">家庭成员多域名连接配置（含全部兜底域名）</h3>
                  <p className="text-xs text-[#5D6660] mt-0.5">
                    复制连接链路即可一键提取主域名与 {savedFallbacks.length} 个备用域名并加密存储，无需手动逐个填写。
                  </p>
                </div>

                {connectPayload ? (
                  <div className="min-w-0 space-y-3">
                    <div>
                      <div className="text-xs font-medium text-[#5D6660]">多域名连接链路</div>
                      <div className="mt-1 rounded-xl bg-[#FAFBF9] border border-[#E1E5E0] px-3 py-2 text-[11px] font-mono text-[#111827] break-all">
                        {connectPayload}
                      </div>
                    </div>
                    <div className="rounded-xl bg-[#E3F3F0]/60 border border-[#A7F3D0] px-3.5 py-2 text-xs text-[#0F6E63]">
                      <div className="font-bold">Apple Safari 网页直连入口</div>
                      <div className="font-mono break-all mt-0.5">{normalizedDomain}/</div>
                    </div>
                    <div className="flex flex-wrap gap-2">
                      <button
                        type="button"
                        onClick={() => copyEntry('connect-payload', connectPayload)}
                        className="px-4 h-9 rounded-xl bg-[#0F6E63] hover:bg-[#0C5A50] text-white text-xs font-semibold inline-flex items-center gap-1.5 whitespace-nowrap"
                      >
                        {copiedKey === 'connect-payload' ? <Check className="w-3.5 h-3.5" /> : <Copy className="w-3.5 h-3.5" />}
                        {copiedKey === 'connect-payload' ? '已复制连接配置' : '复制连接配置'}
                      </button>
                      <button
                        type="button"
                        onClick={() => copyEntry('safari-url', `${normalizedDomain}/`)}
                        className="px-4 h-9 rounded-xl border border-[#E1E5E0] bg-white hover:border-[#0F6E63] text-xs font-semibold text-[#111827] inline-flex items-center gap-1.5 whitespace-nowrap"
                      >
                        {copiedKey === 'safari-url' ? <Check className="w-3.5 h-3.5 text-[#0F6E63]" /> : <Copy className="w-3.5 h-3.5" />}
                        {copiedKey === 'safari-url' ? '已复制网页地址' : '复制 Safari 网址'}
                      </button>
                    </div>
                  </div>
                ) : (
                  <div className="text-xs text-[#5D6660]">请先保存主直连 HTTPS 域名以生成多域名连接配置。</div>
                )}
              </div>
            </div>
          )}

          {/* ========================================== */}
          {/* SECTION 02: Local Admin Account, 16-char Allowlist & Single-Use HC2 Minting */}
          {/* ========================================== */}
          {activeSection === 'access' && (
            <div className="space-y-5">
              {/* Local Admin Account & Password */}
              <form
                onSubmit={(e) => {
                  e.preventDefault();
                  const err = onSaveLocalAdmin({
                    adminAccount: phone,
                    displayName,
                    password,
                    confirmPassword,
                  });
                  if (err) {
                    setLocalAdminNotice({ ok: false, text: err });
                    return;
                  }
                  setLocalAdminNotice({ ok: true, text: '本机管理员账号与控制台锁屏密码已更新' });
                  setLockWarnNotice(null);
                  setPassword('');
                  setConfirmPassword('');
                }}
                className="bg-white rounded-2xl border border-[#E1E5E0] p-5 space-y-4"
              >
                <div>
                  <h2 className="text-base font-bold text-[#111827]">02. 管理员账号与控制台锁屏密码</h2>
                  <p className="text-xs text-[#5D6660] mt-0.5">
                    仅保存在本机加密存储中，用于当前管理端解锁与管理员身份在群内发言。
                  </p>
                </div>

                <div className="grid grid-cols-1 sm:grid-cols-2 gap-3.5">
                  <div>
                    <label className="block text-xs font-medium text-[#5D6660] mb-1">管理员账号 / 手机号</label>
                    <input
                      type="text"
                      value={phone}
                      onChange={(e) => setPhone(e.target.value)}
                      placeholder="例如 13800138000"
                      className="w-full h-11 px-3.5 rounded-xl border border-[#E1E5E0] bg-[#FAFBF9] text-sm"
                    />
                  </div>
                  <div>
                    <label className="block text-xs font-medium text-[#5D6660] mb-1">管理员昵称</label>
                    <input
                      type="text"
                      value={displayName}
                      onChange={(e) => setDisplayName(e.target.value)}
                      placeholder="例如 Alex"
                      className="w-full h-11 px-3.5 rounded-xl border border-[#E1E5E0] bg-[#FAFBF9] text-sm"
                    />
                  </div>
                  <div>
                    <label className="block text-xs font-medium text-[#5D6660] mb-1">新登录密码（至少 4 位）</label>
                    <input
                      type="password"
                      value={password}
                      onChange={(e) => setPassword(e.target.value)}
                      placeholder="设置密码"
                      className="w-full h-11 px-3.5 rounded-xl border border-[#E1E5E0] bg-[#FAFBF9] text-sm"
                    />
                  </div>
                  <div>
                    <label className="block text-xs font-medium text-[#5D6660] mb-1">确认密码</label>
                    <input
                      type="password"
                      value={confirmPassword}
                      onChange={(e) => setConfirmPassword(e.target.value)}
                      placeholder="再次输入密码"
                      className="w-full h-11 px-3.5 rounded-xl border border-[#E1E5E0] bg-[#FAFBF9] text-sm"
                    />
                  </div>
                </div>

                {localAdminNotice && (
                  <div
                    className={`text-xs font-medium px-3.5 py-2.5 rounded-xl ${
                      localAdminNotice.ok ? 'bg-[#E3F3F0] text-[#0F6E63]' : 'bg-[#FEE2E2] text-[#B91C1C]'
                    }`}
                  >
                    {localAdminNotice.text}
                  </div>
                )}

                <button
                  type="submit"
                  className="h-10 px-5 rounded-xl bg-[#0F6E63] hover:bg-[#0C5A50] text-white text-xs font-semibold whitespace-nowrap"
                >
                  保存管理员账号与密码
                </button>
              </form>

              {/* Single-Use HC2 Enrollment Issuance (Admin-only) */}
              <div className="bg-white rounded-2xl border border-[#E1E5E0] p-5 space-y-4">
                <div>
                  <h3 className="text-base font-bold text-[#111827]">签发单次 tsnet 成员入网码 (HC2:)</h3>
                  <p className="text-xs text-[#5D6660] mt-0.5">
                    成员在客户端「设置 → 加入家庭网络」输入此单次 HC2: 授权码即可完成 tsnet 入网（无需 16 位口令码，昵称与本机应用锁可在设置中按需调整）；主节点后续配置的隧道域名会自动经 tsnet 推送至各设备兜底。
                  </p>
                </div>

                <div className="flex flex-col sm:flex-row gap-2">
                  <input
                    type="text"
                    value={hc2MemberLabelInput}
                    onChange={(e) => setHc2MemberLabelInput(e.target.value)}
                    placeholder="成员备注（如：妈妈手机 / 客厅平板）"
                    className="flex-1 h-10 px-3.5 rounded-xl border border-[#E1E5E0] bg-[#FAFBF9] text-xs"
                  />
                  <button
                    type="button"
                    onClick={() => onMintHc2Code?.(hc2MemberLabelInput || '新家庭成员')}
                    className="h-10 px-4 rounded-xl bg-[#0F6E63] hover:bg-[#0C5A50] text-white text-xs font-semibold whitespace-nowrap shrink-0"
                  >
                    生成单次 HC2: 授权码
                  </button>
                </div>

                {issuedHc2Codes.length > 0 && (
                  <div className="divide-y divide-[#E1E5E0] border-t border-[#E1E5E0]">
                    {issuedHc2Codes.map((item) => (
                      <div key={item.code} className="py-3 flex flex-wrap items-center justify-between gap-2">
                        <div className="min-w-0 flex-1 space-y-0.5">
                          <div className="flex items-center gap-2 flex-wrap text-xs">
                            <span className="font-bold text-[#111827]">{item.memberLabel}</span>
                            <span className={item.used ? 'text-[#B91C1C] font-semibold' : 'text-[#0F6E63] font-semibold'}>
                              {item.used ? `· 已核销 (${item.usedBy ?? '成员'})` : '· 未使用（单次有效）'}
                            </span>
                            <span className="text-[#5D6660]">
                              · 由{item.issuedBy === 'primary' ? '主用端' : '备用端'}签发
                            </span>
                          </div>
                          <div className="font-mono text-[11px] text-[#5D6660] truncate">{item.code}</div>
                        </div>
                        <div className="flex items-center gap-1.5 shrink-0">
                          <button
                            type="button"
                            onClick={() => copyEntry(item.code, item.code)}
                            className="p-2 rounded-lg border border-[#E1E5E0] hover:border-[#0F6E63] text-[#111827]"
                            title="复制授权码"
                          >
                            {copiedKey === item.code ? <Check className="w-3.5 h-3.5 text-[#0F6E63]" /> : <Copy className="w-3.5 h-3.5" />}
                          </button>
                        </div>
                      </div>
                    ))}
                  </div>
                )}
              </div>

              {/* Authorized Phones & 16-char Passcodes */}
              <div className="bg-white rounded-2xl border border-[#E1E5E0] p-5 space-y-4">
                <div className="flex flex-wrap items-center justify-between gap-3">
                  <div>
                    <h3 className="text-base font-bold text-[#111827]">
                      iPhone Safari 网页口令与成员名册（{server.authorizedPhones.length} / 10）
                    </h3>
                    <p className="text-xs text-[#5D6660] mt-0.5">
                      Android 客户端仅用上方 HC2: 授权码免口令入网；此处 16 位口令码专用于经公网隧道访问的 iPhone Safari 网页端，使用「授权手机号 + 16 位口令码」验证接入（昵称允许重复）。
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

                {server.authorizedPhones.length === 0 ? (
                  <div className="text-xs text-[#5D6660] py-2">暂无成员记录。</div>
                ) : (
                  <div className="border-t border-[#E1E5E0] divide-y divide-[#E1E5E0]">
                    {server.authorizedPhones.map((entry) => {
                      const isAdminPhone =
                        normAdmin.length > 0 &&
                        entry.phone.replace(/[\s-]+/g, '').toLowerCase() === normAdmin;
                      return (
                        <div key={entry.phone} className="py-3 space-y-2">
                          <div className="flex items-center justify-between gap-3">
                            <div className="min-w-0 flex flex-wrap items-center gap-2 text-xs text-[#5D6660]">
                              <span className="text-sm font-mono font-bold text-[#111827] tabular-nums">
                                {entry.phone}
                              </span>
                              <span aria-hidden="true">·</span>
                              <span className={isAdminPhone ? 'text-[#0F6E63] font-medium' : ''}>
                                {isAdminPhone ? '管理员' : '成员'}
                              </span>
                              {entry.usedByDisplayName && (
                                <>
                                  <span aria-hidden="true">·</span>
                                  <span>{entry.usedByDisplayName}</span>
                                </>
                              )}
                            </div>

                            <div className="flex items-center gap-1 shrink-0">
                              {entry.passcode && (
                                <button
                                  type="button"
                                  onClick={() => copyEntry(entry.phone, entry.passcode)}
                                  className="p-2 text-[#0F6E63] hover:bg-[#E3F3F0] rounded-lg"
                                  title="复制口令码"
                                >
                                  {copiedKey === entry.phone ? <Check className="w-4 h-4" /> : <Copy className="w-4 h-4" />}
                                </button>
                              )}
                              {!isAdminPhone && (
                                <button
                                  type="button"
                                  onClick={() => onRevokeAuthorizedPhone(entry.phone)}
                                  className="p-2 text-[#B91C1C] hover:bg-[#FEE2E2] rounded-lg"
                                  title="撤销授权"
                                >
                                  <Trash2 className="w-4 h-4" />
                                </button>
                              )}
                            </div>
                          </div>

                          <div className="rounded-xl bg-[#FAFBF9] border border-[#E1E5E0] px-3 py-2 text-xs font-mono text-[#111827] break-all">
                            {entry.passcode || '管理员本机已直接绑定账号'}
                          </div>
                        </div>
                      );
                    })}
                  </div>
                )}
              </div>

              {/* Private Channel Creation & Member Access Permissions */}
              <div className="bg-white rounded-2xl border border-[#E1E5E0] p-5 space-y-4">
                <div className="flex flex-wrap items-center justify-between gap-3">
                  <div>
                    <h3 className="text-base font-bold text-[#111827]">私密频道创建与成员可见权限</h3>
                    <p className="text-xs text-[#5D6660] mt-0.5">
                      私密频道聊天记录保存在主管理端，且仅允许进入的成员可见标签；普通频道由各成员设备分布式存储（无中心归档）。
                    </p>
                  </div>
                  {onCreatePrivateRoom && (
                    <button
                      type="button"
                      onClick={() => {
                        setPrivateRoomName('');
                        setPrivateRoomDesc('');
                        const defaultAdmin = members.find((m) => m.isAdmin)?.id;
                        setPrivateRoomMemberIds(defaultAdmin ? [defaultAdmin] : []);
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

                {rooms.filter((r) => !r.id.startsWith('dm:')).length === 0 ? (
                  <div className="text-xs text-[#5D6660]">暂无频道配置</div>
                ) : (
                  <div className="border-t border-[#E1E5E0] divide-y divide-[#E1E5E0]">
                    {rooms
                      .filter((r) => !r.id.startsWith('dm:'))
                      .map((room) => {
                        const isPrivateRoom = Boolean(room.isPrivate);
                        const isCustomPrivate = room.id.startsWith('private-');
                        const visibilityDesc = isPrivateRoom
                          ? !room.visibleMemberIds || room.visibleMemberIds.length === 0
                            ? '尚未授权成员（成员标签栏隐藏）'
                            : `允许进入成员：${room.visibleMemberIds
                                .map((id) => members.find((m) => m.id === id)?.displayName ?? id)
                                .join('、')}`
                          : room.visibleToAll !== false
                            ? '全部家庭成员可见'
                            : !room.visibleMemberIds || room.visibleMemberIds.length === 0
                              ? '仅管理员可见'
                              : `指定成员可见：${room.visibleMemberIds
                                  .map((id) => members.find((m) => m.id === id)?.displayName ?? id)
                                  .join('、')}`;
                        return (
                          <div key={room.id} className="py-3 flex items-center justify-between gap-3">
                            <div className="min-w-0 space-y-0.5">
                              <div className="flex items-center gap-2 flex-wrap">
                                <span className="text-sm font-bold text-[#111827]">{room.name}</span>
                                <span
                                  className={`text-[11px] font-semibold ${
                                    isPrivateRoom ? 'text-[#B45309]' : 'text-[#0F6E63]'
                                  }`}
                                >
                                  {isPrivateRoom ? '· 私密频道(主端存储)' : '· 分布式(成员自存)'}
                                </span>
                                {room.aiEnabled && (
                                  <span className="text-[11px] font-semibold text-[#0F6E63]">· AI</span>
                                )}
                              </div>
                              <div className="text-xs text-[#5D6660] truncate">{room.description}</div>
                              <div className="text-[11px] text-[#5D6660]">{visibilityDesc}</div>
                            </div>
                            <div className="flex items-center gap-1 shrink-0">
                              {onUpdateRoomConfig && (
                                <button
                                  type="button"
                                  onClick={() => {
                                    setEditingRoomConfig(room);
                                    setEditVisibleToAll(isPrivateRoom ? false : room.visibleToAll !== false);
                                    setEditSelectedMemberIds(room.visibleMemberIds ?? []);
                                    setEditAiEnabled(Boolean(room.aiEnabled));
                                  }}
                                  className="p-2 text-[#0F6E63] hover:bg-[#E3F3F0] rounded-lg"
                                  title="配置权限"
                                >
                                  <SlidersHorizontal className="w-4 h-4" />
                                </button>
                              )}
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
            </div>
          )}

          {/* ========================================== */}
          {/* SECTION 03: Primary/Standby Admin Sync + Admin-Only tsnet Governance */}
          {/* ========================================== */}
          {activeSection === 'mesh' && (
            <div className="space-y-5">
              {newDeviceAlert && (
                <div className="rounded-2xl bg-[#E3F3F0] border border-[#A7F3D0] p-4 flex flex-wrap items-center justify-between gap-3">
                  <div className="flex items-start gap-2.5">
                    <AlertTriangle className="w-4 h-4 text-[#0F6E63] mt-0.5 shrink-0" />
                    <div className="text-xs">
                      <div className="font-bold text-[#0F6E63]">
                        新设备接入通知：{newDeviceAlert.hostname}（{newDeviceAlert.ip}）
                      </div>
                      <div className="text-[#111827] mt-0.5">
                        单次授权码已核销作废（不可复用）。如非授权设备，可在下方节点列表中一键踢出。
                      </div>
                    </div>
                  </div>
                  {onDismissNewDeviceAlert && (
                    <button
                      type="button"
                      onClick={onDismissNewDeviceAlert}
                      className="px-3 py-1.5 rounded-xl bg-[#0F6E63] text-white text-xs font-semibold shrink-0"
                    >
                      已知晓
                    </button>
                  )}
                </div>
              )}

              {/* Primary / Standby Admin Role & HCA1 Pairing */}
              <div className="bg-white rounded-2xl border border-[#E1E5E0] p-5 space-y-4">
                <div className="flex flex-wrap items-center justify-between gap-3">
                  <div>
                    <h2 className="text-base font-bold text-[#111827]">03. 主备管理端对等协同</h2>
                    <p className="text-xs text-[#5D6660] mt-0.5">
                      家中主机设为「主用管理端」，随身手机设为「备用管理端」；断电断网也能随时签发授权或管理节点。
                    </p>
                  </div>
                  <div className="inline-flex p-1 rounded-xl bg-[#F6F7F5] border border-[#E1E5E0]">
                    <button
                      type="button"
                      onClick={() => onChangeAdminRole?.('primary')}
                      className={`px-3 py-1.5 rounded-lg text-xs font-semibold transition-colors whitespace-nowrap ${
                        adminRole === 'primary'
                          ? 'bg-[#0F6E63] text-white'
                          : 'text-[#5D6660] hover:text-[#111827]'
                      }`}
                    >
                      主用管理端 (家主机)
                    </button>
                    <button
                      type="button"
                      onClick={() => onChangeAdminRole?.('standby')}
                      className={`px-3 py-1.5 rounded-lg text-xs font-semibold transition-colors whitespace-nowrap ${
                        adminRole === 'standby'
                          ? 'bg-[#111827] text-white'
                          : 'text-[#5D6660] hover:text-[#111827]'
                      }`}
                    >
                      备用管理端 (管理员手机)
                    </button>
                  </div>
                </div>

                <div className="flex flex-wrap items-center gap-2.5">
                  <button
                    type="button"
                    onClick={() => {
                      if (hca1SyncCode) copyEntry('hca1-sync', hca1SyncCode);
                      setShowHca1SyncBox((v) => !v);
                    }}
                    className="px-3.5 h-10 rounded-xl bg-[#0F6E63] hover:bg-[#0C5A50] text-white text-xs font-semibold inline-flex items-center gap-1.5 whitespace-nowrap"
                  >
                    <ShieldCheck className="w-4 h-4" />
                    {showHca1SyncBox ? '收起 HCA1 主备同步码' : '导出 HCA1 主备同步凭证'}
                  </button>
                  {onImportHca1SyncCode && (
                    <button
                      type="button"
                      onClick={() => {
                        if (!hca1ImportInput.trim() && hca1SyncCode) {
                          setHca1ImportInput(hca1SyncCode);
                        } else {
                          const res = onImportHca1SyncCode(hca1ImportInput || hca1SyncCode);
                          setHca1Notice(res.ok ? { ok: true, text: res.message } : { ok: false, text: res.error });
                        }
                      }}
                      className="px-3.5 h-10 rounded-xl border border-[#E1E5E0] bg-[#FAFBF9] hover:border-[#0F6E63] text-xs font-semibold text-[#111827] whitespace-nowrap"
                    >
                      模拟导入 HCA1 切换备用端
                    </button>
                  )}
                </div>

                {showHca1SyncBox && hca1SyncCode && (
                  <div className="rounded-xl bg-[#FAFBF9] border border-[#E1E5E0] p-3 space-y-2">
                    <div className="flex items-center justify-between text-[11px] text-[#5D6660]">
                      <span>HCA1 主备加密同步载荷（仅主备管理端互导）</span>
                      <button
                        type="button"
                        onClick={() => copyEntry('hca1-sync', hca1SyncCode)}
                        className="text-[#0F6E63] font-semibold"
                      >
                        {copiedKey === 'hca1-sync' ? '已复制' : '复制 HCA1'}
                      </button>
                    </div>
                    <div className="font-mono text-[11px] text-[#111827] break-all">{hca1SyncCode}</div>
                  </div>
                )}

                {hca1Notice && (
                  <div
                    className={`text-xs font-medium px-3 py-2 rounded-xl ${
                      hca1Notice.ok ? 'bg-[#E3F3F0] text-[#0F6E63]' : 'bg-[#FEE2E2] text-[#B91C1C]'
                    }`}
                  >
                    {hca1Notice.text}
                  </div>
                )}

                {/* HA Metadata-Only Sync & Failover Drill Panel */}
                <div className="rounded-xl border border-[#E1E5E0] bg-[#FAFBF9] p-4 space-y-3">
                  <div className="flex flex-wrap items-center justify-between gap-2">
                    <div className="text-xs font-bold text-[#111827]">
                      轻量化主备同步与自动故障接管演练
                    </div>
                    <span className="text-[11px] font-semibold text-[#0F6E63]">
                      不同步主端旧历史 · 掉线期仅缓存私密频道最新消息
                    </span>
                  </div>

                  <div className="grid grid-cols-1 sm:grid-cols-3 gap-2.5 text-xs">
                    <div className="rounded-lg bg-white border border-[#E1E5E0] p-2.5">
                      <div className="text-[11px] text-[#5D6660]">备用隧道运行状态</div>
                      <div
                        className={`font-bold mt-0.5 ${
                          simulatedPrimaryDown && !simulatedStandbyDown
                            ? 'text-[#B45309]'
                            : simulatedStandbyDown
                              ? 'text-[#B91C1C]'
                              : 'text-[#0F6E63]'
                        }`}
                      >
                        {simulatedStandbyDown
                          ? '备用端离线 (tsnet P2P接力)'
                          : simulatedPrimaryDown
                            ? '故障接管运行中 (ON)'
                            : '主端在线 · 休眠待命 (OFF)'}
                      </div>
                    </div>
                    <div className="rounded-lg bg-white border border-[#E1E5E0] p-2.5">
                      <div className="text-[11px] text-[#5D6660]">备用端故障期私密缓存</div>
                      <div className="font-bold mt-0.5 text-[#111827] tabular-nums">
                        {standbyBufferedCount} 条
                        <span className="text-[11px] font-normal text-[#5D6660] ml-1">
                          {standbyBufferedCount === 0 ? '（不存旧历史）' : '（主端上线后转存回主端并清零）'}
                        </span>
                      </div>
                    </div>
                    <div className="rounded-lg bg-white border border-[#E1E5E0] p-2.5">
                      <div className="text-[11px] text-[#5D6660]">成员 P2P 待回传</div>
                      <div className="font-bold mt-0.5 text-[#111827] tabular-nums">
                        {p2pOutboxCount} 条
                        <span className="text-[11px] font-normal text-[#5D6660] ml-1">
                          （成员间无中心直连）
                        </span>
                      </div>
                    </div>
                  </div>

                  {lastFailbackReport && (
                    <div className="rounded-lg bg-[#E3F3F0] border border-[#A7F3D0] px-3 py-2 text-xs font-medium text-[#0F6E63]">
                      {lastFailbackReport}
                    </div>
                  )}

                  <div className="flex flex-wrap items-center gap-2">
                    {onToggleSimulatedPrimaryDown && (
                      <button
                        type="button"
                        onClick={() => onToggleSimulatedPrimaryDown(!simulatedPrimaryDown)}
                        className={`px-3.5 h-9 rounded-xl text-xs font-semibold transition-colors whitespace-nowrap ${
                          simulatedPrimaryDown
                            ? 'bg-[#0F6E63] hover:bg-[#0C5A50] text-white'
                            : 'bg-[#FFFBEB] border border-[#FCD34D] text-[#92400E] hover:bg-[#FEF3C7]'
                        }`}
                      >
                        {simulatedPrimaryDown
                          ? '恢复主管理端上线（迁移消息+清备用+关隧道）'
                          : '模拟主管理端掉线（启备用隧道+临时存消息）'}
                      </button>
                    )}
                    {onToggleSimulatedStandbyDown && (
                      <button
                        type="button"
                        onClick={() => onToggleSimulatedStandbyDown(!simulatedStandbyDown)}
                        className={`px-3.5 h-9 rounded-xl border text-xs font-semibold transition-colors whitespace-nowrap ${
                          simulatedStandbyDown
                            ? 'bg-[#111827] text-white border-[#111827]'
                            : 'bg-white border-[#E1E5E0] text-[#111827] hover:border-[#0F6E63]'
                        }`}
                      >
                        {simulatedStandbyDown
                          ? '恢复备用管理端在线'
                          : '模拟备用端同时离线（测试成员无中心 P2P）'}
                      </button>
                    )}
                  </div>
                </div>
              </div>

              {/* Tailscale Admin-Only Mesh & ACL Governance */}
              <div className="bg-white rounded-2xl border border-[#E1E5E0] p-5 space-y-4">
                <div className="flex flex-wrap items-center justify-between gap-3">
                  <div>
                    <h3 className="text-base font-bold text-[#111827]">tsnet 管理端专线组网与 OAuth 管控</h3>
                    <p className="text-xs text-[#5D6660] mt-0.5">
                      tsnet 组网与 OAuth 凭据仅存本机授权自建网络后的 Keystore；家庭成员在设置中输入 HC2: 授权码即可免配置入网。
                    </p>
                  </div>
                  <div className="flex items-center gap-3">
                    <button
                      type="button"
                      onClick={() => setShowOAuthGuideModal(true)}
                      className="text-xs font-semibold text-[#0F6E63] hover:underline inline-flex items-center gap-1 whitespace-nowrap"
                    >
                      <BookOpen className="w-3.5 h-3.5" />
                      OAuth 控制台配置教程
                    </button>
                    <span className={`text-xs font-semibold ${aclPushed ? 'text-[#0F6E63]' : 'text-[#B45309]'}`}>
                      {aclPushed ? 'ACL 规则已下发' : '待推送 ACL'}
                    </span>
                  </div>
                </div>

                <div className="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-3 gap-3">
                  <div>
                    <label className="block text-[11px] font-medium text-[#5D6660] mb-1">Tailnet 名称</label>
                    <input
                      type="text"
                      value={tailnetInput}
                      onChange={(e) => setTailnetInput(e.target.value)}
                      placeholder="默认 -"
                      className="w-full h-10 px-3 rounded-xl border border-[#E1E5E0] bg-[#FAFBF9] text-xs font-mono"
                    />
                  </div>
                  <div>
                    <label className="block text-[11px] font-medium text-[#5D6660] mb-1">
                      Host tsnet 节点地址
                    </label>
                    <input
                      type="text"
                      value={hostTsTargetInput}
                      onChange={(e) => setHostTsTargetInput(e.target.value)}
                      placeholder="hearth-family.ts.net"
                      className="w-full h-10 px-3 rounded-xl border border-[#E1E5E0] bg-[#FAFBF9] text-xs font-mono"
                    />
                  </div>
                  <div>
                    <label className="block text-[11px] font-medium text-[#5D6660] mb-1">
                      自建 Headscale Control URL（官方留空）
                    </label>
                    <input
                      type="text"
                      value={controlUrlInput}
                      onChange={(e) => setControlUrlInput(e.target.value)}
                      placeholder="官方 Tailscale 留空；自建如 https://hs.example.com"
                      className="w-full h-10 px-3 rounded-xl border border-[#E1E5E0] bg-[#FAFBF9] text-xs font-mono"
                    />
                  </div>
                  <div>
                    <label className="block text-[11px] font-medium text-[#5D6660] mb-1">
                      OAuth Client ID
                    </label>
                    <input
                      type="text"
                      value={oauthClientIdInput}
                      onChange={(e) => setOauthClientIdInput(e.target.value)}
                      placeholder="k..."
                      className="w-full h-10 px-3 rounded-xl border border-[#E1E5E0] bg-[#FAFBF9] text-xs font-mono"
                    />
                  </div>
                  <div>
                    <label className="block text-[11px] font-medium text-[#5D6660] mb-1">
                      OAuth Client Secret
                    </label>
                    <input
                      type="password"
                      value={oauthClientSecretInput}
                      onChange={(e) => setOauthClientSecretInput(e.target.value)}
                      placeholder="tskey-client-..."
                      className="w-full h-10 px-3 rounded-xl border border-[#E1E5E0] bg-[#FAFBF9] text-xs font-mono"
                    />
                  </div>
                  <div>
                    <label className="block text-[11px] font-medium text-[#5D6660] mb-1">
                      Tailscale / Headscale API Key
                    </label>
                    <input
                      type="password"
                      value={tailscaleApiInput}
                      onChange={(e) => setTailscaleApiInput(e.target.value)}
                      placeholder="tskey-api-... / Headscale API Key"
                      className="w-full h-10 px-3 rounded-xl border border-[#E1E5E0] bg-[#FAFBF9] text-xs font-mono"
                    />
                  </div>
                </div>

                {meshSavedNotice && (
                  <div className="text-xs font-medium px-3 py-2 rounded-xl bg-[#E3F3F0] text-[#0F6E63]">
                    {meshSavedNotice}
                  </div>
                )}

                <div className="flex flex-wrap items-center gap-2.5">
                  <button
                    type="button"
                    onClick={() => {
                      onSaveMeshConfig?.({
                        tailnet: tailnetInput,
                        clientId: oauthClientIdInput,
                        clientSecret: oauthClientSecretInput,
                        apiKey: tailscaleApiInput,
                        controlUrl: controlUrlInput,
                        hostTsTarget: hostTsTargetInput,
                      });
                      setMeshSavedNotice(
                        controlUrlInput.trim()
                          ? `已保存自建 Headscale 控制面 (${controlUrlInput.trim()}) 与 tsnet 凭据到本机 Keystore`
                          : '已保存 Tailscale OAuth / tsnet 凭据到本机加密 Keystore'
                      );
                    }}
                    className="px-4 h-10 rounded-xl border border-[#E1E5E0] bg-[#FAFBF9] hover:border-[#0F6E63] text-xs font-semibold text-[#111827] whitespace-nowrap"
                  >
                    保存组网与控制面凭据
                  </button>
                  <button
                    type="button"
                    onClick={() => {
                      onPushAclPolicy?.(tailnetInput);
                      setMeshSavedNotice('已自动下发 tag:hearth-admin / tag:hearth-member 隔离 ACL 规则');
                    }}
                    className="px-4 h-10 rounded-xl bg-[#0F6E63] hover:bg-[#0C5A50] text-white text-xs font-semibold whitespace-nowrap"
                  >
                    一键推送 ACL (tag:hearth-admin / member)
                  </button>
                </div>
              </div>

              {/* Live Device List & Instant Kick */}
              <div className="bg-white rounded-2xl border border-[#E1E5E0] p-5 space-y-3">
                <div className="flex items-center justify-between gap-2">
                  <div>
                    <h3 className="text-base font-bold text-[#111827]">
                      管理端与节点在线监控（{tsnetDevices.length} 台）
                    </h3>
                    <p className="text-xs text-[#5D6660]">
                      主备管理端对等具备即时吊销权限，点击「踢出」即刻下线该节点。
                    </p>
                  </div>
                </div>

                <div className="divide-y divide-[#E1E5E0] border-t border-[#E1E5E0]">
                  {tsnetDevices.map((dev) => {
                    const isAdminNode = dev.tags.includes('tag:hearth-admin');
                    return (
                      <div key={dev.id} className="py-3 flex items-center justify-between gap-3">
                        <div className="min-w-0 space-y-0.5">
                          <div className="flex items-center gap-2 flex-wrap">
                            <span className="text-sm font-bold text-[#111827]">{dev.hostname}</span>
                            <span
                              className={`text-[11px] font-semibold ${
                                isAdminNode ? 'text-[#0F6E63]' : 'text-[#5D6660]'
                              }`}
                            >
                              {isAdminNode ? '· 管理节点' : '· 家庭节点'}
                            </span>
                          </div>
                          <div className="text-xs font-mono text-[#5D6660] tabular-nums">
                            {dev.ip} · {dev.os} · {dev.online ? '在线' : '离线'}
                          </div>
                        </div>
                        {!isAdminNode && onKickDevice && (
                          <button
                            type="button"
                            onClick={() => setConfirmKickDevice(dev)}
                            className="px-3 h-8 rounded-xl border border-[#FECACA] bg-[#FEF2F2] hover:bg-[#FEE2E2] text-xs font-semibold text-[#B91C1C] inline-flex items-center gap-1 shrink-0 whitespace-nowrap"
                          >
                            <UserMinus className="w-3.5 h-3.5" />
                            踢出
                          </button>
                        )}
                      </div>
                    );
                  })}
                </div>
              </div>
            </div>
          )}

          {/* ========================================== */}
          {/* SECTION 04: Offline AI & Structured Form Extractor */}
          {/* ========================================== */}
          {activeSection === 'ai' && (
            <div className="space-y-5">
              <div className="bg-white rounded-2xl border border-[#E1E5E0] p-5 space-y-4">
                <div className="flex items-start justify-between gap-3">
                  <div>
                    <h2 className="text-base font-bold text-[#111827]">04. 端侧离线大模型中心</h2>
                    <p className="text-xs text-[#5D6660] mt-0.5">
                      当前设备：{deviceRamGb} GB 内存 · {activeLoadedInfo ? `使用中：${activeLoadedInfo.name}` : '未加载（当前使用规则整理）'}
                    </p>
                  </div>
                  <button
                    type="button"
                    onClick={handleImportLocalMock}
                    className="px-3 py-1.5 rounded-xl border border-[#E1E5E0] text-xs font-semibold text-[#0F6E63] hover:bg-[#E3F3F0] inline-flex items-center gap-1.5 shrink-0 whitespace-nowrap"
                  >
                    <FolderOpen className="w-3.5 h-3.5" />
                    导入本地
                  </button>
                </div>

                <div className="flex items-center justify-between gap-4">
                  <div>
                    <div className="text-sm font-medium text-[#111827]">
                      {useCnMirror ? '国内镜像加速 (hf-mirror.com)' : '官方直连源 (huggingface.co)'}
                    </div>
                    <div className="text-xs text-[#5D6660]">
                      {useCnMirror ? '开启后可不挂代理直连高速下载' : '已切换至 Hugging Face 官方原始节点'}
                    </div>
                  </div>
                  <button
                    type="button"
                    role="switch"
                    aria-checked={useCnMirror}
                    onClick={() => setUseCnMirror((v) => !v)}
                    className={`w-11 h-6 rounded-full transition-colors p-0.5 shrink-0 ${
                      useCnMirror ? 'bg-[#0F6E63]' : 'bg-[#D1D5DB]'
                    }`}
                  >
                    <span
                      className={`block w-5 h-5 rounded-full bg-white transition-transform ${
                        useCnMirror ? 'translate-x-5' : 'translate-x-0'
                      }`}
                    />
                  </button>
                </div>

                <div className="border-t border-[#E1E5E0] divide-y divide-[#E1E5E0]">
                  {OFFLINE_MODELS.map((spec) => {
                    const downloaded = Boolean(downloadedModels[spec.id]);
                    const loaded = loadedModelId === spec.id;
                    const downloading = downloadingModelId === spec.id;
                    const recommended = spec.tier === 'medium';

                    return (
                      <div
                        key={spec.id}
                        className={`py-3.5 space-y-2 ${
                          loaded ? 'bg-[#E3F3F0]/50 px-3 rounded-xl my-1' : ''
                        }`}
                      >
                        <div className="flex items-center justify-between gap-2">
                          <span className="text-sm font-bold text-[#111827]">{spec.name}</span>
                          <span
                            className={`text-[11px] font-semibold shrink-0 ${
                              loaded || recommended ? 'text-[#0F6E63]' : 'text-[#5D6660]'
                            }`}
                          >
                            {loaded ? '当前使用中' : recommended ? '推荐本机' : `最低 ${spec.minRamGb}GB`}
                          </span>
                        </div>
                        <div className="text-[11px] font-mono text-[#0F6E63]">
                          {spec.paramBadge} · 体积 {spec.sizeMb}MB · 最低内存 {spec.minRamGb}GB
                        </div>
                        <div className="text-xs text-[#5D6660] leading-relaxed">{spec.summary}</div>

                        {downloading ? (
                          <div className="space-y-2 pt-1">
                            <div className="h-2 rounded-full bg-[#EDF1EF] overflow-hidden">
                              <div className="h-full bg-[#0F6E63] transition-all" style={{ width: `${downloadProgress}%` }} />
                            </div>
                            <div className="flex items-center justify-between">
                              <span className="text-[11px] font-mono tabular-nums text-[#0F6E63]">
                                正在下载 {downloadProgress}% ({Math.round((spec.sizeMb * downloadProgress) / 100)}/{spec.sizeMb}MB)
                              </span>
                              <button
                                type="button"
                                onClick={() => {
                                  setDownloadingModelId(null);
                                  setDownloadProgress(0);
                                  setAiStatusNotice('已取消模型下载');
                                }}
                                className="px-2.5 py-1 rounded-lg border border-[#E1E5E0] text-xs font-medium text-[#5D6660]"
                              >
                                取消
                              </button>
                            </div>
                          </div>
                        ) : (
                          <div className="flex items-center gap-2 pt-1">
                            {!downloaded ? (
                              <button
                                type="button"
                                disabled={Boolean(downloadingModelId)}
                                onClick={() => {
                                  setDownloadProgress(8);
                                  setDownloadingModelId(spec.id);
                                }}
                                className="px-3.5 py-2 rounded-xl bg-[#0F6E63] disabled:opacity-40 text-white text-xs font-semibold inline-flex items-center gap-1.5"
                              >
                                <Download className="w-3.5 h-3.5" />
                                下载模型 ({spec.sizeMb}MB)
                              </button>
                            ) : (
                              <>
                                <button
                                  type="button"
                                  onClick={() => handleSwitchOrUnloadModel(spec.id)}
                                  className={`px-3.5 py-2 rounded-xl text-xs font-semibold inline-flex items-center gap-1.5 ${
                                    loaded
                                      ? 'bg-[#E3F3F0] text-[#0F6E63] border border-[#0F6E63]'
                                      : 'bg-[#0F6E63] text-white'
                                  }`}
                                >
                                  {loaded ? (
                                    <>
                                      <Check className="w-3.5 h-3.5" />
                                      使用中（点击卸载）
                                    </>
                                  ) : (
                                    <>
                                      <ArrowLeftRight className="w-3.5 h-3.5" />
                                      切换使用
                                    </>
                                  )}
                                </button>
                                <button
                                  type="button"
                                  onClick={() => handleDeleteModel(spec.id)}
                                  className="p-2 text-[#B91C1C] hover:bg-[#FEE2E2] rounded-lg"
                                  title="删除模型"
                                >
                                  <Trash2 className="w-4 h-4" />
                                </button>
                              </>
                            )}
                          </div>
                        )}
                      </div>
                    );
                  })}
                </div>
              </div>

              {/* Structured Form Extractor */}
              <div className="bg-white rounded-2xl border border-[#E1E5E0] p-5 space-y-4">
                <div className="text-base font-bold text-[#111827]">账单 / 聊天记录整理成表单</div>
                <div className="grid grid-cols-3 p-1 rounded-xl bg-[#F6F7F5] border border-[#E1E5E0] text-xs font-semibold">
                  {(
                    [
                      ['BILL', '账单明细'],
                      ['TODO', '采购待办'],
                      ['CHAT_SUMMARY', '聊天纪要'],
                    ] as const
                  ).map(([id, label]) => (
                    <button
                      key={id}
                      type="button"
                      onClick={() => setFormType(id)}
                      className={`py-2 rounded-lg transition-colors ${
                        formType === id ? 'bg-white text-[#111827]' : 'text-[#5D6660]'
                      }`}
                    >
                      {label}
                    </button>
                  ))}
                </div>

                <div className="grid grid-cols-2 gap-3">
                  <button
                    type="button"
                    onClick={() => setAiInputText(SAMPLE_BILL_TEXT)}
                    className="h-11 rounded-xl border border-[#E1E5E0] text-xs font-semibold text-[#111827] inline-flex items-center justify-center gap-1.5"
                  >
                    <ImageIcon className="w-4 h-4" />
                    图片 OCR 示例
                  </button>
                  <button
                    type="button"
                    onClick={() => {
                      if (messages.length === 0) {
                        setAiStatusNotice('当前频道暂无可导入的消息记录');
                        return;
                      }
                      setAiInputText(
                        messages
                          .slice(-6)
                          .map((m) => `${m.senderName}: ${m.plaintext}`)
                          .join('\n')
                      );
                    }}
                    className="h-11 rounded-xl border border-[#E1E5E0] text-xs font-semibold text-[#111827] inline-flex items-center justify-center gap-1.5"
                  >
                    <MessageSquare className="w-4 h-4" />
                    导入频道聊天
                  </button>
                </div>

                <textarea
                  rows={4}
                  value={aiInputText}
                  onChange={(e) => setAiInputText(e.target.value)}
                  placeholder="待整理的聊天文本或 OCR 结果"
                  className="w-full p-3.5 rounded-xl border border-[#E1E5E0] bg-[#FAFBF9] text-sm"
                />

                {aiStatusNotice && <div className="text-xs font-medium text-[#0F6E63]">{aiStatusNotice}</div>}
                {aiErrorNotice && (
                  <div className="text-xs font-medium text-[#B91C1C] bg-[#FEE2E2] rounded-xl px-3 py-2">
                    整理失败：{aiErrorNotice}
                  </div>
                )}

                <button
                  type="button"
                  disabled={!aiInputText.trim() || isExtractingForm}
                  onClick={async () => {
                    const trimmedInput = aiInputText.trim();
                    if (!trimmedInput || isExtractingForm) return;
                    setIsExtractingForm(true);
                    setAiErrorNotice(null);
                    setAiStatusNotice(null);

                    const channelKey =
                      formType === 'BILL' ? 'form_bill' : formType === 'TODO' ? 'form_todo' : 'form_summary';
                    const label =
                      formType === 'BILL' ? '家庭账单明细' : formType === 'TODO' ? '采购待办清单' : '家庭聊天纪要';

                    try {
                      const res = await fetch('/api/channel-ai', {
                        method: 'POST',
                        headers: { 'Content-Type': 'application/json' },
                        body: JSON.stringify({
                          channelKey,
                          channelName: '离线 AI 整理中心',
                          text: trimmedInput,
                        }),
                      });
                      const data = (await res.json()) as {
                        replyText?: string;
                        model?: string;
                        error?: string;
                      };
                      if (!res.ok || !data.replyText) {
                        throw new Error(data.error || `HTTP ${res.status}`);
                      }
                      const csv = stripCsvFence(data.replyText);
                      const usedModel = `${activeLoadedInfo?.name ?? '端侧整理规则'} · 云端预览 (${data.model ?? 'gemini'})`;
                      setForms((prev) => [
                        {
                          id: `f-${Date.now()}-${prev.length + 1}`,
                          title: `${label} #${prev.length + 1}`,
                          csvContent: csv,
                          modelUsed: usedModel,
                        },
                        ...prev,
                      ]);
                      setAiStatusNotice(`已调用模型整理生成「${label}」`);
                    } catch (err) {
                      const message = err instanceof Error ? err.message : '调用 AI 整理接口失败';
                      setAiErrorNotice(message);
                    } finally {
                      setIsExtractingForm(false);
                    }
                  }}
                  className="w-full h-11 rounded-xl bg-[#0F6E63] disabled:opacity-40 text-white text-sm font-semibold inline-flex items-center justify-center gap-2"
                >
                  <Sparkles className="w-4 h-4" />
                  {isExtractingForm ? '正在整理表单...' : '整理成结构化表单'}
                </button>
              </div>

              {forms.map((form) => (
                <div key={form.id} className="bg-white rounded-2xl border border-[#E1E5E0] p-4 space-y-3">
                  <div className="flex items-center justify-between">
                    <div>
                      <div className="text-sm font-semibold text-[#111827]">{form.title}</div>
                      <div className="text-xs text-[#5D6660]">{form.modelUsed}</div>
                    </div>
                    <div className="flex items-center gap-1">
                      <button
                        type="button"
                        onClick={() => copyEntry(form.id, form.csvContent)}
                        className="p-2 text-[#5D6660] hover:text-[#0F6E63]"
                        title="复制 CSV"
                      >
                        <Copy className="w-4 h-4" />
                      </button>
                      <button
                        type="button"
                        onClick={() => downloadCsv(form.title, form.csvContent)}
                        className="p-2 text-[#5D6660] hover:text-[#0F6E63]"
                        title="导出 CSV"
                      >
                        <FileDown className="w-4 h-4" />
                      </button>
                      <button
                        type="button"
                        onClick={() => setForms((prev) => prev.filter((f) => f.id !== form.id))}
                        className="p-2 text-[#B91C1C]"
                        title="删除"
                      >
                        <Trash2 className="w-4 h-4" />
                      </button>
                    </div>
                  </div>
                  <pre className="p-3 rounded-xl bg-[#FAFBF9] border border-[#E1E5E0] text-xs font-mono text-[#111827] overflow-x-auto">
                    {form.csvContent}
                  </pre>
                </div>
              ))}
            </div>
          )}

          {/* ========================================== */}
          {/* SECTION 05: Chat Record Cleanup & Auto-Clean Policy */}
          {/* ========================================== */}
          {activeSection === 'cleanup' && (() => {
            const roomCounts = new Map<string, number>();
            messages.forEach((m) => {
              roomCounts.set(m.roomId, (roomCounts.get(m.roomId) ?? 0) + 1);
            });
            const adminRooms = rooms.filter((r) => !r.id.startsWith('dm:'));
            const totalCount = messages.length;
            const scheduledRoomsCount = adminRooms.filter((r) => (r.autoCleanDays ?? 0) > 0).length;

            return (
              <div className="space-y-5">
                <div className="bg-white rounded-2xl border border-[#E1E5E0] p-5 space-y-3">
                  <div className="flex flex-wrap items-center justify-between gap-3">
                    <div>
                      <h2 className="text-base font-bold text-[#111827]">05. 私密频道记录清理与定时策略</h2>
                      <div className="text-xs text-[#0F6E63] font-mono tabular-nums mt-1">
                        管理端存有 {totalCount} 条私密频道记录 · 已开启定时清理 {scheduledRoomsCount} 个频道
                      </div>
                    </div>
                    {totalCount > 0 && (
                      <button
                        type="button"
                        onClick={() => setConfirmClearAll(true)}
                        className="px-3.5 h-9 rounded-xl bg-[#B91C1C] hover:bg-[#991B1B] text-white text-xs font-semibold shrink-0 inline-flex items-center gap-1.5 whitespace-nowrap"
                      >
                        <Trash2 className="w-3.5 h-3.5" />
                        一键清空管理端私密记录
                      </button>
                    )}
                  </div>
                  <div className="text-xs text-[#5D6660]">
                    普通频道与 1对1 私聊均采用分布式成员自存（管理端 0 留存）；此处仅管理由主管理端保存的私密频道历史记录及定期清理策略。
                  </div>
                </div>

                {cleanupNotice && (
                  <div className="rounded-xl bg-[#E3F3F0] border border-[#A7F3D0] px-4 py-2.5 text-xs font-medium text-[#0F6E63] flex items-center justify-between gap-2">
                    <span>{cleanupNotice}</span>
                    <button type="button" onClick={() => setCleanupNotice(null)} className="text-[#0F6E63]/70 hover:text-[#0F6E63]">
                      <X className="w-3.5 h-3.5" />
                    </button>
                  </div>
                )}

                <div className="bg-white rounded-2xl border border-[#E1E5E0] p-5 space-y-4">
                  <div>
                    <h3 className="text-base font-bold text-[#111827]">各频道存储模式与记录管理（{adminRooms.length}）</h3>
                    <p className="text-xs text-[#5D6660] mt-0.5">
                      私密频道支持手动清理与 1/3/7/30 天定时清理；普通频道仅显示分布式状态。
                    </p>
                  </div>

                  {adminRooms.length === 0 ? (
                    <div className="text-xs text-[#5D6660]">暂无频道</div>
                  ) : (
                    <div className="border-t border-[#E1E5E0] divide-y divide-[#E1E5E0]">
                      {adminRooms.map((room) => {
                        const count = roomCounts.get(room.id) ?? 0;
                        const days = room.autoCleanDays ?? 0;
                        const isPrivateRoom = Boolean(room.isPrivate);
                        return (
                          <div key={room.id} className="py-4 space-y-2.5">
                            <div className="min-w-0 space-y-1">
                              <div className="flex items-center gap-2 flex-wrap">
                                <span className="text-sm font-bold text-[#111827]">{room.name}</span>
                                <span
                                  className={`text-[11px] font-semibold ${
                                    isPrivateRoom ? 'text-[#B45309]' : 'text-[#0F6E63]'
                                  }`}
                                >
                                  {isPrivateRoom
                                    ? `· 私密频道(主端存 ${count} 条)`
                                    : '· 分布式(成员自存 · 管理端 0 条)'}
                                </span>
                                {room.aiEnabled && (
                                  <span className="text-[11px] font-medium text-[#0F6E63]">· AI 频道</span>
                                )}
                              </div>
                              <div className="text-xs text-[#5D6660]">{room.description}</div>
                              {isPrivateRoom && (
                                <div
                                  className={`text-xs font-medium inline-flex items-center gap-1 ${
                                    days > 0 ? 'text-[#0F6E63]' : 'text-[#5D6660]'
                                  }`}
                                >
                                  <Clock className="w-3.5 h-3.5" />
                                  {formatAutoCleanLabel(days)}
                                </div>
                              )}
                            </div>

                            {isPrivateRoom ? (
                              <div className="flex items-center gap-2 pt-0.5">
                                <button
                                  type="button"
                                  onClick={() => setSchedulingRoom(room)}
                                  className={`px-3 py-1.5 rounded-xl border text-xs font-semibold inline-flex items-center gap-1.5 transition-colors whitespace-nowrap ${
                                    days > 0
                                      ? 'border-[#0F6E63] bg-[#E3F3F0] text-[#0F6E63]'
                                      : 'border-[#E1E5E0] bg-[#FAFBF9] text-[#111827] hover:border-[#0F6E63]'
                                  }`}
                                >
                                  <Clock className="w-3.5 h-3.5" />
                                  {days > 0 ? `定时：每 ${days} 天` : '定时清理'}
                                </button>

                                <button
                                  type="button"
                                  disabled={count === 0}
                                  onClick={() => setConfirmClearRoom(room)}
                                  className="px-3 py-1.5 rounded-xl border border-[#FECACA] bg-[#FEF2F2] hover:bg-[#FEE2E2] disabled:opacity-40 text-xs font-semibold text-[#B91C1C] inline-flex items-center gap-1.5 whitespace-nowrap"
                                >
                                  <Trash2 className="w-3.5 h-3.5" />
                                  立即清理
                                </button>
                              </div>
                            ) : (
                              <div className="text-[11px] text-[#0F6E63] font-medium pt-0.5">
                                分布式成员自存 · 管理端仅做加密中继转发，不留存聊天记录
                              </div>
                            )}
                          </div>
                        );
                      })}
                    </div>
                  )}
                </div>
              </div>
            );
          })()}
        </div>
      </div>

      {/* Confirm Clear Single Room Modal */}
      {confirmClearRoom && (
        <div className="fixed inset-0 z-50 bg-black/40 flex items-center justify-center p-4">
          <div className="bg-white rounded-2xl border border-[#E1E5E0] w-full max-w-sm p-5 space-y-4">
            <div className="space-y-1">
              <h3 className="text-base font-bold text-[#111827]">
                清理「{confirmClearRoom.name}」频道记录
              </h3>
              <p className="text-xs text-[#5D6660] leading-relaxed">
                确定清空「{confirmClearRoom.name}」频道下的全部聊天记录吗？此操作无法撤销。
              </p>
            </div>
            <div className="flex items-center justify-end gap-2">
              <button
                type="button"
                onClick={() => setConfirmClearRoom(null)}
                className="px-4 py-2 rounded-xl border border-[#E1E5E0] text-xs font-semibold text-[#5D6660]"
              >
                取消
              </button>
              <button
                type="button"
                onClick={() => {
                  onClearRoomMessages(confirmClearRoom.id);
                  setCleanupNotice(`已清空「${confirmClearRoom.name}」频道聊天记录`);
                  setConfirmClearRoom(null);
                }}
                className="px-4 py-2 rounded-xl bg-[#B91C1C] text-white text-xs font-semibold"
              >
                确认清理
              </button>
            </div>
          </div>
        </div>
      )}

      {/* Confirm Clear All Rooms Modal */}
      {confirmClearAll && (
        <div className="fixed inset-0 z-50 bg-black/40 flex items-center justify-center p-4">
          <div className="bg-white rounded-2xl border border-[#E1E5E0] w-full max-w-sm p-5 space-y-4">
            <div className="space-y-1">
              <h3 className="text-base font-bold text-[#111827]">清空全部频道聊天记录</h3>
              <p className="text-xs text-[#5D6660] leading-relaxed">
                将删除所有频道内的聊天记录与图片缓存（频道设置与成员授权保留不受影响），确定继续吗？
              </p>
            </div>
            <div className="flex items-center justify-end gap-2">
              <button
                type="button"
                onClick={() => setConfirmClearAll(false)}
                className="px-4 py-2 rounded-xl border border-[#E1E5E0] text-xs font-semibold text-[#5D6660]"
              >
                取消
              </button>
              <button
                type="button"
                onClick={() => {
                  onClearAllMessages();
                  setCleanupNotice('已清空全部频道的聊天记录');
                  setConfirmClearAll(false);
                }}
                className="px-4 py-2 rounded-xl bg-[#B91C1C] text-white text-xs font-semibold"
              >
                全部清空
              </button>
            </div>
          </div>
        </div>
      )}

      {/* Schedule Auto-Clean Modal */}
      {schedulingRoom && (
        <div className="fixed inset-0 z-50 bg-black/40 flex items-center justify-center p-4">
          <div className="bg-white rounded-2xl border border-[#E1E5E0] w-full max-w-sm p-5 space-y-4">
            <div className="flex items-center justify-between gap-2">
              <div>
                <h3 className="text-base font-bold text-[#111827]">
                  设置「{schedulingRoom.name}」定时清理
                </h3>
                <p className="text-xs text-[#5D6660] mt-0.5">
                  后台定期巡检，自动删除超出保留天数的历史记录
                </p>
              </div>
              <button
                type="button"
                onClick={() => setSchedulingRoom(null)}
                className="p-1.5 rounded-lg text-[#5D6660] hover:bg-[#F0F2EE]"
              >
                <X className="w-4 h-4" />
              </button>
            </div>

            <div className="space-y-2">
              {AUTO_CLEAN_OPTIONS.map((opt) => {
                const selected = (schedulingRoom.autoCleanDays ?? 0) === opt.days;
                return (
                  <button
                    key={opt.days}
                    type="button"
                    onClick={() => {
                      onSetRoomAutoClean(schedulingRoom.id, opt.days);
                      setCleanupNotice(
                        opt.days > 0
                          ? `已为「${schedulingRoom.name}」设置每 ${opt.days} 天自动清理`
                          : `已关闭「${schedulingRoom.name}」定时清理`
                      );
                      setSchedulingRoom(null);
                    }}
                    className={`w-full text-left rounded-xl border px-3.5 py-2.5 flex items-center justify-between gap-3 transition-colors ${
                      selected
                        ? 'bg-[#E3F3F0] border-[#0F6E63]'
                        : 'bg-[#FAFBF9] border-[#E1E5E0] hover:border-[#0F6E63]'
                    }`}
                  >
                    <div className="min-w-0">
                      <div className={`text-sm font-semibold ${selected ? 'text-[#0F6E63]' : 'text-[#111827]'}`}>
                        {opt.label}
                      </div>
                      <div className="text-xs text-[#5D6660]">{opt.desc}</div>
                    </div>
                    {selected && <Check className="w-4 h-4 text-[#0F6E63] shrink-0" />}
                  </button>
                );
              })}
            </div>
          </div>
        </div>
      )}

      {/* Confirm Kick Tailscale Device Modal */}
      {confirmKickDevice && (
        <div className="fixed inset-0 z-50 bg-black/45 flex items-center justify-center p-4">
          <div className="bg-white rounded-2xl border border-[#E1E5E0] w-full max-w-sm p-5 space-y-4">
            <div className="space-y-1">
              <h3 className="text-base font-bold text-[#111827]">
                踢出节点「{confirmKickDevice.hostname}」？
              </h3>
              <p className="text-xs text-[#5D6660] leading-relaxed">
                将调用管理端设备吊销接口（DELETE /api/v2/device/{confirmKickDevice.id}）立即移除该设备的通行权限。
              </p>
            </div>
            <div className="flex justify-end gap-2">
              <button
                type="button"
                onClick={() => setConfirmKickDevice(null)}
                className="px-4 py-2 rounded-xl border border-[#E1E5E0] text-xs font-semibold text-[#5D6660]"
              >
                取消
              </button>
              <button
                type="button"
                onClick={() => {
                  onKickDevice?.(confirmKickDevice.id);
                  setConfirmKickDevice(null);
                }}
                className="px-4 py-2 rounded-xl bg-[#B91C1C] text-white text-xs font-semibold"
              >
                立即踢出
              </button>
            </div>
          </div>
        </div>
      )}
      {/* Tailscale OAuth Console Setup Tutorial Modal */}
      {showOAuthGuideModal && (
        <div className="fixed inset-0 z-50 bg-black/45 flex items-center justify-center p-4">
          <div className="bg-white rounded-2xl border border-[#E1E5E0] w-full max-w-lg max-h-[85vh] flex flex-col overflow-hidden">
            <div className="px-5 py-4 border-b border-[#E1E5E0] flex items-center justify-between gap-2">
              <div>
                <h3 className="text-base font-bold text-[#111827]">
                  Tailscale 控制台创建 OAuth Client 教程
                </h3>
                <p className="text-xs text-[#5D6660] mt-0.5">
                  完整文档已保存至工程根目录 <code className="font-mono text-[#0F6E63]">TAILSCALE_OAUTH_GUIDE.md</code>
                </p>
              </div>
              <button
                type="button"
                onClick={() => setShowOAuthGuideModal(false)}
                className="p-1.5 rounded-lg text-[#5D6660] hover:bg-[#F0F2EE]"
              >
                <X className="w-4 h-4" />
              </button>
            </div>
            <div className="p-5 overflow-y-auto space-y-4 text-xs text-[#111827] leading-relaxed">
              <div className="space-y-1.5">
                <div className="font-bold text-[#0F6E63]">第 1 步：先在 Access controls 配置 ACL tagOwners</div>
                <p className="text-[#5D6660]">
                  登录 <span className="font-mono">login.tailscale.com/admin</span> → Access controls，先定义{' '}
                  <span className="font-mono">tag:hearth-admin</span> 和{' '}
                  <span className="font-mono">tag:hearth-member</span>（需由{' '}
                  <span className="font-mono">tag:hearth-admin</span> 拥有）。
                </p>
              </div>
              <div className="space-y-1.5">
                <div className="font-bold text-[#0F6E63]">第 2 步：创建 OAuth Client</div>
                <p className="text-[#5D6660]">
                  进入 Settings → OAuth clients → Generate OAuth client：
                </p>
                <ul className="list-disc pl-4 space-y-1 text-[#5D6660]">
                  <li>Scopes 勾选：<span className="font-mono text-[#111827]">auth_keys (Write)</span>、<span className="font-mono text-[#111827]">devices (Read &amp; Write)</span>、<span className="font-mono text-[#111827]">policy_file (Read &amp; Write)</span></li>
                  <li>Tags 必填：选择 <span className="font-mono text-[#111827]">tag:hearth-admin</span></li>
                  <li>立即复制生成的 Client ID 与 Client Secret（Secret 仅显示一次）。</li>
                </ul>
              </div>
              <div className="space-y-1.5">
                <div className="font-bold text-[#0F6E63]">第 3 步：管理端入网 &amp; 签发纯 tsnet 入网码</div>
                <p className="text-[#5D6660]">
                  在管理端填入凭据后点击「OAuth 一键接入」或粘贴带 <span className="font-mono">tag:hearth-admin</span> 的 AuthKey 完成持久入网；之后即可直接签发不含域名的单次{' '}
                  <span className="font-mono">HC2:</span> 授权码。日后配置隧道和域名时，系统会经 tsnet 自动后台下发给全部成员。
                </p>
              </div>
            </div>
            <div className="px-5 py-3 border-t border-[#E1E5E0] flex justify-end">
              <button
                type="button"
                onClick={() => setShowOAuthGuideModal(false)}
                className="px-4 py-2 rounded-xl bg-[#0F6E63] text-white text-xs font-semibold"
              >
                知道了
              </button>
            </div>
          </div>
        </div>
      )}
      {/* Create Private Channel Modal */}
      {showCreatePrivateModal && onCreatePrivateRoom && (
        <div className="fixed inset-0 z-50 bg-black/45 flex items-center justify-center p-4">
          <div className="w-full max-w-sm bg-white rounded-2xl border border-[#E1E5E0] p-5 space-y-4">
            <div>
              <h3 className="text-base font-bold text-[#111827]">创建私密频道</h3>
              <p className="text-xs text-[#5D6660] mt-0.5">
                仅勾选允许进入的成员可见频道标签，聊天记录加密保存在主管理端。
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
                {members.length === 0 ? (
                  <div className="text-xs text-[#5D6660]">暂无已注册成员</div>
                ) : (
                  members.map((member) => {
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
                  })
                )}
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

      {/* Edit Room Permissions Modal */}
      {editingRoomConfig && onUpdateRoomConfig && (
        <div className="fixed inset-0 z-50 bg-black/45 flex items-center justify-center p-4">
          <div className="w-full max-w-sm bg-white rounded-2xl border border-[#E1E5E0] p-5 space-y-4">
            <h3 className="text-base font-bold text-[#111827]">
              配置「{editingRoomConfig.name}」权限
            </h3>
            <label className="flex items-center justify-between gap-2 rounded-xl border border-[#E1E5E0] bg-[#FAFBF9] px-3 py-2.5 text-xs font-semibold text-[#111827]">
              <span>允许该频道调用 AI 模型</span>
              <input
                type="checkbox"
                checked={editAiEnabled}
                onChange={(e) => setEditAiEnabled(e.target.checked)}
                className="w-4 h-4 accent-[#0F6E63]"
              />
            </label>
            {editingRoomConfig.isPrivate ? (
              <div className="rounded-xl bg-[#FFFBEB] border border-[#FDE68A] px-3 py-2 text-[11px] text-[#92400E] leading-relaxed">
                私密频道聊天记录保存在主管理端；移除成员仅收回入口权限，不删除该成员历史发言。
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
              <div className="max-h-44 overflow-y-auto space-y-1.5 border border-[#E1E5E0] rounded-xl p-2.5 bg-[#FAFBF9]">
                {(editingRoomConfig.isPrivate ? members : members.filter((m) => !m.isAdmin)).map((member) => {
                  const checked = editSelectedMemberIds.includes(member.id);
                  return (
                    <label
                      key={member.id}
                      className="flex items-center gap-2.5 py-1 cursor-pointer text-xs text-[#111827]"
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
                })}
              </div>
            )}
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
                  const restricted = Boolean(editingRoomConfig.isPrivate) || !editVisibleToAll;
                  onUpdateRoomConfig(
                    editingRoomConfig.id,
                    !restricted,
                    restricted ? editSelectedMemberIds : [],
                    editAiEnabled
                  );
                  setEditingRoomConfig(null);
                }}
                className="px-4 py-2 rounded-xl bg-[#0F6E63] text-white text-xs font-semibold"
              >
                保存配置
              </button>
            </div>
          </div>
        </div>
      )}

      {/* Delete Private Channel Modal */}
      {confirmDeletePrivateRoom && onDeletePrivateRoom && (
        <div className="fixed inset-0 z-50 bg-black/45 flex items-center justify-center p-4">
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
    </div>
  );
}
