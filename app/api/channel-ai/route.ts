import { NextRequest, NextResponse } from 'next/server';
import { GoogleGenAI } from '@google/genai';

interface ChannelAiRequest {
  channelKey?: string;
  channelName?: string;
  text?: string;
  imageBase64?: string;
  imageMimeType?: string;
}

const RATE_LIMIT_WINDOW_MS = 60_000;
const RATE_LIMIT_MAX_REQUESTS = 20;
const MAX_TEXT_LENGTH = 8_000;
const MAX_IMAGE_BASE64_LENGTH = 6_000_000;
const ALLOWED_IMAGE_MIME_TYPES = new Set([
  'image/jpeg',
  'image/png',
  'image/webp',
  'image/gif',
]);

const ipRequestTimestamps = new Map<string, number[]>();

function extractClientIp(req: NextRequest): string {
  const forwarded = req.headers.get('x-forwarded-for');
  if (forwarded) {
    const first = forwarded.split(',')[0]?.trim();
    if (first) return first;
  }
  return req.headers.get('x-real-ip')?.trim() || 'unknown';
}

function checkRateLimit(clientIp: string): boolean {
  const now = Date.now();
  const windowStart = now - RATE_LIMIT_WINDOW_MS;
  if (ipRequestTimestamps.size > 256) {
    for (const [key, stamps] of ipRequestTimestamps.entries()) {
      const recent = stamps.filter((ts) => ts > windowStart);
      if (recent.length === 0) {
        ipRequestTimestamps.delete(key);
      } else {
        ipRequestTimestamps.set(key, recent);
      }
    }
  }
  const existing = (ipRequestTimestamps.get(clientIp) ?? []).filter((ts) => ts > windowStart);
  if (existing.length >= RATE_LIMIT_MAX_REQUESTS) {
    ipRequestTimestamps.set(clientIp, existing);
    return false;
  }
  existing.push(now);
  ipRequestTimestamps.set(clientIp, existing);
  return true;
}

function isSameOriginRequest(req: NextRequest): boolean {
  const allowedHosts = new Set<string>();
  const host = req.headers.get('host')?.split(',')[0]?.trim().toLowerCase();
  const forwardedHost = req.headers.get('x-forwarded-host')?.split(',')[0]?.trim().toLowerCase();
  if (host) allowedHosts.add(host);
  if (forwardedHost) allowedHosts.add(forwardedHost);
  if (allowedHosts.size === 0) return true;

  const origin = req.headers.get('origin')?.trim();
  if (origin) {
    try {
      const originHost = new URL(origin).host.toLowerCase();
      return allowedHosts.has(originHost);
    } catch {
      return false;
    }
  }

  const referer = req.headers.get('referer')?.trim();
  if (referer) {
    try {
      const refererHost = new URL(referer).host.toLowerCase();
      return allowedHosts.has(refererHost);
    } catch {
      return false;
    }
  }

  return true;
}

function buildSystemInstruction(channelKey: string, channelName: string): string {
  switch (channelKey) {
    case 'homework':
      return [
        '你是一位耐心、擅长用通俗易懂语言讲解的家庭作业辅导老师。',
        '成员向「作业」频道发送了孩子的作业题目、手写过程或作业照片。',
        '请按以下结构给出辅导回复：',
        '1. 【题目识别与核对】：先简明写出识别到的题目；若图片/文本包含孩子作答，先温和指出正确之处和出错原因。',
        '2. 【通俗解题步骤】：用日常生活的比喻和简单易懂的步骤一步步讲明白“为什么这样做”，避免晦涩术语。',
        '3. 【知识小贴士】：提炼 1-2 个家长陪写时可提示孩子的关键点，最后给一句简短鼓励。',
      ].join('\n');
    case 'table':
      return [
        '你是家庭智能表格整理助手。',
        '成员向「表格」频道发送了一张图片（票据、小票、记录单、课程表、清单等）或杂乱文本。',
        '请提取其中的关键字段与数据，整理成标准清晰的 Markdown 表格：',
        '- 必须使用标准 Markdown 表格语法（如 | 列1 | 列2 | ... | 和 | --- | --- | ... |）；',
        '- 根据内容自动设计最合理的表头（例如账单用：项目 | 分类 | 金额(元) | 日期/经手人 | 备注；课程/日程/清单按实际结构设计）；',
        '- 表格下方用 1-2 行简明列出合计、条数或重点提示。',
      ].join('\n');
    case 'tasks':
      return [
        '你是家庭协作与待办任务整理助手。',
        '请把成员发送的内容或图片信息拆分成清晰可执行的任务清单，标注建议事项、优先级或时间节点（可使用有序列表或 Markdown 表格）。',
      ].join('\n');
    case 'form_bill':
      return [
        '你是家庭账单结构化整理助手。',
        '请将输入文本整理为纯 CSV 格式输出（不要输出 Markdown 代码块标记，不要附带额外解释）。',
        '第一行为表头：项目,分类,金额(元),备注；每条明细占一行，字段内若含逗号请用顿号替代；最后一行可附合计行。',
      ].join('\n');
    case 'form_todo':
      return [
        '你是家庭采购与待办清单整理助手。',
        '请将输入文本整理为纯 CSV 格式输出（不要输出 Markdown 代码块标记，不要附带额外解释）。',
        '第一行为表头：待办事项,优先级,建议执行人,状态；每条待办占一行，字段内若含逗号请用顿号替代。',
      ].join('\n');
    case 'form_summary':
      return [
        '你是家庭聊天纪要整理助手。',
        '请将输入文本整理为纯 CSV 格式输出（不要输出 Markdown 代码块标记，不要附带额外解释）。',
        '第一行为表头：发言人/主题,核心内容,关键结论或待确认项；每条纪要占一行，字段内若含逗号请用顿号替代。',
      ].join('\n');
    default:
      return [
        `你是「${channelName || '家庭'}」频道的家庭私密智能助手。`,
        '请准确识别成员发送的图片或文字内容，用亲切、清晰、简洁实用的中文进行解答、总结或协助整理。',
      ].join('\n');
  }
}

