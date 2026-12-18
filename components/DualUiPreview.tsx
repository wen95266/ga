'use client';

import dynamic from 'next/dynamic';
import { useEffect, useState } from 'react';
import { Code2, Globe, Smartphone } from 'lucide-react';
import type {
  AdminRole,
  AuthorizedPhoneEntry,
  AvailableBackendTarget,
  ChatMessage,
  ChatRoom,
  FamilyMember,
  IssuedHc2Code,
  PasscodePreset,
  ProbeServerResult,
  SavedFrontendAccount,
  ServerState,
  TailscaleDevice,
  VideoRoomParticipant,
} from './FrontendChatView';
import type { ConsoleAdminState } from './BackendServerView';

const FrontendChatView = dynamic(() => import('./FrontendChatView'), {
  loading: () => (
    <div className="max-w-4xl mx-auto my-8 px-4">
      <div className="bg-white border border-[#E1E5E0] rounded-2xl p-6 text-sm text-[#5D6660] text-center">
        正在加载家庭聊天预览界面...
      </div>
    </div>
  ),
});

const BackendServerView = dynamic(() => import('./BackendServerView'), {
  loading: () => (
    <div className="max-w-5xl mx-auto my-8 px-4">
      <div className="bg-white border border-[#E1E5E0] rounded-2xl p-6 text-sm text-[#5D6660] text-center">
        正在加载自建主节点管理控制台...
      </div>
    </div>
  ),
});

const ProjectSourceExplorer = dynamic(() => import('./ProjectSourceExplorer'), {
  loading: () => (
    <div className="max-w-6xl mx-auto my-8 px-4">
      <div className="bg-white border border-[#E1E5E0] rounded-2xl p-6 text-sm text-[#5D6660] text-center">
        正在加载工程源码浏览器...
      </div>
    </div>
  ),
});

type ActiveInterface = 'frontend' | 'safari' | 'source';

interface FamilyBackendInstance {
  key: string;
  server: ServerState;
  members: FamilyMember[];
  rooms: ChatRoom[];
  messages: ChatMessage[];
}

const BASE_TIME = 1733853000000;
export const MAX_FAMILY_SLOTS = 10;
const DOMAIN_VAULT_STORAGE_KEY = 'hearthchat_member_domain_vault_v1';

function normalizePhone(raw: string): string {
  return raw.trim().replace(/[\s-]+/g, '');
}

function computeOccupiedFamilySlots(server: ServerState, members: FamilyMember[]): number {
  const slots = new Set<string>();
  const normAdmin = normalizePhone(server.authorizedAdminAccount);
  if (normAdmin) {
    slots.add(`phone:${normAdmin.toLowerCase()}`);
  }
  for (const entry of server.authorizedPhones) {
    const p = normalizePhone(entry.phone);
    if (p) slots.add(`phone:${p.toLowerCase()}`);
  }
  for (const m of members) {
    const p = normalizePhone(m.phone ?? '');
    if (p) {
      slots.add(`phone:${p.toLowerCase()}`);
    } else {
      slots.add(`member:${m.id}`);
    }
  }
  return slots.size;
}

function normalizePasscode(raw: string): string {
  return raw.trim().replace(/[\s-]+/g, '');
}

function normalizeHttpsUrl(raw: string): { ok: true; url: string } | { ok: false; error: string } {
  const trimmed = raw.trim().replace(/\/+$/, '');
  if (!trimmed) return { ok: false, error: '请输入后端 HTTPS 域名或接入链路' };
  if (/^http:\/\//i.test(trimmed)) {
    return { ok: false, error: '安全限制：客户端仅支持 HTTPS 加密域名直连，不允许 http:// 明文地址' };
  }
  const withScheme = /^https:\/\//i.test(trimmed) ? trimmed : `https://${trimmed}`;
  try {
    const parsed = new URL(withScheme);
    if (!parsed.hostname || !parsed.hostname.includes('.')) {
      return { ok: false, error: '请输入合法的自定义域名（例如 https://chat.example.com）' };
    }
    const portPart = parsed.port ? `:${parsed.port}` : '';
    return { ok: true, url: `https://${parsed.hostname.toLowerCase()}${portPart}` };
  } catch {
    return { ok: false, error: '无法解析域名地址，请检查格式' };
  }
}

function mergeUniqueDomains(...lists: Array<string[] | undefined>): string[] {
  const seen = new Set<string>();
  const out: string[] = [];
  for (const list of lists) {
    if (!list) continue;
    for (const raw of list) {
      const norm = normalizeHttpsUrl(raw);
      if (norm.ok && !seen.has(norm.url.toLowerCase())) {
        seen.add(norm.url.toLowerCase());
        out.push(norm.url);
      }
    }
  }
  return out;
}

function base64ToUtf8(b64: string): string {
  const norm = b64.trim().replace(/-/g, '+').replace(/_/g, '/');
  const padded = norm + '='.repeat((4 - (norm.length % 4)) % 4);
  const bin = atob(padded);
  const bytes = new Uint8Array(bin.length);
  for (let i = 0; i < bin.length; i += 1) {
    bytes[i] = bin.charCodeAt(i);
  }
  return new TextDecoder().decode(bytes);
}