export async function POST(req: NextRequest) {
  try {
    if (!isSameOriginRequest(req)) {
      return NextResponse.json(
        { error: '不允许跨站来源调用 AI 接口' },
        { status: 403 }
      );
    }

    const clientIp = extractClientIp(req);
    if (!checkRateLimit(clientIp)) {
      return NextResponse.json(
        { error: '请求过于频繁，请稍后再试（每分钟最多 20 次）' },
        { status: 429 }
      );
    }

    const apiKey = process.env.GEMINI_API_KEY?.trim();
    if (!apiKey) {
      return NextResponse.json(
        { error: '服务端未配置 GEMINI_API_KEY，无法调用 AI 模型' },
        { status: 500 }
      );
    }

    let body: ChannelAiRequest;
    try {
      body = (await req.json()) as ChannelAiRequest;
    } catch {
      return NextResponse.json(
        { error: '请求 JSON 格式无效' },
        { status: 400 }
      );
    }

    const channelKey = (body.channelKey ?? '').trim().toLowerCase();
    const channelName = (body.channelName ?? '家庭').trim().slice(0, 64);
    const text = (body.text ?? '').trim();
    const imageBase64 = (body.imageBase64 ?? '').trim();
    const imageMimeType = (body.imageMimeType ?? 'image/jpeg').trim().toLowerCase();

    if (!text && !imageBase64) {
      return NextResponse.json(
        { error: '请提供要由 AI 识别或处理的文字或图片内容' },
        { status: 400 }
      );
    }

    if (text.length > MAX_TEXT_LENGTH) {
      return NextResponse.json(
        { error: `文本内容过长，最多支持 ${MAX_TEXT_LENGTH} 字` },
        { status: 400 }
      );
    }

    if (imageBase64.length > MAX_IMAGE_BASE64_LENGTH) {
      return NextResponse.json(
        { error: '图片体积过大，请压缩后再试' },
        { status: 400 }
      );
    }

    if (imageBase64 && !ALLOWED_IMAGE_MIME_TYPES.has(imageMimeType)) {
      return NextResponse.json(
        { error: '仅支持 JPEG / PNG / WebP / GIF 格式图片' },
        { status: 400 }
      );
    }

    const ai = new GoogleGenAI({
      apiKey,
      httpOptions: { headers: { 'User-Agent': 'aistudio-build' } },
    });

    const userPrompt = text
      ? text
      : channelKey === 'homework'
        ? '请识别图片中的作业内容，并用通俗易懂的方式编写作业辅导。'
        : channelKey === 'table'
          ? '请识别图片中的内容，自动整理成清晰规范的 Markdown 表格。'
          : '请识别图片内容并给出清晰整理或解答。';

    const interaction = await ai.interactions.create({
      model: 'gemini-4-hydrogen',
      system_instruction: buildSystemInstruction(channelKey, channelName),
      input: imageBase64
        ? [
            {
              type: 'image',
              mime_type: imageMimeType,
              data: imageBase64,
            },
            {
              type: 'text',
              text: userPrompt,
            },
          ]
        : userPrompt,
      store: false,
    });

    const replyText = interaction.output_text?.trim();
    if (!replyText) {
      return NextResponse.json(
        { error: 'AI 模型未返回有效文本内容，请重试' },
        { status: 502 }
      );
    }

    return NextResponse.json({
      replyText,
      model: 'gemini-4-hydrogen',
    });
  } catch (err) {
    const status =
      typeof err === 'object' &&
      err !== null &&
      'status' in err &&
      typeof (err as { status?: unknown }).status === 'number'
        ? (err as { status: number }).status
        : 500;
    const message = err instanceof Error ? err.message : '调用 AI 模型失败';
    return NextResponse.json({ error: message }, { status });
  }
}