function parseTargetInput(rawInput: string): {
  ok: true;
  domain: string;
  familyId?: string;
  fallbackDomains: string[];
  hc2Code?: string;
  hc2AuthKey?: string;
  hc2MemberLabel?: string;
  hc2Tailnet?: string;
} | { ok: false; error: string } {
  const trimmed = rawInput.trim();
  if (!trimmed) return { ok: false, error: '请先粘贴 HC2: 授权码、接入链路或输入服务端 HTTPS 域名' };

  if (trimmed.toUpperCase().startsWith('HC2:')) {
    try {
      const payload = JSON.parse(base64ToUtf8(trimmed.slice(4))) as {
        t?: string;
        k?: string;
        m?: string;
        familyId?: string;
        domain?: string;
        fallbackDomains?: string[];
      };
      if (!payload.k && !payload.t) {
        return { ok: false, error: 'HC2: 授权码载荷无效，请向管理员重新获取' };
      }
      const norm = payload.domain ? normalizeHttpsUrl(payload.domain) : null;
      const merged = mergeUniqueDomains(norm && norm.ok ? [norm.url] : [], payload.fallbackDomains);
      return {
        ok: true,
        domain: norm && norm.ok ? norm.url : merged[0] ?? '',
        familyId: payload.familyId,
        fallbackDomains: merged,
        hc2Code: trimmed,
        hc2AuthKey: payload.k,
        hc2MemberLabel: payload.m,
        hc2Tailnet: payload.t,
      };
    } catch {
      return { ok: false, error: 'HC2: 授权码格式无法解析，请检查是否复制完整' };
    }
  }

  if (trimmed.toLowerCase().startsWith('hearthchat://')) {
    try {
      const normalizedUri = trimmed.replace(/^hearthchat:\/\//i, 'https://hearthchat.invalid/');
      const parsed = new URL(normalizedUri);
      const domainParam = parsed.searchParams.get('domain') ?? parsed.searchParams.get('url') ?? '';
      const familyIdParam = parsed.searchParams.get('familyId') ?? undefined;
      const fallbackParams = parsed.searchParams.getAll('fallback');
      const norm = normalizeHttpsUrl(domainParam);
      if (!norm.ok) return norm;
      const merged = mergeUniqueDomains([norm.url], fallbackParams);
      return { ok: true, domain: norm.url, familyId: familyIdParam, fallbackDomains: merged };
    } catch {
      return { ok: false, error: '接入链路格式无效，请重新粘贴' };
    }
  }

  if (trimmed.startsWith('{') && trimmed.endsWith('}')) {
    try {
      const json = JSON.parse(trimmed) as {
        domain?: string;
        serverUrl?: string;
        url?: string;
        familyId?: string;
        fallbackDomains?: string[];
      };
      const rawDomain = json.domain ?? json.serverUrl ?? json.url ?? '';
      const norm = normalizeHttpsUrl(rawDomain);
      if (!norm.ok) return norm;
      const merged = mergeUniqueDomains([norm.url], json.fallbackDomains);
      return { ok: true, domain: norm.url, familyId: json.familyId, fallbackDomains: merged };
    } catch {
      return { ok: false, error: 'JSON 连接配置解析失败' };
    }
  }

  const norm = normalizeHttpsUrl(trimmed);
  if (!norm.ok) return norm;
  return { ok: true, domain: norm.url, fallbackDomains: [norm.url] };
}

function encodeVaultMap(data: Record<string, string[]>): string {
  const json = JSON.stringify(data);
  const bytes = new TextEncoder().encode(json);
  let bin = '';
  for (let i = 0; i < bytes.length; i += 1) {
    bin += String.fromCharCode(bytes[i]);
  }
  return `HCV1:${btoa(bin)}`;
}

function decodeVaultMap(raw: string | null): Record<string, string[]> | null {
  if (!raw || !raw.startsWith('HCV1:')) return null;
  try {
    const bin = atob(raw.slice(5));
    const bytes = new Uint8Array(bin.length);
    for (let i = 0; i < bin.length; i += 1) {
      bytes[i] = bin.charCodeAt(i);
    }
    const json = new TextDecoder().decode(bytes);
    const parsed = JSON.parse(json) as Record<string, string[]>;
    if (!parsed || typeof parsed !== 'object') return null;
    return parsed;
  } catch {
    return null;
  }
}

function deterministicPasscode16(seed: string): string {
  const alphabet = 'ABCDEFGHJKLMNPQRSTUVWXYZ23456789';
  let h = 2166136261;
  let out = '';
  for (let i = 0; i < 16; i += 1) {
    const ch = seed.charCodeAt(i % seed.length) || 71;
    h = Math.imul(h ^ (ch + i * 37), 16777619) >>> 0;
    out += alphabet[h % alphabet.length];
  }
  return out;
}

function pseudoBase64(seedText: string, len: number): string {
  const alphabet = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/';
  let result = '';
  let acc = 17;
  for (let i = 0; i < len; i += 1) {
    const ch = seedText.charCodeAt(i % seedText.length) || 42;
    acc = (acc * 31 + ch + i * 13) % 65535;
    result += alphabet[acc % alphabet.length];
  }
  return result;
}

function buildHc2EnrollmentItem(params: {
  role: AdminRole;
  memberLabel: string;
  boundFamilyId?: string;
  encodeBase64: (text: string) => string;
}): IssuedHc2Code {
  const now = Date.now();
  const authKey = `tskey-auth-single-${now.toString(36)}`;
  // Pure tsnet single-use enrollment: no tunnel domain required upfront.
  // Once Admin configures tunnel/domains later, they are pushed automatically over tsnet.
  const code = `HC2:${params.encodeBase64(
    JSON.stringify({
      t: 'hearth-family.ts.net',
      k: authKey,
      m: params.memberLabel,
      role: params.role,
      familyId: params.boundFamilyId,
    })
  )}`;
  return {
    code,
    authKey,
    memberLabel: params.memberLabel,
    used: false,
    issuedBy: params.role,
    createdAt: now,
  };
}

function createFixedRooms(baseTs: number): ChatRoom[] {
  return [
    {
      id: 'channel-family',
      name: '家庭',
      description: '家庭日常沟通交流，默认全体成员可见',
      createdAt: baseTs + 1,
      isPublic: false,
      visibleToAll: true,
      visibleMemberIds: [],
      channelKey: 'family',
      aiEnabled: false,
      autoCleanDays: 0,
    },
    {
      id: 'channel-homework',
      name: '作业',
      description: '发送孩子作业照片或题目，开启 AI 后自动生成通俗辅导',
      createdAt: baseTs + 2,
      isPublic: false,
      visibleToAll: true,
      visibleMemberIds: [],
      channelKey: 'homework',
      aiEnabled: true,
      autoCleanDays: 0,
    },
    {
      id: 'channel-table',
      name: '表格',
      description: '发送图片或杂乱文本，开启 AI 后自动整理成规范表格',
      createdAt: baseTs + 3,
      isPublic: false,
      visibleToAll: true,
      visibleMemberIds: [],
      channelKey: 'table',
      aiEnabled: true,
      autoCleanDays: 0,
    },
    {
      id: 'channel-tasks',
      name: '任务',
      description: '家庭待办分工与事项提醒',
      createdAt: baseTs + 4,
      isPublic: false,
      visibleToAll: true,
      visibleMemberIds: [],
      channelKey: 'tasks',
      aiEnabled: false,
      autoCleanDays: 0,
    },
    {
      id: 'channel-private',
      name: '私密',
      description: '私密交流频道，仅允许进入的成员可见标签，记录由主管理端加密存储',
      createdAt: baseTs + 5,
      isPrivate: true,
      isPublic: false,
      visibleToAll: false,
      visibleMemberIds: [],
      channelKey: 'private',
      aiEnabled: false,
      autoCleanDays: 0,
    },
  ];
}

function parseImageForAi(rawText: string): {
  imageBase64?: string;
  imageMimeType?: string;
  text: string;
} {
  const prefix = '__HEARTH_IMAGE__:';
  if (!rawText.startsWith(prefix)) {
    return { text: rawText.trim() };
  }
  const rest = rawText.slice(prefix.length);
  const pipeIdx = rest.indexOf('|');
  const header = pipeIdx >= 0 ? rest.slice(0, pipeIdx) : rest;
  const caption = pipeIdx >= 0 ? rest.slice(pipeIdx + 1).trim() : '';
  const semiIdx = header.indexOf(';');
  const imageMimeType = semiIdx >= 0 ? header.slice(0, semiIdx) || 'image/jpeg' : 'image/jpeg';
  const imageBase64 = semiIdx >= 0 ? header.slice(semiIdx + 1).trim() : header.trim();
  return { imageBase64, imageMimeType, text: caption };
}

const ADMIN_1_PASSCODE = deterministicPasscode16('admin-13800138000-fam1');
const MOM_1_PASSCODE = deterministicPasscode16('member-13800138001-fam1');
const AUNT_1_PASSCODE = deterministicPasscode16('member-13800138009-fam1');
const ADMIN_2_PASSCODE = deterministicPasscode16('admin-13900139000-fam2');
const UNCLE_2_PASSCODE = deterministicPasscode16('member-13900139001-fam2');

const INITIAL_FAMILIES: FamilyBackendInstance[] = [
  {
    key: 'fam-1',
    server: {
      running: true,
      familyName: '加密空间 Alpha',
      port: 3000,
      tunnelKind: 'dedicated',
      tunnelProtocol: 'http2',
      tunnelRunning: true,
      tunnelPublicUrl: 'https://chat-alpha.example.com',
      fallbackDomains: [
        'https://chat-alpha.example.com',
        'https://bak1-alpha.example.com',
        'https://bak2-alpha.example.com',
      ],
      tunnelToken: 'demo-tunnel-token-fam1',
      paired: true,
      boundFamilyId: '4a9f2c10-8e3b-4d7a-9b12-100000000001',
      authorizedAdminAccount: '13800138000',
      adminPasscode: ADMIN_1_PASSCODE,
      registrationLocked: false,
      authorizedPhones: [
        {
          phone: '13800138000',
          note: '管理员（Alex）',
          passcode: ADMIN_1_PASSCODE,
          usedByMemberId: 'u-alex',
          usedByDisplayName: 'Alex',
          createdAt: BASE_TIME - 30 * 60_000,
        },
        {
          phone: '13800138001',
          note: 'Mia',
          passcode: MOM_1_PASSCODE,
          usedByMemberId: 'u-mia',
          usedByDisplayName: 'Mia',
          createdAt: BASE_TIME - 25 * 60_000,
        },
        {
          phone: '13800138009',
          note: '待口令注册',
          passcode: AUNT_1_PASSCODE,
          usedByMemberId: null,
          usedByDisplayName: null,
          createdAt: BASE_TIME - 5 * 60_000,
        },
      ],
    },
    members: [
      { id: 'u-alex', phone: '13800138000', displayName: 'Alex', roleLabel: '管理员', online: true, pin: '1234', isAdmin: true },
      { id: 'u-mia', phone: '13800138001', displayName: 'Mia', roleLabel: '成员', online: true, pin: '1234', isAdmin: false },
    ],
    rooms: createFixedRooms(1700000000000),
    messages: [],
  },
  {
    key: 'fam-2',
    server: {
      running: true,
      familyName: '加密空间 Beta',
      port: 3000,
      tunnelKind: 'dedicated',
      tunnelProtocol: 'http2',
      tunnelRunning: true,
      tunnelPublicUrl: 'https://chat-beta.example.com',
      fallbackDomains: [
        'https://chat-beta.example.com',
        'https://bak1-beta.example.com',
      ],
      tunnelToken: 'demo-tunnel-token-fam2',
      paired: true,
      boundFamilyId: '4a9f2c10-8e3b-4d7a-9b12-100000000002',
      authorizedAdminAccount: '13900139000',
      adminPasscode: ADMIN_2_PASSCODE,
      registrationLocked: false,
      authorizedPhones: [
        {
          phone: '13900139000',
          note: '管理员（Leo）',
          passcode: ADMIN_2_PASSCODE,
          usedByMemberId: 'u2-leo',
          usedByDisplayName: 'Leo',
          createdAt: BASE_TIME - 30 * 60_000,
        },
        {
          phone: '13900139001',
          note: 'Kai',
          passcode: UNCLE_2_PASSCODE,
          usedByMemberId: 'u2-kai',
          usedByDisplayName: 'Kai',
          createdAt: BASE_TIME - 20 * 60_000,
        },
      ],
    },
    members: [
      { id: 'u2-leo', phone: '13900139000', displayName: 'Leo', roleLabel: '管理员', online: true, pin: '1234', isAdmin: true },
      { id: 'u2-kai', phone: '13900139001', displayName: 'Kai', roleLabel: '成员', online: true, pin: '1234', isAdmin: false },
    ],
    rooms: createFixedRooms(1700000010000),
    messages: [],
  },
  {
    key: 'fam-3',
    server: {
      running: false,
      familyName: '待激活后端 #1',
      port: 3000,
      tunnelKind: 'dedicated',
      tunnelProtocol: 'http2',
      tunnelRunning: false,
      tunnelPublicUrl: '',
      fallbackDomains: [],
      tunnelToken: '',
      paired: false,
      boundFamilyId: '4a9f2c10-8e3b-4d7a-9b12-100000000003',
      authorizedAdminAccount: '',
      adminPasscode: '',
      registrationLocked: false,
      authorizedPhones: [],
    },
    members: [],
    rooms: createFixedRooms(1700000020000),
    messages: [],
  },
  {
    key: 'fam-4',
    server: {
      running: false,
      familyName: '待激活后端 #2',
      port: 3000,
      tunnelKind: 'dedicated',
      tunnelProtocol: 'http2',
      tunnelRunning: false,
      tunnelPublicUrl: '',
      fallbackDomains: [],
      tunnelToken: '',
      paired: false,
      boundFamilyId: '4a9f2c10-8e3b-4d7a-9b12-100000000004',
      authorizedAdminAccount: '',
      adminPasscode: '',
      registrationLocked: false,
      authorizedPhones: [],
    },
    members: [],
    rooms: createFixedRooms(1700000030000),
    messages: [],
  },
];

const INITIAL_SAVED_ACCOUNTS: SavedFrontendAccount[] = [
  {
    accountKey: '4a9f2c10-8e3b-4d7a-9b12-100000000001::u-mia',
    familyKey: 'fam-1',
    familyId: '4a9f2c10-8e3b-4d7a-9b12-100000000001',
    familyName: '加密空间 Alpha',
    serverUrl: 'https://chat-alpha.example.com',
    fallbackDomains: [
      'https://chat-alpha.example.com',
      'https://bak1-alpha.example.com',
      'https://bak2-alpha.example.com',
    ],
    userId: 'u-mia',
    phone: '13800138001',
    displayName: 'Mia',
    roleLabel: '成员',
    isAdmin: false,
    passphrase: 'auto-family-cipher-fam1',
    loggedIn: true,
  },
];

const FAM1_INITIAL_DISTRIBUTED_MSGS: ChatMessage[] = [
  {
    id: 'm-1',
    roomId: 'channel-family',
    senderId: 'u-mia',
    senderName: 'Mia',
    senderRole: '成员',
    plaintext: '采购清单已核对完成，合计 45 元，晚上到家后对一下账单，顺便约个多人视频聊聊周末安排。',
    ciphertextPreview: 'k9xP2mQ8+vL4R9nT7wZ1aB6cD3eF5gH0==',
    ivPreview: '7fA29cB1e4D0',
    createdAt: BASE_TIME - 18 * 60_000,
  },
  {
    id: 'm-2',
    roomId: 'channel-family',
    senderId: 'u-alex',
    senderName: 'Alex',
    senderRole: '管理员',
    plaintext: '收到，主备兜底域名列表也已自动下发保存到大家设备里。',
    ciphertextPreview: 'm3N8pQ1rS5tU9vW2xY4zA7bC0dE6fG8h==',
    ivPreview: '91cE04aF28b7',
    createdAt: BASE_TIME - 12 * 60_000,
  },
];

const FAM2_INITIAL_DISTRIBUTED_MSGS: ChatMessage[] = [
  {
    id: 'm2-1',
    roomId: 'channel-family',
    senderId: 'u2-leo',
    senderName: 'Leo',
    senderRole: '管理员',
    plaintext: '自有域名隧道及备用节点已联通，后续消息会严格按登录昵称展示。',
    ciphertextPreview: 'r4K9tW2xY6uI8oP0aS3dF5gH9jK1lZ7p==',
    ivPreview: '4bD920eF61c3',
    createdAt: BASE_TIME - 24 * 60_000,
  },
];

const INITIAL_DISTRIBUTED_MESSAGES: Record<string, ChatMessage[]> = {
  'fam-1::u-alex': [...FAM1_INITIAL_DISTRIBUTED_MSGS],
  'fam-1::u-mia': [...FAM1_INITIAL_DISTRIBUTED_MSGS],
  'fam-2::u2-leo': [...FAM2_INITIAL_DISTRIBUTED_MSGS],
  'fam-2::u2-kai': [...FAM2_INITIAL_DISTRIBUTED_MSGS],
};

export default function DualUiPreview() {
  const [activeInterface, setActiveInterface] = useState<ActiveInterface>('frontend');
  const [families, setFamilies] = useState<FamilyBackendInstance[]>(INITIAL_FAMILIES);
  const [distributedMessagesByMember, setDistributedMessagesByMember] =
    useState<Record<string, ChatMessage[]>>(INITIAL_DISTRIBUTED_MESSAGES);
  const [selectedBackendKey, setSelectedBackendKey] = useState<string>('fam-3');
  const activeBackendKey = selectedBackendKey;
  const [savedAccounts, setSavedAccounts] = useState<SavedFrontendAccount[]>(INITIAL_SAVED_ACCOUNTS);
  const [activeAccountKey, setActiveAccountKey] = useState<string>(INITIAL_SAVED_ACCOUNTS[0].accountKey);
  const [latestAuthorizedEntry, setLatestAuthorizedEntry] = useState<AuthorizedPhoneEntry | null>(null);
  const [aiPendingRoomId, setAiPendingRoomId] = useState<string | null>(null);
  const [aiError, setAiError] = useState<string | null>(null);
  const [, setCopiedText] = useState('');
  const [memberChatPolicyByKey, setMemberChatPolicyByKey] = useState<
    Record<string, { memoryOnlyChat: boolean; localAutoCleanMinutes: number }>
  >({});

  // Unified App Lock & OTP Self-Hosted Network State (mirrors ProfileAndDomainPane + AdminActivity)
  const [appLockPin, setAppLockPin] = useState<string>('');
  const [appLocked, setAppLocked] = useState<boolean>(false);
  const [adminAuthorized, setAdminAuthorized] = useState<boolean>(false);
  const [selfHostedConsoleOpen, setSelfHostedConsoleOpen] = useState<boolean>(false);
  const [meshConfigByFamily, setMeshConfigByFamily] = useState<
    Record<string, { controlUrl: string; hostTsTarget: string }>
  >({
    'fam-1': { controlUrl: '', hostTsTarget: 'hearth-family.ts.net' },
    'fam-2': { controlUrl: '', hostTsTarget: 'hearth-beta.ts.net' },
    'fam-3': { controlUrl: '', hostTsTarget: 'hearth-my-node.ts.net' },
    'fam-4': { controlUrl: '', hostTsTarget: 'hearth-node4.ts.net' },
  });
  const [safariAccountKey, setSafariAccountKey] = useState<string>('4a9f2c10-8e3b-4d7a-9b12-100000000001::u-alex');

  // Member Encrypted Fallback Domain Vault (persisted in localStorage keyed by familyId)
  const [memberDomainVault, setMemberDomainVault] = useState<Record<string, string[]>>({
    '4a9f2c10-8e3b-4d7a-9b12-100000000001': [
      'https://chat-alpha.example.com',
      'https://bak1-alpha.example.com',
      'https://bak2-alpha.example.com',
    ],
    '4a9f2c10-8e3b-4d7a-9b12-100000000002': [
      'https://chat-beta.example.com',
      'https://bak1-beta.example.com',
    ],
  });
  const [activeDomainByFamily, setActiveDomainByFamily] = useState<Record<string, string>>({
    'fam-1': 'https://chat-alpha.example.com',
    'fam-2': 'https://chat-beta.example.com',
  });
  const [simulatedPrimaryDownByFamily, setSimulatedPrimaryDownByFamily] = useState<Record<string, boolean>>({});
  const [simulatedStandbyDownByFamily, setSimulatedStandbyDownByFamily] = useState<Record<string, boolean>>({});
  const [standbyBufferMessagesByFamily, setStandbyBufferMessagesByFamily] = useState<Record<string, ChatMessage[]>>({});
  const [p2pOutboxMessagesByFamily, setP2pOutboxMessagesByFamily] = useState<Record<string, ChatMessage[]>>({});
  const [p2pIncomingMessagesByFamily, setP2pIncomingMessagesByFamily] = useState<Record<string, ChatMessage[]>>({});
  const [lastFailbackReportByFamily, setLastFailbackReportByFamily] = useState<Record<string, string | null>>({});

  // Multi-Party Video Chat State
  const [remoteVideoPeersByFamily, setRemoteVideoPeersByFamily] = useState<Record<string, VideoRoomParticipant[]>>({
    'fam-1': [
      { id: 'u-mia', displayName: 'Mia', roleLabel: '成员', micMuted: false, camOff: false },
    ],
    'fam-2': [
      { id: 'u2-kai', displayName: 'Kai', roleLabel: '成员', micMuted: false, camOff: false },
    ],
  });
  const [inVideoRoomByFamily, setInVideoRoomByFamily] = useState<Record<string, boolean>>({});
  const [invitedVideoMemberIdsByFamily, setInvitedVideoMemberIdsByFamily] = useState<Record<string, string[]>>({});
  const [videoHostNameByFamily, setVideoHostNameByFamily] = useState<Record<string, string>>({});
  const [myVideoMicMuted, setMyVideoMicMuted] = useState(false);
  const [myVideoCamOff, setMyVideoCamOff] = useState(false);

  // Kept strictly in Admin console state (never exposed to Member UI)
  const [otpVerifyUrlByFamily, setOtpVerifyUrlByFamily] = useState<Record<string, string>>({
    'fam-1': 'https://v0v0.cc.cd',
    'fam-2': 'https://v0v0.cc.cd',
    'fam-3': 'https://v0v0.cc.cd',
    'fam-4': 'https://v0v0.cc.cd',
  });
  const [usedActivationPasscodes, setUsedActivationPasscodes] = useState<Set<string>>(
    () => new Set(['USED-DEMO-CODE-999'])
  );

  const [consoleAdminByFamily, setConsoleAdminByFamily] = useState<Record<string, ConsoleAdminState>>({
    'fam-1': {
      configured: true,
      unlocked: true,
      hasPassword: true,
      username: '13800138000',
      displayName: 'Alex',
      error: null,
    },
    'fam-2': {
      configured: true,
      unlocked: false,
      hasPassword: true,
      username: '13900139000',
      displayName: 'Leo',
      error: null,
    },
    'fam-3': {
      configured: false,
      unlocked: false,
      hasPassword: false,
      username: '',
      displayName: '',
      error: null,
    },
    'fam-4': {
      configured: false,
      unlocked: false,
      hasPassword: false,
      username: '',
      displayName: '',
      error: null,
    },
  });
  const [consoleSecretByFamily, setConsoleSecretByFamily] = useState<Record<string, string>>({
    'fam-1': '1234',
    'fam-2': '1234',
  });
  const [adminChatLoggedOutByFamily, setAdminChatLoggedOutByFamily] = useState<Record<string, boolean>>({});

  // Admin-only Tailscale tsnet + Symmetric Primary/Standby Admin state
  const [adminRoleByFamily, setAdminRoleByFamily] = useState<Record<string, AdminRole>>({
    'fam-1': 'primary',
    'fam-2': 'primary',
  });
  const [aclPushedByFamily, setAclPushedByFamily] = useState<Record<string, boolean>>({
    'fam-1': true,
    'fam-2': true,
  });
  const [issuedHc2ByFamily, setIssuedHc2ByFamily] = useState<Record<string, IssuedHc2Code[]>>({
    'fam-1': [
      {
        code: 'HC2:eyJ0IjoiaGVhcnRoLWZhbWlseS50cy5uZXQiLCJrIjoidHNrZXktYXV0aC1kZW1vLW9uZS10aW1lLTAwMSIsIm0iOiLlpbbppobmiYvmnLoiLCJyb2xlIjoicHJpbWFyeSJ9',
        authKey: 'tskey-auth-demo-one-time-001',
        memberLabel: '爸爸手机',
        used: false,
        issuedBy: 'primary',
        createdAt: BASE_TIME,
      },
      {
        code: 'HC2:eyJ0IjoiaGVhcnRoLWZhbWlseS50cy5uZXQiLCJrIjoidHNrZXktYXV0aC1kZW1vLXVzZWQtMDAyIiwibSI6IuWmiOWmiOaJi+acuiIsInJvbGUiOiJzdGFuZGJ5In0=',
        authKey: 'tskey-auth-demo-used-002',
        memberLabel: '妹妹平板',
        used: true,
        usedBy: 'hearth-member-ipad',
        issuedBy: 'standby',
        createdAt: BASE_TIME - 60_000,
      },
    ],
  });
  const [tsnetDevicesByFamily, setTsnetDevicesByFamily] = useState<Record<string, TailscaleDevice[]>>({
    'fam-1': [
      {
        id: 'dev-admin-home',
        hostname: 'hearth-home-primary-admin',
        ip: '100.64.0.10',
        os: 'Android 14',
        online: true,
        tags: ['tag:hearth-admin'],
        joinedAt: BASE_TIME,
      },
      {
        id: 'dev-admin-standby',
        hostname: 'hearth-admin-standby-phone',
        ip: '100.64.0.11',
        os: 'Android 15',
        online: true,
        tags: ['tag:hearth-admin'],
        joinedAt: BASE_TIME + 1000,
      },
      {
        id: 'dev-member-1',
        hostname: 'hearth-member-pixel8',
        ip: '100.64.0.12',
        os: 'Android 14',
        online: true,
        tags: ['tag:hearth-member'],
        joinedAt: BASE_TIME + 2000,
      },
    ],
  });
  const [newDeviceAlertByFamily, setNewDeviceAlertByFamily] = useState<
    Record<string, { hostname: string; ip: string; code: string } | null>
  >({});

  // Load encrypted domain vault & member chat retention policies from localStorage on client mount
  useEffect(() => {
    if (typeof window === 'undefined') return;
    let active = true;
    const rawVault = window.localStorage.getItem(DOMAIN_VAULT_STORAGE_KEY);
    const decoded = decodeVaultMap(rawVault);
    const rawPolicy = window.localStorage.getItem('hc_member_chat_policy_v1');
    Promise.resolve().then(() => {
      if (!active) return;
      if (decoded) {
        setMemberDomainVault((prev) => ({ ...prev, ...decoded }));
      }
      if (rawPolicy) {
        try {
          const parsed = JSON.parse(rawPolicy) as Record<
            string,
            { memoryOnlyChat?: boolean; localAutoCleanMinutes?: number }
          >;
          const clean: Record<string, { memoryOnlyChat: boolean; localAutoCleanMinutes: number }> = {};
          Object.entries(parsed).forEach(([k, v]) => {
            clean[k] = {
              memoryOnlyChat: Boolean(v?.memoryOnlyChat),
              localAutoCleanMinutes: Math.max(0, Number(v?.localAutoCleanMinutes || 0)),
            };
          });
          setMemberChatPolicyByKey(clean);
        } catch {
          // Ignore malformed local preference
        }
      }
    });
    return () => {
      active = false;
    };
  }, []);

  const persistVaultDomains = (familyId: string, domains: string[]) => {
    const clean = mergeUniqueDomains(domains);
    setMemberDomainVault((prev) => {
      const next = { ...prev, [familyId]: clean };
      if (typeof window !== 'undefined') {
        try {
          window.localStorage.setItem(DOMAIN_VAULT_STORAGE_KEY, encodeVaultMap(next));
        } catch {
          // Ignore storage quota errors in restricted preview sandboxes
        }
      }
      return next;
    });
    return clean;
  };

  const activeAccount =
    savedAccounts.find((a) => a.accountKey === activeAccountKey) ?? savedAccounts[0] ?? null;
  const activeFrontendFamily =
    families.find((f) => f.key === activeAccount?.familyKey) ?? families[0];
  const activeBackendFamily =
    families.find((f) => f.key === activeBackendKey) ?? families[0];
  const currentFrontendMember =
    activeAccount && activeAccount.loggedIn
      ? activeFrontendFamily.members.find((m) => m.id === activeAccount.userId) ?? null
      : null;
  const visibleFrontendRooms = activeFrontendFamily.rooms.filter((room) => {
    if (room.id.startsWith('dm:')) {
      return currentFrontendMember
        ? (room.visibleMemberIds ?? []).includes(currentFrontendMember.id)
        : false;
    }
    if (room.isPrivate) {
      return currentFrontendMember
        ? (room.visibleMemberIds ?? []).includes(currentFrontendMember.id)
        : false;
    }
    if (room.visibleToAll !== false) return true;
    if (currentFrontendMember?.isAdmin) return true;
    return currentFrontendMember
      ? (room.visibleMemberIds ?? []).includes(currentFrontendMember.id)
      : false;
  });

  const activeConsoleAdmin = consoleAdminByFamily[activeBackendFamily.key] ?? {
    configured: false,
    unlocked: false,
    hasPassword: false,
    username: '',
    displayName: '',
    error: null,
  };

  const updateFamily = (
    familyKey: string,
    updater: (fam: FamilyBackendInstance) => FamilyBackendInstance
  ) => {
    setFamilies((prev) => prev.map((fam) => (fam.key === familyKey ? updater(fam) : fam)));
  };

  useEffect(() => {
    const timer = setInterval(() => {
      const now = Date.now();
      setFamilies((prev) =>
        prev.map((fam) => {
          const cutoffs = new Map<string, number>();
          fam.rooms.forEach((r) => {
            if ((r.autoCleanDays ?? 0) > 0) {
              cutoffs.set(r.id, now - (r.autoCleanDays ?? 0) * 86_400_000);
            }
          });
          if (cutoffs.size === 0) return fam;
          const nextMessages = fam.messages.filter((m) => {
            const cutoff = cutoffs.get(m.roomId);
            return cutoff === undefined || m.createdAt >= cutoff;
          });
          if (nextMessages.length === fam.messages.length) return fam;
          return { ...fam, messages: nextMessages };
        })
      );
      setDistributedMessagesByMember((prev) => {
        let changed = false;
        const next: Record<string, ChatMessage[]> = { ...prev };
        Object.entries(memberChatPolicyByKey).forEach(([memberStorageKey, policy]) => {
          if (policy.localAutoCleanMinutes <= 0) return;
          const cutoff = now - policy.localAutoCleanMinutes * 60_000;
          const cur = next[memberStorageKey];
          if (!cur || cur.length === 0) return;
          const filtered = cur.filter((m) => m.createdAt >= cutoff);
          if (filtered.length !== cur.length) {
            next[memberStorageKey] = filtered;
            changed = true;
          }
        });
        return changed ? next : prev;
      });
    }, 60_000);
    return () => clearInterval(timer);
  }, [memberChatPolicyByKey]);

  const updateMemberChatPolicy = (
    memberStorageKey: string,
    updater: (cur: { memoryOnlyChat: boolean; localAutoCleanMinutes: number }) => {
      memoryOnlyChat: boolean;
      localAutoCleanMinutes: number;
    }
  ) => {
    if (!memberStorageKey) return;
    setMemberChatPolicyByKey((prev) => {
      const cur = prev[memberStorageKey] ?? { memoryOnlyChat: false, localAutoCleanMinutes: 0 };
      const updated = updater(cur);
      const next = { ...prev, [memberStorageKey]: updated };
      if (typeof window !== 'undefined') {
        try {
          window.localStorage.setItem('hc_member_chat_policy_v1', JSON.stringify(next));
        } catch {
          // Ignore storage errors
        }
      }
      return next;
    });
  };

  const applyLocalRetentionNow = (memberStorageKey: string, minutes: number) => {
    if (!memberStorageKey || minutes <= 0) return;
    const cutoff = Date.now() - minutes * 60_000;
    setDistributedMessagesByMember((prev) => {
      const list = prev[memberStorageKey];
      if (!list || list.length === 0) return prev;
      const filtered = list.filter((m) => m.createdAt >= cutoff);
      if (filtered.length === list.length) return prev;
      return { ...prev, [memberStorageKey]: filtered };
    });
  };

  const clearMemberLocalAll = (memberStorageKey: string, familyKey: string) => {
    if (memberStorageKey) {
      setDistributedMessagesByMember((prev) => ({
        ...prev,
        [memberStorageKey]: [],
      }));
    }
    setP2pOutboxMessagesByFamily((prev) => ({ ...prev, [familyKey]: [] }));
    setP2pIncomingMessagesByFamily((prev) => ({ ...prev, [familyKey]: [] }));
  };

  const alphaUrl = families[0]?.server.tunnelPublicUrl ?? 'https://chat-alpha.example.com';
  const betaUrl = families[1]?.server.tunnelPublicUrl ?? 'https://chat-beta.example.com';

  const memberPresets: PasscodePreset[] = [
    {
      label: 'Mia (Alpha 成员)',
      mode: 'password',
      targetInput: alphaUrl,
      account: '13800138001',
      phone: '13800138001',
      passcode: MOM_1_PASSCODE,
      displayName: 'Mia',
      password: '1234',
    },
    {
      label: 'Kai (Beta 成员)',
      mode: 'password',
      targetInput: betaUrl,
      account: '13900139001',
      phone: '13900139001',
      passcode: UNCLE_2_PASSCODE,
      displayName: 'Kai',
      password: '1234',
    },
    {
      label: 'Nina (待口令注册)',
      mode: 'passcode',
      targetInput: alphaUrl,
      account: '13800138009',
      phone: '13800138009',
      passcode: AUNT_1_PASSCODE,
      displayName: 'Nina',
      password: '1234',
    },
  ];

  const presets: PasscodePreset[] = [
    {
      label: 'Alex (Alpha 管理员)',
      mode: 'password',
      targetInput: alphaUrl,
      account: '13800138000',
      phone: '13800138000',
      passcode: ADMIN_1_PASSCODE,
      displayName: 'Alex',
      password: '1234',
    },
    {
      label: 'Mia (Alpha 成员)',
      mode: 'password',
      targetInput: alphaUrl,
      account: '13800138001',
      phone: '13800138001',
      passcode: MOM_1_PASSCODE,
      displayName: 'Mia',
      password: '1234',
    },
    {
      label: 'Leo (Beta 管理员)',
      mode: 'password',
      targetInput: betaUrl,
      account: '13900139000',
      phone: '13900139000',
      passcode: ADMIN_2_PASSCODE,
      displayName: 'Leo',
      password: '1234',
    },
    {
      label: 'Nina (待口令注册)',
      mode: 'passcode',
      targetInput: alphaUrl,
      account: '13800138009',
      phone: '13800138009',
      passcode: AUNT_1_PASSCODE,
      displayName: 'Nina',
      password: '1234',
    },
  ];

  const availableBackendTargets: AvailableBackendTarget[] = families
    .filter(
      (f) =>
        Boolean(f.server.tunnelPublicUrl) ||
        (issuedHc2ByFamily[f.key] ?? []).some((item) => !item.used)
    )
    .map((f) => {
      const domain = (f.server.tunnelPublicUrl ?? '').trim().replace(/\/+$/, '');
      const fallbacks = (f.server.fallbackDomains ?? []).filter(
        (d) => d.toLowerCase() !== domain.toLowerCase()
      );
      const fallbackQuery = fallbacks.map((d) => `&fallback=${encodeURIComponent(d)}`).join('');
      const unusedHc2 = (issuedHc2ByFamily[f.key] ?? []).find((item) => !item.used);
      return {
        familyKey: f.key,
        familyName: f.server.familyName,
        domain,
        fallbackDomains: f.server.fallbackDomains,
        connectPayload: domain
          ? `hearthchat://connect?domain=${encodeURIComponent(domain)}&familyId=${encodeURIComponent(f.server.boundFamilyId)}&name=${encodeURIComponent(f.server.familyName)}${fallbackQuery}`
          : '',
        unusedHc2Code: unusedHc2?.code,
        unusedHc2Label: unusedHc2?.memberLabel,
        running: f.server.running && (f.server.tunnelRunning || Boolean(unusedHc2)),
      };
    });

  const redeemHc2Enrollment = (
    familyKey: string,
    hc2AuthKey: string | undefined,
    memberDisplayName: string
  ) => {
    if (!hc2AuthKey) return;
    setIssuedHc2ByFamily((prev) => ({
      ...prev,
      [familyKey]: (prev[familyKey] ?? []).map((item) =>
        item.authKey === hc2AuthKey
          ? { ...item, used: true, usedBy: memberDisplayName }
          : item
      ),
    }));
    const existingList = tsnetDevicesByFamily[familyKey] ?? [];
    const nextOctet = 20 + existingList.length + 1;
    const assignedIp = `100.64.0.${nextOctet}`;
    const safeHost = `member-${memberDisplayName.toLowerCase().replace(/[^a-z0-9\u4e00-\u9fa5]+/gi, '-')}`;
    setTsnetDevicesByFamily((prev) => {
      const current = prev[familyKey] ?? [];
      if (current.some((d) => d.id === `dev-${hc2AuthKey}`)) return prev;
      return {
        ...prev,
        [familyKey]: [
          ...current,
          {
            id: `dev-${hc2AuthKey}`,
            hostname: safeHost,
            ip: assignedIp,
            os: 'Android APK (tsnet)',
            online: true,
            tags: ['tag:hearth-member'],
            joinedAt: Date.now(),
          },
        ],
      };
    });
    setNewDeviceAlertByFamily((prev) => ({
      ...prev,
      [familyKey]: {
        hostname: `${memberDisplayName} (${safeHost})`,
        ip: assignedIp,
        code: hc2AuthKey,
      },
    }));
  };

  const findFamilyByTarget = (
    rawInput: string
  ):
    | {
        ok: true;
        family: FamilyBackendInstance;
        serverUrl: string;
        fallbackDomains: string[];
        usedFallback: boolean;
        connectionMode: 'tsnet' | 'tunnel';
        hc2Code?: string;
        hc2AuthKey?: string;
        hc2MemberLabel?: string;
      }
    | { ok: false; error: string } => {
    const parsed = parseTargetInput(rawInput);
    if (!parsed.ok) return parsed;
    const targetDomain = parsed.domain.toLowerCase();
    const matched = families.find((f) => {
      if (parsed.hc2AuthKey) {
        const hasIssued = (issuedHc2ByFamily[f.key] ?? []).some(
          (item) => item.authKey === parsed.hc2AuthKey
        );
        if (hasIssued) return true;
      }
      if (parsed.familyId && f.server.boundFamilyId === parsed.familyId) return true;
      if (targetDomain) {
        const primary = (f.server.tunnelPublicUrl ?? '').trim().replace(/\/+$/, '').toLowerCase();
        const familyFallbacks = (f.server.fallbackDomains ?? []).map((d) => d.toLowerCase());
        const vaultFallbacks = (memberDomainVault[f.server.boundFamilyId] ?? []).map((d) => d.toLowerCase());
        if (primary === targetDomain) return true;
        if (familyFallbacks.includes(targetDomain) || vaultFallbacks.includes(targetDomain)) return true;
      }
      return false;
    });
    if (!matched) {
      return {
        ok: false,
        error: parsed.hc2Code
          ? '未找到签发该 HC2: 授权码的家庭管理端，请向管理员确认或重新生成'
          : `无法连接到 ${parsed.domain}（未找到对应运行中的家庭服务端，可在管理设置端配置该域名并启动隧道）`,
      };
    }

    if (parsed.hc2AuthKey) {
      const issuedMatch = (issuedHc2ByFamily[matched.key] ?? []).find(
        (item) => item.authKey === parsed.hc2AuthKey
      );
      if (issuedMatch?.used) {
        return {
          ok: false,
          error: `该 HC2: 单次授权码已被「${issuedMatch.usedBy ?? '其他设备'}」核销作废，请联系管理员重新签发`,
        };
      }
      if (!matched.server.running) {
        return {
          ok: false,
          error: `家庭「${matched.server.familyName}」管理端核心服务尚未启动`,
        };
      }
      const primaryUrl = (matched.server.tunnelPublicUrl ?? '').replace(/\/+$/, '');
      const syncedDomains = mergeUniqueDomains(
        primaryUrl ? [primaryUrl] : [],
        matched.server.fallbackDomains,
        memberDomainVault[matched.server.boundFamilyId]
      );
      return {
        ok: true,
        family: matched,
        serverUrl: primaryUrl || 'https://hearth-family.ts.net:3000',
        fallbackDomains: syncedDomains,
        usedFallback: false,
        connectionMode: 'tsnet',
        hc2Code: parsed.hc2Code,
        hc2AuthKey: parsed.hc2AuthKey,
        hc2MemberLabel: parsed.hc2MemberLabel,
      };
    }

    if (!matched.server.running || !matched.server.tunnelRunning) {
      return {
        ok: false,
        error: `家庭「${matched.server.familyName}」隧道尚未启动，请先在「管理设置端」保存配置并启动隧道`,
      };
    }

    const primaryUrl = (matched.server.tunnelPublicUrl ?? parsed.domain).replace(/\/+$/, '');
    const mergedDomains = mergeUniqueDomains(
      [primaryUrl],
      matched.server.fallbackDomains,
      memberDomainVault[matched.server.boundFamilyId],
      parsed.fallbackDomains
    );
    const isPrimaryDown = Boolean(simulatedPrimaryDownByFamily[matched.key]);
    const isStandbyDown = Boolean(simulatedStandbyDownByFamily[matched.key]);
    let workingUrl = primaryUrl;
    let usedFallback = false;

    if (isPrimaryDown) {
      if (isStandbyDown) {
        return {
          ok: false,
          error: `主备管理端隧道当前均离线，网页端/iPhone 暂不可接入；已入网 APK 成员仍可在群内通过 tsnet 无中心 P2P 聊天`,
        };
      }
      const backupCandidate = mergedDomains.find(
        (d) => d.toLowerCase() !== primaryUrl.toLowerCase()
      );
      if (!backupCandidate) {
        return {
          ok: false,
          error: `主域名 ${primaryUrl} 当前不可达，且尚未缓存可用的备用兜底域名`,
        };
      }
      workingUrl = backupCandidate;
      usedFallback = true;
    }

    return {
      ok: true,
      family: matched,
      serverUrl: workingUrl,
      fallbackDomains: mergedDomains,
      usedFallback,
      connectionMode: 'tunnel',
    };
  };

  const handleProbeTargetOrDomain = (rawInput: string): ProbeServerResult => {
    const res = findFamilyByTarget(rawInput);
    if (!res.ok) return res;
    const stored = persistVaultDomains(res.family.server.boundFamilyId, res.fallbackDomains);
    setActiveDomainByFamily((prev) => ({
      ...prev,
      [res.family.key]: res.serverUrl,
    }));
    return {
      ok: true,
      serverUrl: res.serverUrl,
      familyId: res.family.server.boundFamilyId,
      familyName: res.family.server.familyName,
      registrationLocked: res.family.server.registrationLocked,
      fallbackDomains: stored,
      usedFallback: res.usedFallback,
      connectionMode: res.connectionMode,
      hc2Code: res.hc2Code,
      hc2MemberLabel: res.hc2MemberLabel,
    };
  };

  const handleConnectWithPassword = (params: {
    targetInput: string;
    account: string;
    password: string;
  }): { ok: true } | { ok: false; error: string } => {
    const targetRes = findFamilyByTarget(params.targetInput);
    if (!targetRes.ok) return targetRes;

    const cleanAcc = params.account.trim();
    const normAcc = normalizePhone(cleanAcc).toLowerCase();
    if (!cleanAcc) return { ok: false, error: '请输入账号（手机号或聊天昵称）' };
    if (!params.password) return { ok: false, error: '请输入登录密码' };

    const matchedFamily = targetRes.family;
    const member = matchedFamily.members.find(
      (m) =>
        (m.phone && normalizePhone(m.phone).toLowerCase() === normAcc) ||
        m.displayName.trim().toLowerCase() === cleanAcc.toLowerCase()
    );
    if (!member) {
      return { ok: false, error: '目标服务端未找到该账号，首次加入请切换到「16 位口令码注册」' };
    }
    if (member.pin !== params.password) {
      return { ok: false, error: '登录密码错误（演示默认 1234）' };
    }

    redeemHc2Enrollment(matchedFamily.key, targetRes.hc2AuthKey, member.displayName);

    const storedDomains = persistVaultDomains(
      matchedFamily.server.boundFamilyId,
      targetRes.fallbackDomains
    );
    setActiveDomainByFamily((prev) => ({
      ...prev,
      [matchedFamily.key]: targetRes.serverUrl,
    }));

    updateFamily(matchedFamily.key, (fam) => ({
      ...fam,
      members: fam.members.map((m) => (m.id === member.id ? { ...m, online: true } : m)),
    }));
    const accountKey = `${matchedFamily.server.boundFamilyId}::${member.id}`;
    const saved: SavedFrontendAccount = {
      accountKey,
      familyKey: matchedFamily.key,
      familyId: matchedFamily.server.boundFamilyId,
      familyName: matchedFamily.server.familyName,
      serverUrl: targetRes.serverUrl,
      fallbackDomains: storedDomains,
      userId: member.id,
      phone: member.phone,
      displayName: member.displayName,
      roleLabel: member.roleLabel,
      isAdmin: Boolean(member.isAdmin),
      passphrase: `auto-family-cipher-${matchedFamily.key}`,
      loggedIn: true,
    };
    setSavedAccounts((prev) => [
      saved,
      ...prev.filter(
        (a) =>
          a.accountKey !== accountKey &&
          !(a.familyKey === matchedFamily.key && a.userId === member.id)
      ),
    ]);
    setActiveAccountKey(accountKey);
    if (member.isAdmin) {
      setAdminChatLoggedOutByFamily((prev) => ({ ...prev, [matchedFamily.key]: false }));
    }
    return { ok: true };
  };

  const handleConnectWithPasscode = (params: {
    targetInput: string;
    phone: string;
    passcode: string;
    displayName: string;
    password: string;
  }): { ok: true } | { ok: false; error: string } => {
    const targetRes = findFamilyByTarget(params.targetInput);
    if (!targetRes.ok) return targetRes;

    const cleanPhone = normalizePhone(params.phone);
    const cleanCode = normalizePasscode(params.passcode);
    const cleanName = params.displayName.trim();
    const pwd = params.password.trim();

    if (cleanPhone.length < 3) return { ok: false, error: '请输入有效的授权手机号或账号（至少 3 位）' };
    if (cleanCode.length < 8) return { ok: false, error: '请输入有效的 16 位口令码' };
    if (pwd.length > 0 && pwd.length < 4) return { ok: false, error: '若设置登录密码，至少需要 4 位' };

    const matchedFamily = targetRes.family;
    const matchedEntry = matchedFamily.server.authorizedPhones.find(
      (item) => normalizePhone(item.phone) === cleanPhone && normalizePasscode(item.passcode) === cleanCode
    );

    if (!matchedEntry) {
      return { ok: false, error: '目标服务端校验失败：授权手机号或 16 位口令码不匹配' };
    }

    const storedDomains = persistVaultDomains(
      matchedFamily.server.boundFamilyId,
      targetRes.fallbackDomains
    );
    setActiveDomainByFamily((prev) => ({
      ...prev,
      [matchedFamily.key]: targetRes.serverUrl,
    }));

    const isAdmin =
      normalizePhone(matchedFamily.server.authorizedAdminAccount) === cleanPhone;
    const existingMember = matchedFamily.members.find(
      (m) => m.phone && normalizePhone(m.phone) === cleanPhone
    );

    if (existingMember) {
      if (pwd.length > 0 && existingMember.pin && existingMember.pin !== pwd) {
        return { ok: false, error: '登录密码错误（或留空直接以授权手机号 + 16 位口令码验证登录）' };
      }
      const nextDisplayName = cleanName || existingMember.displayName;
      redeemHc2Enrollment(matchedFamily.key, targetRes.hc2AuthKey, nextDisplayName);
      updateFamily(matchedFamily.key, (fam) => ({
        ...fam,
        members: fam.members.map((m) =>
          m.id === existingMember.id ? { ...m, displayName: nextDisplayName, online: true } : m
        ),
      }));
      const accountKey = `${matchedFamily.server.boundFamilyId}::${existingMember.id}`;
      const saved: SavedFrontendAccount = {
        accountKey,
        familyKey: matchedFamily.key,
        familyId: matchedFamily.server.boundFamilyId,
        familyName: matchedFamily.server.familyName,
        serverUrl: targetRes.serverUrl,
        fallbackDomains: storedDomains,
        userId: existingMember.id,
        phone: existingMember.phone,
        displayName: nextDisplayName,
        roleLabel: existingMember.roleLabel,
        isAdmin: Boolean(existingMember.isAdmin),
        passphrase: `auto-family-cipher-${matchedFamily.key}`,
        loggedIn: true,
      };
      setSavedAccounts((prev) => [
        saved,
        ...prev.filter(
          (a) =>
            a.accountKey !== accountKey &&
            !(a.familyKey === matchedFamily.key && a.userId === existingMember.id)
        ),
      ]);
      setActiveAccountKey(accountKey);
      if (existingMember.isAdmin) {
        setAdminChatLoggedOutByFamily((prev) => ({ ...prev, [matchedFamily.key]: false }));
      }
      return { ok: true };
    }

    if (!isAdmin && matchedFamily.server.registrationLocked) {
      return { ok: false, error: '管理员已开启新成员锁定，暂不接受新成员加入' };
    }
    if (!isAdmin && matchedFamily.members.length >= MAX_FAMILY_SLOTS) {
      return {
        ok: false,
        error: `该家庭已达 ${MAX_FAMILY_SLOTS} 个授权名额上限（含管理员）`,
      };
    }

    const resolvedName = cleanName || matchedEntry.note?.trim() || `成员${cleanPhone.slice(-4)}`;
    const newMember: FamilyMember = {
      id: `u-${cleanPhone}`,
      phone: cleanPhone,
      displayName: resolvedName,
      roleLabel: isAdmin ? '管理员' : '成员',
      online: true,
      pin: pwd || '1234',
      isAdmin,
    };
    redeemHc2Enrollment(matchedFamily.key, targetRes.hc2AuthKey, newMember.displayName);
    updateFamily(matchedFamily.key, (fam) => ({
      ...fam,
      server: {
        ...fam.server,
        authorizedPhones: fam.server.authorizedPhones.map((entry) =>
          normalizePhone(entry.phone) === cleanPhone
            ? { ...entry, usedByMemberId: newMember.id, usedByDisplayName: newMember.displayName }
            : entry
        ),
      },
      members: [...fam.members, newMember],
    }));

    const accountKey = `${matchedFamily.server.boundFamilyId}::${newMember.id}`;
    const saved: SavedFrontendAccount = {
      accountKey,
      familyKey: matchedFamily.key,
      familyId: matchedFamily.server.boundFamilyId,
      familyName: matchedFamily.server.familyName,
      serverUrl: targetRes.serverUrl,
      fallbackDomains: storedDomains,
      userId: newMember.id,
      phone: cleanPhone,
      displayName: newMember.displayName,
      roleLabel: newMember.roleLabel,
      isAdmin,
      passphrase: `auto-family-cipher-${matchedFamily.key}`,
      loggedIn: true,
    };
    setSavedAccounts((prev) => [
      saved,
      ...prev.filter(
        (a) =>
          a.accountKey !== accountKey &&
          !(a.familyKey === matchedFamily.key && a.userId === newMember.id)
      ),
    ]);
    setActiveAccountKey(accountKey);
    return { ok: true };
  };

  const handleConnectWithTsnetCode = (params: {
    code: string;
    displayName: string;
    appLockPin: string;
  }): { ok: true } | { ok: false; error: string } => {
    const cleanCode = params.code.trim();
    const cleanName = params.displayName.trim();
    const lockPin = params.appLockPin.trim();
    if (!cleanCode || (!cleanCode.toUpperCase().startsWith('HC2:') && !cleanCode.startsWith('tskey-auth-'))) {
      return { ok: false, error: '请填入管理端签发的一次性 HC2: 或 tskey-auth- 授权码' };
    }
    if (lockPin.length > 0 && lockPin.length < 4) {
      return { ok: false, error: '若设置本机应用锁，请填写至少 4 位密码' };
    }

    const targetRes = findFamilyByTarget(cleanCode);
    if (!targetRes.ok) return targetRes;

    const matchedFamily = targetRes.family;
    if (matchedFamily.server.registrationLocked) {
      return { ok: false, error: '管理员已开启新成员锁定，暂不接受新成员加入' };
    }
    if (matchedFamily.members.length >= MAX_FAMILY_SLOTS) {
      return {
        ok: false,
        error: `该家庭已达 ${MAX_FAMILY_SLOTS} 个授权名额上限（含管理员）`,
      };
    }

    const resolvedName = cleanName || targetRes.hc2MemberLabel?.trim() || '家庭成员';
    const memberId = `u-ts-${Date.now().toString(36)}`;
    const newMember: FamilyMember = {
      id: memberId,
      phone: '',
      displayName: resolvedName,
      roleLabel: '成员',
      online: true,
      pin: lockPin || '1234',
      isAdmin: false,
    };

    redeemHc2Enrollment(matchedFamily.key, targetRes.hc2AuthKey, resolvedName);

    const storedDomains = persistVaultDomains(
      matchedFamily.server.boundFamilyId,
      targetRes.fallbackDomains
    );
    setActiveDomainByFamily((prev) => ({
      ...prev,
      [matchedFamily.key]: targetRes.serverUrl,
    }));
    updateFamily(matchedFamily.key, (fam) => ({
      ...fam,
      members: [...fam.members, newMember],
    }));

    const accountKey = `${matchedFamily.server.boundFamilyId}::${memberId}`;
    const saved: SavedFrontendAccount = {
      accountKey,
      familyKey: matchedFamily.key,
      familyId: matchedFamily.server.boundFamilyId,
      familyName: matchedFamily.server.familyName,
      serverUrl: targetRes.serverUrl,
      fallbackDomains: storedDomains,
      userId: memberId,
      displayName: resolvedName,
      roleLabel: '成员',
      isAdmin: false,
      passphrase: `auto-family-cipher-${matchedFamily.key}`,
      loggedIn: true,
    };
    setSavedAccounts((prev) => [
      saved,
      ...prev.filter((a) => a.accountKey !== accountKey),
    ]);
    setActiveAccountKey(accountKey);
    return { ok: true };
  };

  const handleAuthorizePhone = (
    familyKey: string,
    rawPhone: string,
    rawNote: string
  ): { ok: true; entry: AuthorizedPhoneEntry } | { ok: false; error: string } => {
    const cleanPhone = normalizePhone(rawPhone);
    if (cleanPhone.length < 3) {
      return { ok: false, error: '请输入有效的待授权手机号或账号（至少 3 位）' };
    }
    const targetFamily = families.find((f) => f.key === familyKey);
    if (!targetFamily) return { ok: false, error: '目标家庭服务端不存在' };
    const normAdmin = normalizePhone(targetFamily.server.authorizedAdminAccount);
    if (normAdmin && cleanPhone.toLowerCase() === normAdmin.toLowerCase()) {
      return {
        ok: false,
        error: '无需为管理员本人额外生成成员口令，管理员可直接使用账号密码直连登录',
      };
    }
    const existingMember = targetFamily.members.find(
      (m) => m.phone && normalizePhone(m.phone) === cleanPhone
    );
    if (existingMember) {
      return { ok: false, error: `手机号 ${cleanPhone} 已绑定成员「${existingMember.displayName}」` };
    }
    const existingAuthorized = targetFamily.server.authorizedPhones.find(
      (p) => normalizePhone(p.phone).toLowerCase() === cleanPhone.toLowerCase()
    );
    const occupiedSlots = computeOccupiedFamilySlots(targetFamily.server, targetFamily.members);
    if (!existingAuthorized && occupiedSlots >= MAX_FAMILY_SLOTS) {
      return {
        ok: false,
        error: `每个家庭最多仅支持 ${MAX_FAMILY_SLOTS} 个授权名额（含管理员）（当前已占 ${occupiedSlots}/${MAX_FAMILY_SLOTS}）`,
      };
    }

    const entry: AuthorizedPhoneEntry = {
      phone: cleanPhone,
      note: rawNote.trim(),
      passcode: deterministicPasscode16(`member-${cleanPhone}-${familyKey}-${Date.now()}`),
      usedByMemberId: null,
      usedByDisplayName: null,
      createdAt: Date.now(),
    };

    updateFamily(familyKey, (fam) => ({
      ...fam,
      server: {
        ...fam.server,
        authorizedPhones: [
          entry,
          ...fam.server.authorizedPhones.filter((p) => normalizePhone(p.phone) !== cleanPhone),
        ],
      },
    }));
    setLatestAuthorizedEntry(entry);
    return { ok: true, entry };
  };

  const handleRevokePhone = (familyKey: string, rawPhone: string) => {
    const cleanPhone = normalizePhone(rawPhone);
    const target = families.find((f) => f.key === familyKey);
    if (!target || normalizePhone(target.server.authorizedAdminAccount) === cleanPhone) return;

    const removedIds = target.members
      .filter((m) => m.phone && normalizePhone(m.phone) === cleanPhone && !m.isAdmin)
      .map((m) => m.id);

    updateFamily(familyKey, (fam) => ({
      ...fam,
      server: {
        ...fam.server,
        authorizedPhones: fam.server.authorizedPhones.filter(
          (p) => normalizePhone(p.phone) !== cleanPhone
        ),
      },
      members: fam.members.filter((m) => !removedIds.includes(m.id)),
    }));
    if (removedIds.length > 0) {
      setSavedAccounts((prev) =>
        prev.filter((a) => !(a.familyKey === familyKey && removedIds.includes(a.userId)))
      );
    }
  };

  const handleRemoveMember = (familyKey: string, memberId: string) => {
    const target = families.find((f) => f.key === familyKey);
    const member = target?.members.find((m) => m.id === memberId);
    if (!target || !member || member.isAdmin) return;
    const cleanPhone = normalizePhone(member.phone ?? '');
    updateFamily(familyKey, (fam) => ({
      ...fam,
      server: {
        ...fam.server,
        authorizedPhones: cleanPhone
          ? fam.server.authorizedPhones.filter((p) => normalizePhone(p.phone) !== cleanPhone)
          : fam.server.authorizedPhones,
      },
      members: fam.members.filter((m) => m.id !== memberId),
    }));
    setSavedAccounts((prev) =>
      prev.filter((a) => !(a.familyKey === familyKey && a.userId === memberId))
    );
  };

  const utf8ToBase64 = (text: string): string => {
    const bytes = new TextEncoder().encode(text);
    let bin = '';
    for (let i = 0; i < bytes.length; i += 1) {
      bin += String.fromCharCode(bytes[i]);
    }
    return btoa(bin);
  };

  const currentBackendDevices = tsnetDevicesByFamily[activeBackendFamily.key] ?? [];
  const currentBackendRole = adminRoleByFamily[activeBackendFamily.key] ?? 'primary';
  const currentHca1SyncCode = `HCA1:${utf8ToBase64(
    JSON.stringify({
      t: 'hearth-family.ts.net',
      r: currentBackendRole,
      f: activeBackendFamily.server.familyName,
    })
  )}`;

  const handleMintHc2Code = (familyKey: string, memberLabel: string) => {
    const role = adminRoleByFamily[familyKey] ?? 'primary';
    const targetFam = families.find((f) => f.key === familyKey);
    const item = buildHc2EnrollmentItem({
      role,
      memberLabel,
      boundFamilyId: targetFam?.server.boundFamilyId,
      encodeBase64: utf8ToBase64,
    });
    setIssuedHc2ByFamily((prev) => ({
      ...prev,
      [familyKey]: [item, ...(prev[familyKey] ?? [])],
    }));
  };

  const frontendFallbackDomains = mergeUniqueDomains(
    [activeFrontendFamily.server.tunnelPublicUrl ?? ''],
    activeFrontendFamily.server.fallbackDomains,
    memberDomainVault[activeFrontendFamily.server.boundFamilyId]
  );
  const frontendActiveDomain =
    activeDomainByFamily[activeFrontendFamily.key] ||
    frontendFallbackDomains[0] ||
    'https://chat-alpha.example.com';

  const remotePeers = remoteVideoPeersByFamily[activeFrontendFamily.key] ?? [];
  const isLocalInVideo = Boolean(inVideoRoomByFamily[activeFrontendFamily.key]);
  const videoParticipants: VideoRoomParticipant[] = [
    ...(isLocalInVideo && currentFrontendMember
      ? [
          {
            id: currentFrontendMember.id,
            displayName: currentFrontendMember.displayName,
            roleLabel: currentFrontendMember.roleLabel,
            micMuted: myVideoMicMuted,
            camOff: myVideoCamOff,
            isLocal: true,
          },
        ]
      : []),
    ...remotePeers.filter((p) => p.id !== currentFrontendMember?.id),
  ];

  const frontendFamKey = activeFrontendFamily.key;
  const frontendPrimaryDown = Boolean(simulatedPrimaryDownByFamily[frontendFamKey]);
  const frontendStandbyDown = Boolean(simulatedStandbyDownByFamily[frontendFamKey]);
  const frontendStandbyFailoverActive = frontendPrimaryDown && !frontendStandbyDown;
  const frontendP2pOnlyActive = frontendPrimaryDown && frontendStandbyDown;
  const frontendStandbyBufferedMsgs = standbyBufferMessagesByFamily[frontendFamKey] ?? [];
  const frontendP2pOutboxMsgs = p2pOutboxMessagesByFamily[frontendFamKey] ?? [];
  const frontendP2pIncomingMsgs = p2pIncomingMessagesByFamily[frontendFamKey] ?? [];
  const frontendMemberStorageKey = currentFrontendMember
    ? `${frontendFamKey}::${currentFrontendMember.id}`
    : '';
  const frontendChatPolicy = frontendMemberStorageKey
    ? (memberChatPolicyByKey[frontendMemberStorageKey] ?? {
        memoryOnlyChat: false,
        localAutoCleanMinutes: 0,
      })
    : { memoryOnlyChat: false, localAutoCleanMinutes: 0 };
  const frontendDistributedMsgs = currentFrontendMember
    ? (distributedMessagesByMember[frontendMemberStorageKey] ?? [])
    : [];
  const combinedFrontendMessages = [
    ...activeFrontendFamily.messages,
    ...frontendStandbyBufferedMsgs,
    ...frontendDistributedMsgs,
    ...frontendP2pOutboxMsgs,
    ...frontendP2pIncomingMsgs,
  ].filter((msg, idx, arr) => arr.findIndex((m) => m.id === msg.id) === idx);

  const deliverDistributedMessage = (
    targetFamily: FamilyBackendInstance,
    targetRoom: ChatRoom | undefined,
    senderId: string,
    msg: ChatMessage
  ) => {
    const isDm = Boolean(targetRoom?.id.startsWith('dm:'));
    const eligibleMembers =
      isDm || targetRoom?.visibleToAll === false
        ? targetFamily.members.filter(
            (m) => (targetRoom?.visibleMemberIds ?? []).includes(m.id) || (!isDm && m.id === senderId)
          )
        : targetFamily.members;
    setDistributedMessagesByMember((prev) => {
      const next = { ...prev };
      eligibleMembers.forEach((m) => {
        const key = `${targetFamily.key}::${m.id}`;
        const existing = next[key] ?? [];
        if (!existing.some((x) => x.id === msg.id)) {
          next[key] = [...existing, msg];
        }
      });
      return next;
    });
  };

  const handleCreatePrivateRoom = (
    familyKey: string,
    name: string,
    description: string,
    memberIds: string[]
  ): { ok: true; roomId: string } | { ok: false; error: string } => {
    const cleanName = name.trim();
    if (!cleanName) return { ok: false, error: '请输入私密频道名称' };
    const id = `private-${Date.now().toString(36)}`;
    const newRoom: ChatRoom = {
      id,
      name: cleanName,
      description: description.trim() || '私密交流频道，仅允许进入的成员可见标签，记录由主管理端保存',
      createdAt: Date.now(),
      isPrivate: true,
      isPublic: false,
      visibleToAll: false,
      visibleMemberIds: Array.from(new Set(memberIds)),
      channelKey: 'private',
      aiEnabled: false,
      autoCleanDays: 0,
    };
    updateFamily(familyKey, (fam) => ({
      ...fam,
      rooms: [...fam.rooms, newRoom],
    }));
    return { ok: true, roomId: id };
  };

  const handleDeletePrivateRoom = (familyKey: string, roomId: string) => {
    if (!roomId.startsWith('private-')) return;
    updateFamily(familyKey, (fam) => ({
      ...fam,
      rooms: fam.rooms.filter((r) => r.id !== roomId),
      messages: fam.messages.filter((m) => m.roomId !== roomId),
    }));
  };

  const handleOpenDirectRoom = (
    familyKey: string,
    currentUserId: string,
    peerId: string
  ): { ok: true; roomId: string } | { ok: false; error: string } => {
    const fam = families.find((f) => f.key === familyKey);
    if (!fam || !currentUserId || !peerId || currentUserId === peerId) {
      return { ok: false, error: '无法打开该联系人的私聊对话' };
    }
    const [a, b] = [currentUserId, peerId].sort();
    const dmId = `dm:${a}:${b}`;
    const peer = fam.members.find((m) => m.id === peerId);
    if (!fam.rooms.some((r) => r.id === dmId)) {
      const dmRoom: ChatRoom = {
        id: dmId,
        name: `私聊 · ${peer?.displayName ?? peerId}`,
        description: '一对一分布式加密私聊（管理端 0 留存 · 任一方删除则双方不可见 · 禁止下载）',
        createdAt: Date.now(),
        isPrivate: false,
        isPublic: false,
        visibleToAll: false,
        visibleMemberIds: [a, b],
        channelKey: 'dm',
        aiEnabled: false,
        autoCleanDays: 0,
      };
      updateFamily(familyKey, (target) => ({
        ...target,
        rooms: target.rooms.some((r) => r.id === dmId) ? target.rooms : [...target.rooms, dmRoom],
      }));
    }
    return { ok: true, roomId: dmId };
  };

  const handleWipeRoomMessages = (familyKey: string, roomId: string, actorMemberId: string) => {
    const fam = families.find((f) => f.key === familyKey);
    const room = fam?.rooms.find((r) => r.id === roomId);
    if (!fam || !room || room.isPrivate) return;
    const isDm = roomId.startsWith('dm:');
    const shouldKeep = (m: ChatMessage) => {
      if (m.roomId !== roomId) return true;
      return isDm ? false : m.senderId !== actorMemberId;
    };
    setDistributedMessagesByMember((prev) => {
      const next = { ...prev };
      Object.keys(next).forEach((key) => {
        if (key.startsWith(`${familyKey}::`)) {
          next[key] = next[key].filter(shouldKeep);
        }
      });
      return next;
    });
    setP2pOutboxMessagesByFamily((prev) => ({
      ...prev,
      [familyKey]: (prev[familyKey] ?? []).filter(shouldKeep),
    }));
    setP2pIncomingMessagesByFamily((prev) => ({
      ...prev,
      [familyKey]: (prev[familyKey] ?? []).filter(shouldKeep),
    }));
  };

  const sendFamilyMessage = (
    targetFamilyKey: string,
    senderId: string,
    roomId: string,
    text: string,
    passphrase: string
  ) => {
    const targetFamily = families.find((f) => f.key === targetFamilyKey);
    const sender = targetFamily?.members.find((m) => m.id === senderId);
    if (!targetFamily || !sender) return;
    const targetRoom = targetFamily.rooms.find((r) => r.id === roomId);
    const isPrivateRoom = Boolean(targetRoom?.isPrivate);
    const ts = Date.now();
    const isPrimaryDownNow = Boolean(simulatedPrimaryDownByFamily[targetFamilyKey]);
    const isStandbyDownNow = Boolean(simulatedStandbyDownByFamily[targetFamilyKey]);
    const isP2pOnlyNow = isPrimaryDownNow && isStandbyDownNow;
    const isStandbyFailoverNow = isPrimaryDownNow && !isStandbyDownNow;
    const newMessage: ChatMessage = {
      id: `m-${ts}-${Math.random().toString(36).slice(2, 7)}`,
      roomId,
      senderId: sender.id,
      senderName: sender.displayName,
      senderRole: sender.roleLabel,
      plaintext: text,
      ciphertextPreview: `${pseudoBase64(`${passphrase}:${text}`, 28)}==`,
      ivPreview: pseudoBase64(`${roomId}:${ts}`, 12),
      createdAt: ts,
    };

    if (isP2pOnlyNow) {
      setP2pOutboxMessagesByFamily((prev) => ({
        ...prev,
        [targetFamilyKey]: [...(prev[targetFamilyKey] ?? []), newMessage],
      }));
      return;
    }

    if (isPrivateRoom) {
      if (isStandbyFailoverNow) {
        setStandbyBufferMessagesByFamily((prev) => ({
          ...prev,
          [targetFamilyKey]: [...(prev[targetFamilyKey] ?? []), newMessage],
        }));
      } else {
        updateFamily(targetFamilyKey, (fam) => ({
          ...fam,
          messages: [...fam.messages, newMessage],
        }));
      }
    } else {
      // Ordinary channels & 1-to-1 DMs are distributed to members' local storage only (0 server archive)
      deliverDistributedMessage(targetFamily, targetRoom, sender.id, newMessage);
    }

    const isFileMsg = text.startsWith('__HEARTH_FILE__:');
    const fileCaption = isFileMsg ? text.slice('__HEARTH_FILE__:'.length).split('|')[1]?.trim() ?? '' : '';
    if (targetRoom?.aiEnabled && !text.startsWith('__HEARTH_VOICE__:') && (!isFileMsg || Boolean(fileCaption))) {
      const parsed = isFileMsg ? { text: fileCaption } : parseImageForAi(text);
      if (parsed.text || parsed.imageBase64) {
        setAiError(null);
        setAiPendingRoomId(roomId);
        void fetch('/api/channel-ai', {
          method: 'POST',
          headers: { 'Content-Type': 'application/json' },
          body: JSON.stringify({
            channelKey: targetRoom.channelKey ?? '',
            channelName: targetRoom.name,
            text: parsed.text,
            imageBase64: parsed.imageBase64,
            imageMimeType: parsed.imageMimeType,
          }),
        })
          .then(async (res) => {
            const data = (await res.json()) as { replyText?: string; error?: string };
            if (!res.ok || !data.replyText) {
              throw new Error(data.error || `HTTP ${res.status}`);
            }
            const replyTs = Date.now();
            const replyText = data.replyText;
            const aiMsg: ChatMessage = {
              id: `ai-${replyTs}-${Math.random().toString(36).slice(2, 7)}`,
              roomId,
              senderId: 'ai-assistant',
              senderName: 'AI 助手',
              senderRole: 'AI助手',
              plaintext: replyText,
              ciphertextPreview: `${pseudoBase64(`${passphrase}:${replyText}`, 28)}==`,
              ivPreview: pseudoBase64(`${roomId}:${replyTs}`, 12),
              createdAt: replyTs,
            };
            if (isPrivateRoom) {
              if (Boolean(simulatedPrimaryDownByFamily[targetFamilyKey])) {
                setStandbyBufferMessagesByFamily((prev) => ({
                  ...prev,
                  [targetFamilyKey]: [...(prev[targetFamilyKey] ?? []), aiMsg],
                }));
              } else {
                updateFamily(targetFamilyKey, (fam) => ({
                  ...fam,
                  messages: [...fam.messages, aiMsg],
                }));
              }
            } else {
              deliverDistributedMessage(targetFamily, targetRoom, 'ai-assistant', aiMsg);
            }
          })
          .catch((err) => {
            const msg = err instanceof Error ? err.message : '调用 AI 模型失败';
            setAiError(msg);
          })
          .finally(() => {
            setAiPendingRoomId((prev) => (prev === roomId ? null : prev));
          });
      }
    }
  };

  const handleChangeMemberPin = (
    familyKey: string,
    memberId: string,
    currentPin: string,
    newPin: string
  ): string | null => {
    const fam = families.find((f) => f.key === familyKey);
    const member = fam?.members.find((m) => m.id === memberId);
    if (!fam || !member) return '未找到当前成员账号';
    if (member.pin !== currentPin) return '当前登录密码校验失败';
    updateFamily(familyKey, (target) => ({
      ...target,
      members: target.members.map((m) => (m.id === memberId ? { ...m, pin: newPin } : m)),
    }));
    if (member.isAdmin) {
      setConsoleSecretByFamily((prev) => ({ ...prev, [familyKey]: newPin }));
    }
    return null;
  };

  const backendFamKey = activeBackendFamily.key;
  const backendPrimaryDown = Boolean(simulatedPrimaryDownByFamily[backendFamKey]);
  const backendStandbyDown = Boolean(simulatedStandbyDownByFamily[backendFamKey]);
  const backendStandbyBufferedCount = (standbyBufferMessagesByFamily[backendFamKey] ?? []).length;
  const backendP2pOutboxCount = (p2pOutboxMessagesByFamily[backendFamKey] ?? []).length;
  const backendFallbackDomains = mergeUniqueDomains(
    [activeBackendFamily.server.tunnelPublicUrl ?? ''],
    activeBackendFamily.server.fallbackDomains,
    memberDomainVault[activeBackendFamily.server.boundFamilyId]
  );
  const backendActiveDomain =
    activeDomainByFamily[backendFamKey] ||
    backendFallbackDomains[0] ||
    'https://hearth-family.ts.net:3000';
  const backendAdminMember =
    activeBackendFamily.members.find((m) => m.isAdmin) ??
    activeBackendFamily.members[0] ??
    null;
  const backendAdminLoggedIn =
    Boolean(backendAdminMember) && !Boolean(adminChatLoggedOutByFamily[backendFamKey]);
  const backendAdminSavedAccounts: SavedFrontendAccount[] = backendAdminMember
    ? [
        {
          accountKey: `${activeBackendFamily.server.boundFamilyId}::${backendAdminMember.id}`,
          familyKey: backendFamKey,
          familyId: activeBackendFamily.server.boundFamilyId,
          familyName: activeBackendFamily.server.familyName,
          serverUrl: backendActiveDomain,
          fallbackDomains: backendFallbackDomains,
          userId: backendAdminMember.id,
          phone: backendAdminMember.phone,
          displayName: backendAdminMember.displayName,
          roleLabel: backendAdminMember.roleLabel,
          isAdmin: Boolean(backendAdminMember.isAdmin),
          passphrase: `auto-family-cipher-${backendFamKey}`,
          loggedIn: backendAdminLoggedIn,
        },
      ]
    : [];
  const backendVisibleRooms = activeBackendFamily.rooms.filter((room) => {
    if (room.id.startsWith('dm:')) {
      return backendAdminMember
        ? (room.visibleMemberIds ?? []).includes(backendAdminMember.id)
        : false;
    }
    if (room.isPrivate) {
      return backendAdminMember
        ? (room.visibleMemberIds ?? []).includes(backendAdminMember.id)
        : false;
    }
    if (room.visibleToAll !== false) return true;
    if (backendAdminMember?.isAdmin) return true;
    return backendAdminMember
      ? (room.visibleMemberIds ?? []).includes(backendAdminMember.id)
      : false;
  });
  const backendRemoteVideoPeers = remoteVideoPeersByFamily[backendFamKey] ?? [];
  const isBackendInVideo = Boolean(inVideoRoomByFamily[backendFamKey]);
  const backendVideoParticipants: VideoRoomParticipant[] = [
    ...(isBackendInVideo && backendAdminMember && backendAdminLoggedIn
      ? [
          {
            id: backendAdminMember.id,
            displayName: backendAdminMember.displayName,
            roleLabel: backendAdminMember.roleLabel,
            micMuted: myVideoMicMuted,
            camOff: myVideoCamOff,
            isLocal: true,
          },
        ]
      : []),
    ...backendRemoteVideoPeers.filter((p) => p.id !== backendAdminMember?.id),
  ];
  const backendStandbyFailoverActive = backendPrimaryDown && !backendStandbyDown;
  const backendP2pOnlyActive = backendPrimaryDown && backendStandbyDown;
  const backendStandbyBufferedMsgs = standbyBufferMessagesByFamily[backendFamKey] ?? [];
  const backendP2pOutboxMsgs = p2pOutboxMessagesByFamily[backendFamKey] ?? [];
  const backendP2pIncomingMsgs = p2pIncomingMessagesByFamily[backendFamKey] ?? [];
  const backendMemberStorageKey = backendAdminMember
    ? `${backendFamKey}::${backendAdminMember.id}`
    : '';
  const backendChatPolicy = backendMemberStorageKey
    ? (memberChatPolicyByKey[backendMemberStorageKey] ?? {
        memoryOnlyChat: false,
        localAutoCleanMinutes: 0,
      })
    : { memoryOnlyChat: false, localAutoCleanMinutes: 0 };
  const backendDistributedMsgs = backendAdminMember
    ? (distributedMessagesByMember[backendMemberStorageKey] ?? [])
    : [];
  const combinedBackendMessages = [
    ...activeBackendFamily.messages,
    ...backendStandbyBufferedMsgs,
    ...backendDistributedMsgs,
    ...backendP2pOutboxMsgs,
    ...backendP2pIncomingMsgs,
  ].filter((msg, idx, arr) => arr.findIndex((m) => m.id === msg.id) === idx);

  const verifySelfHostedOtp = (
    rawCode: string,
    otpVerifyUrl?: string
  ): { ok: true } | { ok: false; error: string } => {
    const cleanPasscode = rawCode.trim();
    if (cleanPasscode.length < 6) {
      return { ok: false, error: '请输入管理端发放的有效一次性口令码（至少 6 位）' };
    }
    if (usedActivationPasscodes.has(cleanPasscode)) {
      return { ok: false, error: '口令服务端拦截：该口令码已被核销作废，无法重复授权' };
    }
    if (otpVerifyUrl?.trim()) {
      setOtpVerifyUrlByFamily((prev) => ({
        ...prev,
        [activeBackendFamily.key]: otpVerifyUrl.trim(),
      }));
    }
    setUsedActivationPasscodes((prev) => {
      const next = new Set(prev);
      next.add(cleanPasscode);
      return next;
    });
    setAdminAuthorized(true);
    setConsoleAdminByFamily((prev) => ({
      ...prev,
      [activeBackendFamily.key]: {
        configured: true,
        unlocked: true,
        hasPassword: Boolean(consoleSecretByFamily[activeBackendFamily.key]),
        username: activeConsoleAdmin.username,
        displayName: activeConsoleAdmin.displayName,
        error: null,
      },
    }));
    updateFamily(activeBackendFamily.key, (fam) => ({
      ...fam,
      server: {
        ...fam.server,
        running: true,
        paired: true,
        familyName:
          fam.server.familyName.startsWith('待激活后端') ? '我的自建家庭网络' : fam.server.familyName,
      },
    }));
    return { ok: true };
  };

  const backendConsoleNode = selfHostedConsoleOpen ? (
    <BackendServerView
      key={activeBackendFamily.key}
      embedded={true}
      server={activeBackendFamily.server}
      rooms={activeBackendFamily.rooms}
      messages={activeBackendFamily.messages}
      members={activeBackendFamily.members}
      consoleAdmin={activeConsoleAdmin}
      otpVerifyUrl={otpVerifyUrlByFamily[activeBackendFamily.key] ?? 'https://v0v0.cc.cd'}
      controlUrl={meshConfigByFamily[activeBackendFamily.key]?.controlUrl ?? ''}
      hostTsTarget={meshConfigByFamily[activeBackendFamily.key]?.hostTsTarget ?? 'hearth-family.ts.net'}
      onSaveMeshConfig={(params) => {
        setMeshConfigByFamily((prev) => ({
          ...prev,
          [activeBackendFamily.key]: {
            controlUrl: params.controlUrl.trim(),
            hostTsTarget: params.hostTsTarget.trim() || 'hearth-family.ts.net',
          },
        }));
      }}
      onBackToSettings={() => setSelfHostedConsoleOpen(false)}
      onEnterLocalChat={() => {
        const hostFam = activeBackendFamily;
        const hostAdmin = hostFam.members.find((m) => m.isAdmin);
        if (hostAdmin) {
          const accKey = `${hostFam.server.boundFamilyId}::${hostAdmin.id}`;
          setSavedAccounts((prev) => {
            const exists = prev.some((a) => a.accountKey === accKey);
            if (exists) return prev.map((a) => (a.accountKey === accKey ? { ...a, loggedIn: true } : a));
            return [
              {
                accountKey: accKey,
                familyKey: hostFam.key,
                familyId: hostFam.server.boundFamilyId,
                familyName: hostFam.server.familyName,
                serverUrl: hostFam.server.tunnelPublicUrl || 'https://hearth-my-node.ts.net:3000',
                fallbackDomains: hostFam.server.fallbackDomains ?? [],
                userId: hostAdmin.id,
                phone: hostAdmin.phone,
                displayName: hostAdmin.displayName,
                roleLabel: '管理员',
                isAdmin: true,
                passphrase: `auto-family-cipher-${hostFam.key}`,
                loggedIn: true,
              },
              ...prev,
            ];
          });
          setActiveAccountKey(accKey);
        }
        setSelfHostedConsoleOpen(false);
        setActiveInterface('frontend');
      }}
      familyOptions={families.map((f) => ({ key: f.key, label: f.server.familyName }))}
      selectedFamilyKey={activeBackendFamily.key}
      onSelectFamilyKey={setSelectedBackendKey}
      adminRole={currentBackendRole}
      onChangeAdminRole={(role) =>
        setAdminRoleByFamily((prev) => ({
          ...prev,
          [activeBackendFamily.key]: role,
        }))
      }
      hca1SyncCode={currentHca1SyncCode}
      onImportHca1SyncCode={(rawCode) => {
        if (!rawCode.trim().startsWith('HCA1:')) {
          return { ok: false, error: '无效同步码：需要以 HCA1: 开头' };
        }
        setAdminRoleByFamily((prev) => ({
          ...prev,
          [activeBackendFamily.key]: 'standby',
        }));
        return {
          ok: true,
          message: '已成功导入 HCA1 凭证并切换为「备用管理端」，现可随时替主用端签发授权或踢人。',
        };
      }}
      aclPushed={aclPushedByFamily[activeBackendFamily.key] ?? true}
      onPushAclPolicy={() =>
        setAclPushedByFamily((prev) => ({
          ...prev,
          [activeBackendFamily.key]: true,
        }))
      }
      issuedHc2Codes={issuedHc2ByFamily[activeBackendFamily.key] ?? []}
      onMintHc2Code={(memberLabel) => handleMintHc2Code(activeBackendFamily.key, memberLabel)}
      tsnetDevices={currentBackendDevices}
      newDeviceAlert={newDeviceAlertByFamily[activeBackendFamily.key] ?? null}
      onDismissNewDeviceAlert={() =>
        setNewDeviceAlertByFamily((prev) => ({
          ...prev,
          [activeBackendFamily.key]: null,
        }))
      }
      onKickDevice={(deviceId) =>
        setTsnetDevicesByFamily((prev) => ({
          ...prev,
          [activeBackendFamily.key]: (prev[activeBackendFamily.key] ?? []).filter(
            (d) => d.id !== deviceId
          ),
        }))
      }
      simulatedPrimaryDown={backendPrimaryDown}
      simulatedStandbyDown={backendStandbyDown}
      standbyBufferedCount={backendStandbyBufferedCount}
      p2pOutboxCount={backendP2pOutboxCount}
      lastFailbackReport={lastFailbackReportByFamily[backendFamKey] ?? null}
      onToggleSimulatedStandbyDown={(down) => {
        const famKey = activeBackendFamily.key;
        setSimulatedStandbyDownByFamily((prev) => ({ ...prev, [famKey]: down }));
        if (!down && simulatedPrimaryDownByFamily[famKey]) {
          const pendingP2p = p2pOutboxMessagesByFamily[famKey] ?? [];
          if (pendingP2p.length > 0) {
            const fam = families.find((f) => f.key === famKey);
            const privateRoomIds = new Set(
              (fam?.rooms ?? []).filter((r) => r.isPrivate).map((r) => r.id)
            );
            const privateP2p = pendingP2p.filter((m) => privateRoomIds.has(m.roomId));
            const distP2p = pendingP2p.filter((m) => !privateRoomIds.has(m.roomId));
            if (privateP2p.length > 0) {
              setStandbyBufferMessagesByFamily((prev) => {
                const existing = prev[famKey] ?? [];
                const merged = [...existing, ...privateP2p].filter(
                  (m, idx, arr) => arr.findIndex((x) => x.id === m.id) === idx
                );
                return { ...prev, [famKey]: merged };
              });
            }
            if (distP2p.length > 0 && fam) {
              distP2p.forEach((m) => {
                const room = fam.rooms.find((r) => r.id === m.roomId);
                deliverDistributedMessage(fam, room, m.senderId, m);
              });
            }
            setP2pOutboxMessagesByFamily((prev) => ({ ...prev, [famKey]: [] }));
          }
        }
      }}
      onToggleSimulatedPrimaryDown={(down) => {
        const famKey = activeBackendFamily.key;
        setSimulatedPrimaryDownByFamily((prev) => ({ ...prev, [famKey]: down }));
        const primaryUrl = (activeBackendFamily.server.tunnelPublicUrl ?? '').replace(/\/+$/, '');
        const merged = mergeUniqueDomains(
          [primaryUrl],
          activeBackendFamily.server.fallbackDomains,
          memberDomainVault[activeBackendFamily.server.boundFamilyId]
        );
        if (down) {
          setLastFailbackReportByFamily((prev) => ({ ...prev, [famKey]: null }));
          const backup = merged.find((d) => d.toLowerCase() !== primaryUrl.toLowerCase());
          if (backup) {
            setActiveDomainByFamily((prev) => ({ ...prev, [famKey]: backup }));
          }
        } else {
          const fam = families.find((f) => f.key === famKey);
          const privateRoomIds = new Set(
            (fam?.rooms ?? []).filter((r) => r.isPrivate).map((r) => r.id)
          );
          const standbyMsgs = (standbyBufferMessagesByFamily[famKey] ?? []).filter((m) =>
            privateRoomIds.has(m.roomId)
          );
          const p2pMsgs = p2pOutboxMessagesByFamily[famKey] ?? [];
          const incomingP2pMsgs = p2pIncomingMessagesByFamily[famKey] ?? [];
          const p2pPrivate = [...p2pMsgs, ...incomingP2pMsgs].filter((m) =>
            privateRoomIds.has(m.roomId)
          );
          const p2pDistributed = [...p2pMsgs, ...incomingP2pMsgs].filter(
            (m) => !privateRoomIds.has(m.roomId)
          );
          const allPrivateMigrated = [...standbyMsgs, ...p2pPrivate];
          if (allPrivateMigrated.length > 0) {
            updateFamily(famKey, (target) => {
              const nextMsgs = [...target.messages, ...allPrivateMigrated]
                .filter((m, idx, arr) => arr.findIndex((x) => x.id === m.id) === idx)
                .sort((a, b) => a.createdAt - b.createdAt);
              return { ...target, messages: nextMsgs };
            });
          }
          if (p2pDistributed.length > 0 && fam) {
            p2pDistributed.forEach((m) => {
              const room = fam.rooms.find((r) => r.id === m.roomId);
              deliverDistributedMessage(fam, room, m.senderId, m);
            });
          }
          setStandbyBufferMessagesByFamily((prev) => ({ ...prev, [famKey]: [] }));
          setP2pOutboxMessagesByFamily((prev) => ({ ...prev, [famKey]: [] }));
          setP2pIncomingMessagesByFamily((prev) => ({ ...prev, [famKey]: [] }));
          setLastFailbackReportByFamily((prev) => ({
            ...prev,
            [famKey]:
              allPrivateMigrated.length > 0
                ? `主端已重新上线：已将故障期 ${allPrivateMigrated.length} 条私密频道新消息转存回主端，并自动清空备用端缓存、关闭备用隧道。`
                : '主端已重新上线：已自动关闭备用隧道并切回主用通道（备用端维持 0 条历史记录）。',
          }));
          if (primaryUrl) {
            setActiveDomainByFamily((prev) => ({ ...prev, [famKey]: primaryUrl }));
          }
        }
      }}
      onSaveFallbackDomains={(backupList) => {
        const famKey = activeBackendFamily.key;
        const famId = activeBackendFamily.server.boundFamilyId;
        const primary = activeBackendFamily.server.tunnelPublicUrl ?? '';
        const merged = mergeUniqueDomains([primary], backupList);
        updateFamily(famKey, (fam) => ({
          ...fam,
          server: {
            ...fam.server,
            fallbackDomains: merged,
          },
        }));
        persistVaultDomains(famId, merged);
        setSavedAccounts((prev) =>
          prev.map((a) => (a.familyId === famId ? { ...a, fallbackDomains: merged } : a))
        );
        return null;
      }}
      onActivateWithPasscode={(params) => {
        const cleanPasscode = params.passcode.trim();
        if (cleanPasscode.length < 6) {
          setConsoleAdminByFamily((prev) => ({
            ...prev,
            [activeBackendFamily.key]: {
              ...activeConsoleAdmin,
              error: '请输入管理端发放的有效口令码（至少 6 位）',
            },
          }));
          return;
        }
        if (usedActivationPasscodes.has(cleanPasscode)) {
          setConsoleAdminByFamily((prev) => ({
            ...prev,
            [activeBackendFamily.key]: {
              ...activeConsoleAdmin,
              error: '管理端拦截：该口令码已被核销并绑定其他后端，无法激活第二个后端',
            },
          }));
          return;
        }
        if (params.otpVerifyUrl?.trim()) {
          setOtpVerifyUrlByFamily((prev) => ({
            ...prev,
            [activeBackendFamily.key]: params.otpVerifyUrl!.trim(),
          }));
        }
        setUsedActivationPasscodes((prev) => {
          const next = new Set(prev);
          next.add(cleanPasscode);
          return next;
        });
        setConsoleAdminByFamily((prev) => ({
          ...prev,
          [activeBackendFamily.key]: {
            configured: true,
            unlocked: true,
            hasPassword: Boolean(consoleSecretByFamily[activeBackendFamily.key]),
            username: activeConsoleAdmin.username,
            displayName: activeConsoleAdmin.displayName,
            error: null,
          },
        }));
        updateFamily(activeBackendFamily.key, (fam) => ({
          ...fam,
          server: {
            ...fam.server,
            running: true,
            paired: true,
          },
        }));
      }}
      onSaveLocalAdmin={(params) => {
        const cleanAdminAccount = normalizePhone(params.adminAccount);
        if (cleanAdminAccount.length < 3) {
          return '请填写有效的管理员账号或手机号';
        }
        if (params.password.length < 4 || params.password !== params.confirmPassword) {
          return '请设置至少 4 位密码并保证两次输入一致';
        }
        const resolvedAdminName = params.displayName.trim() || cleanAdminAccount || '管理员';
        const adminCode =
          activeBackendFamily.server.adminPasscode ||
          deterministicPasscode16(`admin-${cleanAdminAccount}-${activeBackendFamily.key}`);

        setConsoleSecretByFamily((prev) => ({
          ...prev,
          [activeBackendFamily.key]: params.password,
        }));
        setConsoleAdminByFamily((prev) => ({
          ...prev,
          [activeBackendFamily.key]: {
            configured: true,
            unlocked: true,
            hasPassword: true,
            username: cleanAdminAccount,
            displayName: resolvedAdminName,
            error: null,
          },
        }));
        setAdminChatLoggedOutByFamily((prev) => ({
          ...prev,
          [activeBackendFamily.key]: false,
        }));
        updateFamily(activeBackendFamily.key, (fam) => {
          const existingAdminMember = fam.members.find(
            (m) => m.isAdmin || (m.phone && normalizePhone(m.phone) === cleanAdminAccount)
          );
          const adminMemberId = existingAdminMember?.id ?? `u-${cleanAdminAccount}`;
          const nextAdminMember: FamilyMember = {
            id: adminMemberId,
            phone: cleanAdminAccount,
            displayName: resolvedAdminName,
            roleLabel: '管理员',
            online: true,
            pin: params.password,
            isAdmin: true,
          };
          const nextMembers = existingAdminMember
            ? fam.members.map((m) => (m.id === adminMemberId ? nextAdminMember : m))
            : [nextAdminMember, ...fam.members];
          const hasPhoneEntry = fam.server.authorizedPhones.some(
            (p) => normalizePhone(p.phone) === cleanAdminAccount
          );
          const nextPhones = hasPhoneEntry
            ? fam.server.authorizedPhones.map((p) =>
                normalizePhone(p.phone) === cleanAdminAccount
                  ? {
                      ...p,
                      note: `管理员（${resolvedAdminName}）`,
                      usedByMemberId: adminMemberId,
                      usedByDisplayName: resolvedAdminName,
                    }
                  : p
              )
            : [
                {
                  phone: cleanAdminAccount,
                  note: `管理员（${resolvedAdminName}）`,
                  passcode: adminCode,
                  usedByMemberId: adminMemberId,
                  usedByDisplayName: resolvedAdminName,
                  createdAt: Date.now(),
                },
                ...fam.server.authorizedPhones,
              ];
          return {
            ...fam,
            server: {
              ...fam.server,
              running: true,
              paired: true,
              authorizedAdminAccount: cleanAdminAccount,
              adminPasscode: adminCode,
              familyName:
                fam.server.familyName && !fam.server.familyName.startsWith('待激活后端')
                  ? fam.server.familyName
                  : `${resolvedAdminName} 的家庭`,
              authorizedPhones: nextPhones,
            },
            members: nextMembers,
          };
        });
        setSavedAccounts((prev) => {
          const famId = activeBackendFamily.server.boundFamilyId;
          const adminMemberId = `u-${cleanAdminAccount}`;
          const nextAccKey = `${famId}::${adminMemberId}`;
          const nextFamilyName =
            activeBackendFamily.server.familyName && !activeBackendFamily.server.familyName.startsWith('待激活后端')
              ? activeBackendFamily.server.familyName
              : `${resolvedAdminName} 的自建网络`;
          const newEntry: SavedFrontendAccount = {
            accountKey: nextAccKey,
            familyKey: activeBackendFamily.key,
            familyId: famId,
            familyName: nextFamilyName,
            serverUrl: activeBackendFamily.server.tunnelPublicUrl || 'https://hearth-my-node.ts.net:3000',
            fallbackDomains: activeBackendFamily.server.fallbackDomains ?? [],
            userId: adminMemberId,
            phone: cleanAdminAccount,
            displayName: resolvedAdminName,
            roleLabel: '管理员',
            isAdmin: true,
            passphrase: `auto-family-cipher-${activeBackendFamily.key}`,
            loggedIn: true,
          };
          const hasHostEntry = prev.some((a) => a.familyKey === activeBackendFamily.key && a.isAdmin);
          if (hasHostEntry) {
            return prev.map((a) =>
              a.familyKey === activeBackendFamily.key && a.isAdmin
                ? { ...a, phone: cleanAdminAccount, displayName: resolvedAdminName, familyName: nextFamilyName }
                : a
            );
          }
          return [newEntry, ...prev];
        });
        return null;
      }}
      onLoginConsoleAdmin={(account, password) => {
        const clean = normalizePhone(account);
        const liveAdmin = activeBackendFamily.members.find((m) => m.isAdmin);
        const secret = liveAdmin?.pin || consoleSecretByFamily[activeBackendFamily.key] || '1234';
        const matchesUser =
          (clean.length > 0 &&
            (clean === normalizePhone(activeConsoleAdmin.username) ||
              clean === normalizePhone(activeBackendFamily.server.authorizedAdminAccount) ||
              (liveAdmin?.phone ? clean === normalizePhone(liveAdmin.phone) : false))) ||
          (account.trim().length > 0 &&
            (account.trim() === activeConsoleAdmin.displayName ||
              account.trim() === liveAdmin?.displayName));
        if (!matchesUser || password !== secret) {
          setConsoleAdminByFamily((prev) => ({
            ...prev,
            [activeBackendFamily.key]: {
              ...activeConsoleAdmin,
              error: '管理员账号或密码错误（演示默认 1234）',
            },
          }));
          return;
        }
        setConsoleAdminByFamily((prev) => ({
          ...prev,
          [activeBackendFamily.key]: {
            ...activeConsoleAdmin,
            unlocked: true,
            error: null,
          },
        }));
        setAdminChatLoggedOutByFamily((prev) => ({
          ...prev,
          [activeBackendFamily.key]: false,
        }));
      }}
      onLockConsole={() =>
        setConsoleAdminByFamily((prev) => ({
          ...prev,
          [activeBackendFamily.key]: {
            ...activeConsoleAdmin,
            unlocked: false,
            error: null,
          },
        }))
      }
      onSaveTunnelConfig={(token, domain, familyName) => {
        const cleanToken = token.trim();
        if (cleanToken.length < 6) {
          return '请填入有效的 Cloudflare Tunnel Token';
        }
        const normDomain = normalizeHttpsUrl(domain);
        if (!normDomain.ok) {
          return normDomain.error;
        }
        const nextFamilyName =
          familyName.trim() || activeBackendFamily.server.familyName || '我的家庭';
        const merged = mergeUniqueDomains(
          [normDomain.url],
          activeBackendFamily.server.fallbackDomains
        );
        updateFamily(activeBackendFamily.key, (fam) => ({
          ...fam,
          server: {
            ...fam.server,
            running: true,
            paired: true,
            tunnelKind: 'dedicated',
            tunnelRunning: true,
            tunnelToken: cleanToken,
            tunnelPublicUrl: normDomain.url,
            fallbackDomains: merged,
            familyName: nextFamilyName,
          },
        }));
        persistVaultDomains(activeBackendFamily.server.boundFamilyId, merged);
        setSavedAccounts((prev) =>
          prev.map((a) =>
            a.familyId === activeBackendFamily.server.boundFamilyId
              ? { ...a, fallbackDomains: merged }
              : a
          )
        );
        return null;
      }}
      onStopTunnel={() => {
        updateFamily(activeBackendFamily.key, (fam) => ({
          ...fam,
          server: {
            ...fam.server,
            tunnelRunning: false,
          },
        }));
      }}
      onRevokeAuthorizedPhone={(phone) => handleRevokePhone(activeBackendFamily.key, phone)}
      onToggleRegistrationLock={(locked) =>
        updateFamily(activeBackendFamily.key, (fam) => ({
          ...fam,
          server: { ...fam.server, registrationLocked: locked },
        }))
      }
      onUpdateRoomConfig={(roomId, visibleToAll, visibleMemberIds, aiEnabled) => {
        updateFamily(activeBackendFamily.key, (fam) => ({
          ...fam,
          rooms: fam.rooms.map((r) =>
            r.id === roomId
              ? {
                  ...r,
                  visibleToAll: r.isPrivate ? false : visibleToAll,
                  visibleMemberIds: r.isPrivate || !visibleToAll ? visibleMemberIds : [],
                  aiEnabled,
                }
              : r
          ),
        }));
      }}
      onCreatePrivateRoom={(name, description, memberIds) =>
        handleCreatePrivateRoom(activeBackendFamily.key, name, description, memberIds)
      }
      onDeletePrivateRoom={(roomId) =>
        handleDeletePrivateRoom(activeBackendFamily.key, roomId)
      }
      onClearRoomMessages={(roomId) =>
        updateFamily(activeBackendFamily.key, (fam) => ({
          ...fam,
          messages: fam.messages.filter((m) => m.roomId !== roomId),
        }))
      }
      onClearAllMessages={() =>
        updateFamily(activeBackendFamily.key, (fam) => ({
          ...fam,
          messages: [],
        }))
      }
      onSetRoomAutoClean={(roomId, days) => {
        const safeDays = Math.max(0, days);
        const cutoff = safeDays > 0 ? Date.now() - safeDays * 86_400_000 : 0;
        updateFamily(activeBackendFamily.key, (fam) => ({
          ...fam,
          rooms: fam.rooms.map((r) => (r.id === roomId ? { ...r, autoCleanDays: safeDays } : r)),
          messages:
            safeDays > 0
              ? fam.messages.filter((m) => m.roomId !== roomId || m.createdAt >= cutoff)
              : fam.messages,
        }));
      }}
      onCopyToClipboard={setCopiedText}
    />
  ) : null;

  const safariFam = families[0];
  const safariFallbackDomains = mergeUniqueDomains(
    [safariFam.server.tunnelPublicUrl ?? ''],
    safariFam.server.fallbackDomains,
    memberDomainVault[safariFam.server.boundFamilyId]
  );
  const safariActiveDomain =
    activeDomainByFamily[safariFam.key] ||
    safariFallbackDomains[0] ||
    'https://chat-alpha.example.com';
  const safariSavedAccounts: SavedFrontendAccount[] = safariFam.members.map((m) => ({
    accountKey: `${safariFam.server.boundFamilyId}::${m.id}`,
    familyKey: safariFam.key,
    familyId: safariFam.server.boundFamilyId,
    familyName: safariFam.server.familyName,
    serverUrl: safariActiveDomain,
    fallbackDomains: safariFallbackDomains,
    userId: m.id,
    phone: m.phone,
    displayName: m.displayName,
    roleLabel: m.roleLabel,
    isAdmin: Boolean(m.isAdmin),
    passphrase: `auto-family-cipher-${safariFam.key}`,
    loggedIn: !Boolean(adminChatLoggedOutByFamily[`safari-${safariFam.key}-${m.id}`]),
  }));
  const activeSafariAccount =
    safariSavedAccounts.find((a) => a.accountKey === safariAccountKey) ?? safariSavedAccounts[0] ?? null;
  const activeSafariMember =
    activeSafariAccount && activeSafariAccount.loggedIn
      ? safariFam.members.find((m) => m.id === activeSafariAccount.userId) ?? null
      : null;
  const safariVisibleRooms = safariFam.rooms.filter((room) => {
    if (room.id.startsWith('dm:')) {
      return activeSafariMember ? (room.visibleMemberIds ?? []).includes(activeSafariMember.id) : false;
    }
    if (room.isPrivate) {
      return activeSafariMember ? (room.visibleMemberIds ?? []).includes(activeSafariMember.id) : false;
    }
    if (room.visibleToAll !== false) return true;
    if (activeSafariMember?.isAdmin) return true;
    return activeSafariMember ? (room.visibleMemberIds ?? []).includes(activeSafariMember.id) : false;
  });
  const safariMemberStorageKey = activeSafariMember ? `${safariFam.key}::${activeSafariMember.id}` : '';
  const safariChatPolicy = safariMemberStorageKey
    ? (memberChatPolicyByKey[safariMemberStorageKey] ?? { memoryOnlyChat: false, localAutoCleanMinutes: 0 })
    : { memoryOnlyChat: false, localAutoCleanMinutes: 0 };
  const safariDistributedMsgs = activeSafariMember
    ? (distributedMessagesByMember[safariMemberStorageKey] ?? [])
    : [];
  const combinedSafariMessages = [
    ...safariFam.messages,
    ...(standbyBufferMessagesByFamily[safariFam.key] ?? []),
    ...safariDistributedMsgs,
  ].filter((msg, idx, arr) => arr.findIndex((m) => m.id === msg.id) === idx);
  const safariVideoParticipants: VideoRoomParticipant[] = [
    ...(inVideoRoomByFamily[safariFam.key] && activeSafariMember
      ? [
          {
            id: activeSafariMember.id,
            displayName: activeSafariMember.displayName,
            roleLabel: activeSafariMember.roleLabel,
            micMuted: myVideoMicMuted,
            camOff: myVideoCamOff,
            isLocal: true,
          },
        ]
      : []),
    ...(remoteVideoPeersByFamily[safariFam.key] ?? []).filter((p) => p.id !== activeSafariMember?.id),
  ];

  return (
    <div className="min-h-screen bg-[#F6F7F5] text-[#111827] flex flex-col">
      {/* Clean Top Mode Switcher */}
      <div className="sticky top-0 z-40 bg-white/95 backdrop-blur border-b border-[#E1E5E0] h-14 px-4 flex items-center justify-center">
        <div
          role="tablist"
          aria-label="HearthChat 功能界面切换"
          className="inline-flex items-center gap-1 p-1 bg-[#F6F7F5] border border-[#E1E5E0] rounded-xl overflow-x-auto max-w-full"
        >
          <button
            type="button"
            role="tab"
            aria-selected={activeInterface === 'frontend'}
            onClick={() => setActiveInterface('frontend')}
            className={`inline-flex items-center gap-2 px-4 py-1.5 text-sm font-medium rounded-lg transition-colors whitespace-nowrap shrink-0 ${
              activeInterface === 'frontend'
                ? 'bg-[#0F6E63] text-white'
                : 'text-[#5D6660] hover:text-[#111827]'
            }`}
          >
            <Smartphone className="w-4 h-4" />
            HearthChat 统一客户端 (:admin-app)
          </button>
          <button
            type="button"
            role="tab"
            aria-selected={activeInterface === 'safari'}
            onClick={() => setActiveInterface('safari')}
            className={`inline-flex items-center gap-2 px-4 py-1.5 text-sm font-medium rounded-lg transition-colors whitespace-nowrap shrink-0 ${
              activeInterface === 'safari'
                ? 'bg-[#0F6E63] text-white'
                : 'text-[#5D6660] hover:text-[#111827]'
            }`}
          >
            <Globe className="w-4 h-4" />
            iPhone Safari 免装网页端
          </button>
          <button
            type="button"
            role="tab"
            aria-selected={activeInterface === 'source'}
            onClick={() => setActiveInterface('source')}
            className={`inline-flex items-center gap-2 px-4 py-1.5 text-sm font-medium rounded-lg transition-colors whitespace-nowrap shrink-0 ${
              activeInterface === 'source'
                ? 'bg-[#111827] text-white'
                : 'text-[#5D6660] hover:text-[#111827]'
            }`}
          >
            <Code2 className="w-4 h-4" />
            工程源码
          </button>
        </div>
      </div>

      <main className="flex-1">
        {activeInterface === 'frontend' && (
          <FrontendChatView
            server={activeFrontendFamily.server}
            members={activeFrontendFamily.members}
            rooms={visibleFrontendRooms}
            messages={combinedFrontendMessages}
            currentUserId={activeAccount?.userId ?? ''}
            savedAccounts={savedAccounts}
            activeAccountKey={activeAccount?.accountKey ?? ''}
            activePassphrase={activeAccount?.passphrase ?? 'auto-family-cipher'}
            presets={memberPresets}
            unifiedAppMode={true}
            allowQuickAdmin={false}
            showDomainsTab={false}
            memberOnlyMode={true}
            hasAppLock={appLockPin.length > 0}
            appLocked={appLocked}
            onUnlockAppLock={(pin) => {
              if (!appLockPin) return null;
              if (pin.trim() !== appLockPin) {
                return '本机应用锁密码不正确';
              }
              setAppLocked(false);
              return null;
            }}
            onLockAppLocally={() => {
              if (appLockPin) setAppLocked(true);
            }}
            onSetOrUpdateAppLock={(currentPin, newPin) => {
              if (appLockPin && currentPin.trim() !== appLockPin) {
                return '当前应用锁密码校验失败';
              }
              setAppLockPin(newPin.trim());
              return null;
            }}
            onDisableAppLock={(currentPin) => {
              if (appLockPin && currentPin.trim() !== appLockPin) {
                return '当前应用锁密码校验失败';
              }
              setAppLockPin('');
              setAppLocked(false);
              return null;
            }}
            adminAuthorized={adminAuthorized}
            onVerifyAdminOtp={verifySelfHostedOtp}
            selfHostedConsoleNode={backendConsoleNode}
            selfHostedConsoleOpen={selfHostedConsoleOpen}
            onOpenSelfHostedConsole={() => setSelfHostedConsoleOpen(true)}
            localHostFamilyName={activeBackendFamily.server.familyName}
            localHostAdminAccount={activeBackendFamily.server.authorizedAdminAccount}
            onSwitchToLocalHost={() => {
              const hostAdmin = activeBackendFamily.members.find((m) => m.isAdmin);
              if (hostAdmin) {
                const accKey = `${activeBackendFamily.server.boundFamilyId}::${hostAdmin.id}`;
                setActiveAccountKey(accKey);
              } else {
                setSelfHostedConsoleOpen(true);
              }
            }}
            onUpdateNickname={(nickname) => {
              const clean = nickname.trim();
              if (clean.length < 2) return '昵称至少需要 2 个字符';
              if (!activeAccount?.userId) return '请先登录网络账号';
              updateFamily(activeFrontendFamily.key, (fam) => ({
                ...fam,
                members: fam.members.map((m) =>
                  m.id === activeAccount.userId ? { ...m, displayName: clean } : m
                ),
              }));
              setSavedAccounts((prev) =>
                prev.map((a) =>
                  a.accountKey === activeAccount.accountKey ? { ...a, displayName: clean } : a
                )
              );
              return null;
            }}
            onConnectWithTsnetCode={handleConnectWithTsnetCode}
            availableBackendTargets={availableBackendTargets}
            latestAuthorizedEntry={latestAuthorizedEntry}
            aiPendingRoomId={aiPendingRoomId}
            aiError={aiError}
            receivedFallbackDomains={frontendFallbackDomains}
            activeDomainUrl={frontendActiveDomain}
            simulatedPrimaryDown={frontendPrimaryDown}
            standbyFailoverActive={frontendStandbyFailoverActive}
            p2pOnlyActive={frontendP2pOnlyActive}
            standbyBufferedCount={frontendStandbyBufferedMsgs.length}
            p2pOutboxCount={frontendP2pOutboxMsgs.length}
            onSimulateIncomingP2pMessage={(roomId) => {
              const peer =
                activeFrontendFamily.members.find((m) => m.id !== activeAccount?.userId) ??
                {
                  id: 'peer-tsnet-member',
                  displayName: 'Mia (tsnet节点)',
                  roleLabel: '成员',
                };
              const ts = Date.now();
              const passphrase = activeAccount?.passphrase ?? 'auto-family-cipher';
              const text = `[tsnet 无中心 P2P 直连] 主备暂离线，已直接点对点送达（主端上线后自动补传归档）`;
              const p2pMsg: ChatMessage = {
                id: `p2p-${ts}-${Math.random().toString(36).slice(2, 6)}`,
                roomId,
                senderId: peer.id,
                senderName: peer.displayName,
                senderRole: peer.roleLabel,
                plaintext: text,
                ciphertextPreview: `${pseudoBase64(`${passphrase}:${text}`, 28)}==`,
                ivPreview: pseudoBase64(`${roomId}:${ts}`, 12),
                createdAt: ts,
              };
              setP2pIncomingMessagesByFamily((prev) => ({
                ...prev,
                [frontendFamKey]: [...(prev[frontendFamKey] ?? []), p2pMsg],
              }));
            }}
            onSaveMemberFallbackDomains={(domains) => {
              const stored = persistVaultDomains(
                activeFrontendFamily.server.boundFamilyId,
                domains
              );
              setSavedAccounts((prev) =>
                prev.map((a) =>
                  a.familyId === activeFrontendFamily.server.boundFamilyId
                    ? { ...a, fallbackDomains: stored }
                    : a
                )
              );
            }}
            onSwitchActiveDomain={(domain) => {
              setActiveDomainByFamily((prev) => ({
                ...prev,
                [activeFrontendFamily.key]: domain,
              }));
            }}
            onProbeFallbackFailover={() => {
              const famKey = activeFrontendFamily.key;
              const primaryUrl = (activeFrontendFamily.server.tunnelPublicUrl ?? '').replace(/\/+$/, '');
              const isDown = Boolean(simulatedPrimaryDownByFamily[famKey]);
              if (!isDown && primaryUrl) {
                setActiveDomainByFamily((prev) => ({ ...prev, [famKey]: primaryUrl }));
                return {
                  ok: true,
                  switchedTo: primaryUrl,
                  message: `主域名 ${primaryUrl} 探测正常，已保持主线直连。`,
                };
              }
              const backup = frontendFallbackDomains.find(
                (d) => d.toLowerCase() !== primaryUrl.toLowerCase()
              );
              if (!backup) {
                return {
                  ok: false,
                  message: '主域名失联且本机兜底库暂无备用域名，请添加或联系管理员下发。',
                };
              }
              setActiveDomainByFamily((prev) => ({ ...prev, [famKey]: backup }));
              return {
                ok: true,
                switchedTo: backup,
                message: `检测到主域名不可达，已自动探测并切换至可用备用域名：${backup}`,
              };
            }}
            videoParticipants={videoParticipants}
            inVideoRoom={isLocalInVideo}
            invitedVideoMemberIds={invitedVideoMemberIdsByFamily[frontendFamKey] ?? []}
            videoRoomHostName={videoHostNameByFamily[frontendFamKey] ?? ''}
            myVideoMicMuted={myVideoMicMuted}
            myVideoCamOff={myVideoCamOff}
            onJoinVideoRoom={(invitedIds) => {
              setInVideoRoomByFamily((prev) => ({
                ...prev,
                [frontendFamKey]: true,
              }));
              if (invitedIds && invitedIds.length > 0) {
                const merged = Array.from(
                  new Set([
                    ...(currentFrontendMember ? [currentFrontendMember.id] : []),
                    ...invitedIds,
                  ])
                );
                setInvitedVideoMemberIdsByFamily((prev) => ({
                  ...prev,
                  [frontendFamKey]: merged,
                }));
                if (currentFrontendMember) {
                  setVideoHostNameByFamily((prev) => ({
                    ...prev,
                    [frontendFamKey]: currentFrontendMember.displayName,
                  }));
                }
              }
            }}
            onInviteVideoMembers={(memberIds) => {
              if (!memberIds.length) return;
              setInvitedVideoMemberIdsByFamily((prev) => ({
                ...prev,
                [frontendFamKey]: Array.from(
                  new Set([
                    ...(prev[frontendFamKey] ?? []),
                    ...(currentFrontendMember ? [currentFrontendMember.id] : []),
                    ...memberIds,
                  ])
                ),
              }));
            }}
            onLeaveVideoRoom={() => {
              setInVideoRoomByFamily((prev) => ({
                ...prev,
                [frontendFamKey]: false,
              }));
              if ((remoteVideoPeersByFamily[frontendFamKey] ?? []).length === 0) {
                setInvitedVideoMemberIdsByFamily((prev) => ({ ...prev, [frontendFamKey]: [] }));
                setVideoHostNameByFamily((prev) => ({ ...prev, [frontendFamKey]: '' }));
              }
            }}
            onToggleVideoMic={() => setMyVideoMicMuted((v) => !v)}
            onToggleVideoCam={() => setMyVideoCamOff((v) => !v)}
            onToggleSimulatedRemoteParticipant={() => {
              const famKey = activeFrontendFamily.key;
              setRemoteVideoPeersByFamily((prev) => {
                const cur = prev[famKey] ?? [];
                const extraId = 'sim-nina';
                const hasExtra = cur.some((p) => p.id === extraId);
                const next = hasExtra
                  ? cur.filter((p) => p.id !== extraId)
                  : [
                      ...cur,
                      { id: extraId, displayName: 'Nina', roleLabel: '家人', micMuted: false, camOff: false },
                    ];
                return { ...prev, [famKey]: next };
              });
            }}
            onDismissAiError={() => setAiError(null)}
            onSwitchSavedAccount={(accountKey) => setActiveAccountKey(accountKey)}
            onReloginSavedAccount={(accountKey, password) => {
              const target = savedAccounts.find((a) => a.accountKey === accountKey);
              if (!target) return '账号不存在';
              const fam = families.find((f) => f.key === target.familyKey);
              const member = fam?.members.find((m) => m.id === target.userId);
              if (!member || member.pin !== password) return '登录密码错误（演示默认 1234）';
              setSavedAccounts((prev) =>
                prev.map((a) => (a.accountKey === accountKey ? { ...a, loggedIn: true } : a))
              );
              setActiveAccountKey(accountKey);
              return null;
            }}
            onLogoutCurrentAccount={() => {
              if (!activeAccount) return;
              if (frontendChatPolicy.memoryOnlyChat && frontendMemberStorageKey) {
                clearMemberLocalAll(frontendMemberStorageKey, frontendFamKey);
              }
              setSavedAccounts((prev) =>
                prev.map((a) =>
                  a.accountKey === activeAccount.accountKey ? { ...a, loggedIn: false } : a
                )
              );
            }}
            memoryOnlyChat={frontendChatPolicy.memoryOnlyChat}
            localAutoCleanMinutes={frontendChatPolicy.localAutoCleanMinutes}
            onToggleMemoryOnlyChat={(enabled) => {
              if (!frontendMemberStorageKey) return;
              updateMemberChatPolicy(frontendMemberStorageKey, (cur) => ({
                ...cur,
                memoryOnlyChat: enabled,
              }));
            }}
            onChangeLocalAutoCleanMinutes={(minutes) => {
              if (!frontendMemberStorageKey) return;
              const clean = Math.max(0, minutes);
              updateMemberChatPolicy(frontendMemberStorageKey, (cur) => ({
                ...cur,
                localAutoCleanMinutes: clean,
              }));
              if (clean > 0) {
                applyLocalRetentionNow(frontendMemberStorageKey, clean);
              }
            }}
            onClearAllLocalHistory={() => {
              clearMemberLocalAll(frontendMemberStorageKey, frontendFamKey);
            }}
            onProbeTargetOrDomain={handleProbeTargetOrDomain}
            onConnectWithPassword={handleConnectWithPassword}
            onConnectWithPasscode={handleConnectWithPasscode}
            onUpdateRoomConfig={(roomId, visibleToAll, visibleMemberIds, aiEnabled) => {
              updateFamily(activeFrontendFamily.key, (fam) => ({
                ...fam,
                rooms: fam.rooms.map((r) =>
                  r.id === roomId
                    ? {
                        ...r,
                        visibleToAll: r.isPrivate ? false : visibleToAll,
                        visibleMemberIds: r.isPrivate || !visibleToAll ? visibleMemberIds : [],
                        aiEnabled,
                      }
                    : r
                ),
              }));
            }}
            onOpenDirectRoom={(peerId) => {
              if (!activeAccount?.userId) {
                return { ok: false, error: '请先登录账号' };
              }
              return handleOpenDirectRoom(activeFrontendFamily.key, activeAccount.userId, peerId);
            }}
            onWipeRoomMessages={(roomId) => {
              if (!activeAccount?.userId) return;
              handleWipeRoomMessages(activeFrontendFamily.key, roomId, activeAccount.userId);
            }}
            onSendMessage={(roomId, text, passphrase) => {
              if (!activeAccount?.userId) return;
              sendFamilyMessage(
                activeFrontendFamily.key,
                activeAccount.userId,
                roomId,
                text,
                passphrase
              );
            }}
            onAuthorizePhone={(phone, note) =>
              handleAuthorizePhone(activeFrontendFamily.key, phone, note)
            }
            onRevokeAuthorizedPhone={(phone) =>
              handleRevokePhone(activeFrontendFamily.key, phone)
            }
            onAdminResetMemberPin={(memberId, newPin) =>
              updateFamily(activeFrontendFamily.key, (fam) => ({
                ...fam,
                members: fam.members.map((m) => (m.id === memberId ? { ...m, pin: newPin } : m)),
              }))
            }
            onAdminRemoveMember={(memberId) =>
              handleRemoveMember(activeFrontendFamily.key, memberId)
            }
            onToggleRegistrationLock={(locked) =>
              updateFamily(activeFrontendFamily.key, (fam) => ({
                ...fam,
                server: { ...fam.server, registrationLocked: locked },
              }))
            }
            onChangeMemberPin={(currentPin, newPin) => {
              if (!activeAccount?.userId) return '请先登录账号';
              return handleChangeMemberPin(
                activeFrontendFamily.key,
                activeAccount.userId,
                currentPin,
                newPin
              );
            }}
            onCopyToClipboard={setCopiedText}
          />
        )}

        {activeInterface === 'safari' && (
          <FrontendChatView
            key={`safari-portal-${safariFam.key}`}
            server={safariFam.server}
            members={safariFam.members}
            rooms={safariVisibleRooms}
            messages={combinedSafariMessages}
            currentUserId={activeSafariMember?.id ?? ''}
            savedAccounts={safariSavedAccounts}
            activeAccountKey={activeSafariAccount?.accountKey ?? ''}
            activePassphrase={`auto-family-cipher-${safariFam.key}`}
            presets={presets}
            availableBackendTargets={availableBackendTargets}
            latestAuthorizedEntry={latestAuthorizedEntry}
            aiPendingRoomId={aiPendingRoomId}
            aiError={aiError}
            receivedFallbackDomains={safariFallbackDomains}
            activeDomainUrl={safariActiveDomain}
            simulatedPrimaryDown={Boolean(simulatedPrimaryDownByFamily[safariFam.key])}
            standbyFailoverActive={
              Boolean(simulatedPrimaryDownByFamily[safariFam.key]) &&
              !Boolean(simulatedStandbyDownByFamily[safariFam.key])
            }
            p2pOnlyActive={
              Boolean(simulatedPrimaryDownByFamily[safariFam.key]) &&
              Boolean(simulatedStandbyDownByFamily[safariFam.key])
            }
            standbyBufferedCount={(standbyBufferMessagesByFamily[safariFam.key] ?? []).length}
            p2pOutboxCount={(p2pOutboxMessagesByFamily[safariFam.key] ?? []).length}
            unifiedAppMode={false}
            allowQuickAdmin={true}
            showDomainsTab={true}
            memberOnlyMode={false}
            onSaveMemberFallbackDomains={(domains) => {
              persistVaultDomains(safariFam.server.boundFamilyId, domains);
            }}
            onSwitchActiveDomain={(domain) => {
              setActiveDomainByFamily((prev) => ({
                ...prev,
                [safariFam.key]: domain,
              }));
            }}
            onProbeFallbackFailover={() => {
              const primaryUrl = (safariFam.server.tunnelPublicUrl ?? '').replace(/\/+$/, '');
              const isDown = Boolean(simulatedPrimaryDownByFamily[safariFam.key]);
              if (!isDown && primaryUrl) {
                setActiveDomainByFamily((prev) => ({ ...prev, [safariFam.key]: primaryUrl }));
                return {
                  ok: true,
                  switchedTo: primaryUrl,
                  message: `主域名 ${primaryUrl} 探测正常，已保持主线直连。`,
                };
              }
              const backup = safariFallbackDomains.find(
                (d) => d.toLowerCase() !== primaryUrl.toLowerCase()
              );
              if (!backup) {
                return {
                  ok: false,
                  message: '主域名失联且本机兜底库暂无备用域名，请添加或前往主控台配置。',
                };
              }
              setActiveDomainByFamily((prev) => ({ ...prev, [safariFam.key]: backup }));
              return {
                ok: true,
                switchedTo: backup,
                message: `检测到主域名不可达，已自动探测并切换至可用备用域名：${backup}`,
              };
            }}
            videoParticipants={safariVideoParticipants}
            inVideoRoom={Boolean(inVideoRoomByFamily[safariFam.key])}
            invitedVideoMemberIds={invitedVideoMemberIdsByFamily[safariFam.key] ?? []}
            videoRoomHostName={videoHostNameByFamily[safariFam.key] ?? ''}
            myVideoMicMuted={myVideoMicMuted}
            myVideoCamOff={myVideoCamOff}
            onJoinVideoRoom={(invitedIds) => {
              setInVideoRoomByFamily((prev) => ({ ...prev, [safariFam.key]: true }));
              if (invitedIds && invitedIds.length > 0 && activeSafariMember) {
                setInvitedVideoMemberIdsByFamily((prev) => ({
                  ...prev,
                  [safariFam.key]: Array.from(new Set([activeSafariMember.id, ...invitedIds])),
                }));
                setVideoHostNameByFamily((prev) => ({
                  ...prev,
                  [safariFam.key]: activeSafariMember.displayName,
                }));
              }
            }}
            onInviteVideoMembers={(memberIds) => {
              if (!memberIds.length) return;
              setInvitedVideoMemberIdsByFamily((prev) => ({
                ...prev,
                [safariFam.key]: Array.from(
                  new Set([
                    ...(prev[safariFam.key] ?? []),
                    ...(activeSafariMember ? [activeSafariMember.id] : []),
                    ...memberIds,
                  ])
                ),
              }));
            }}
            onLeaveVideoRoom={() => {
              setInVideoRoomByFamily((prev) => ({ ...prev, [safariFam.key]: false }));
            }}
            onToggleVideoMic={() => setMyVideoMicMuted((v) => !v)}
            onToggleVideoCam={() => setMyVideoCamOff((v) => !v)}
            onToggleSimulatedRemoteParticipant={() => {
              const famKey = safariFam.key;
              setRemoteVideoPeersByFamily((prev) => {
                const cur = prev[famKey] ?? [];
                const extraId = 'sim-nina';
                const hasExtra = cur.some((p) => p.id === extraId);
                const next = hasExtra
                  ? cur.filter((p) => p.id !== extraId)
                  : [
                      ...cur,
                      { id: extraId, displayName: 'Nina', roleLabel: '家人', micMuted: false, camOff: false },
                    ];
                return { ...prev, [famKey]: next };
              });
            }}
            onDismissAiError={() => setAiError(null)}
            onSwitchSavedAccount={(accountKey) => {
              setSafariAccountKey(accountKey);
              const target = safariSavedAccounts.find((a) => a.accountKey === accountKey);
              if (target) {
                setAdminChatLoggedOutByFamily((prev) => ({
                  ...prev,
                  [`safari-${safariFam.key}-${target.userId}`]: false,
                }));
              }
            }}
            onReloginSavedAccount={(accountKey, password) => {
              const target = safariSavedAccounts.find((a) => a.accountKey === accountKey);
              const member = target ? safariFam.members.find((m) => m.id === target.userId) : null;
              if (!member || member.pin !== password) return '登录密码错误（演示默认 1234）';
              setAdminChatLoggedOutByFamily((prev) => ({
                ...prev,
                [`safari-${safariFam.key}-${member.id}`]: false,
              }));
              setSafariAccountKey(accountKey);
              return null;
            }}
            onLogoutCurrentAccount={() => {
              if (!activeSafariMember) return;
              if (safariChatPolicy.memoryOnlyChat && safariMemberStorageKey) {
                clearMemberLocalAll(safariMemberStorageKey, safariFam.key);
              }
              setAdminChatLoggedOutByFamily((prev) => ({
                ...prev,
                [`safari-${safariFam.key}-${activeSafariMember.id}`]: true,
              }));
            }}
            memoryOnlyChat={safariChatPolicy.memoryOnlyChat}
            localAutoCleanMinutes={safariChatPolicy.localAutoCleanMinutes}
            onToggleMemoryOnlyChat={(enabled) => {
              if (!safariMemberStorageKey) return;
              updateMemberChatPolicy(safariMemberStorageKey, (cur) => ({
                ...cur,
                memoryOnlyChat: enabled,
              }));
            }}
            onChangeLocalAutoCleanMinutes={(minutes) => {
              if (!safariMemberStorageKey) return;
              const clean = Math.max(0, minutes);
              updateMemberChatPolicy(safariMemberStorageKey, (cur) => ({
                ...cur,
                localAutoCleanMinutes: clean,
              }));
              if (clean > 0) applyLocalRetentionNow(safariMemberStorageKey, clean);
            }}
            onClearAllLocalHistory={() => {
              clearMemberLocalAll(safariMemberStorageKey, safariFam.key);
            }}
            onProbeTargetOrDomain={handleProbeTargetOrDomain}
            onConnectWithPassword={handleConnectWithPassword}
            onConnectWithPasscode={handleConnectWithPasscode}
            onUpdateRoomConfig={(roomId, visibleToAll, visibleMemberIds, aiEnabled) => {
              updateFamily(safariFam.key, (fam) => ({
                ...fam,
                rooms: fam.rooms.map((r) =>
                  r.id === roomId
                    ? {
                        ...r,
                        visibleToAll: r.isPrivate ? false : visibleToAll,
                        visibleMemberIds: r.isPrivate || !visibleToAll ? visibleMemberIds : [],
                        aiEnabled,
                      }
                    : r
                ),
              }));
            }}
            onCreatePrivateRoom={(name, description, memberIds) =>
              handleCreatePrivateRoom(safariFam.key, name, description, memberIds)
            }
            onDeletePrivateRoom={(roomId) => handleDeletePrivateRoom(safariFam.key, roomId)}
            onOpenDirectRoom={(peerId) => {
              if (!activeSafariMember) return { ok: false, error: '请先登录账号' };
              return handleOpenDirectRoom(safariFam.key, activeSafariMember.id, peerId);
            }}
            onWipeRoomMessages={(roomId) => {
              if (!activeSafariMember) return;
              handleWipeRoomMessages(safariFam.key, roomId, activeSafariMember.id);
            }}
            onSendMessage={(roomId, text, passphrase) => {
              if (!activeSafariMember) return;
              sendFamilyMessage(safariFam.key, activeSafariMember.id, roomId, text, passphrase);
            }}
            onAuthorizePhone={(phone, note) => handleAuthorizePhone(safariFam.key, phone, note)}
            onRevokeAuthorizedPhone={(phone) => handleRevokePhone(safariFam.key, phone)}
            onAdminResetMemberPin={(memberId, newPin) =>
              updateFamily(safariFam.key, (fam) => ({
                ...fam,
                members: fam.members.map((m) => (m.id === memberId ? { ...m, pin: newPin } : m)),
              }))
            }
            onAdminRemoveMember={(memberId) => handleRemoveMember(safariFam.key, memberId)}
            onToggleRegistrationLock={(locked) =>
              updateFamily(safariFam.key, (fam) => ({
                ...fam,
                server: { ...fam.server, registrationLocked: locked },
              }))
            }
            onChangeMemberPin={(currentPin, newPin) => {
              if (!activeSafariMember) return '请先登录账号';
              return handleChangeMemberPin(safariFam.key, activeSafariMember.id, currentPin, newPin);
            }}
            onCopyToClipboard={setCopiedText}
          />
        )}

        {activeInterface === 'source' && <ProjectSourceExplorer />}
      </main>
    </div>
  );
}
