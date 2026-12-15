import type { Metadata } from 'next';
import { DM_Sans, JetBrains_Mono, Plus_Jakarta_Sans } from 'next/font/google';
import './globals.css';

const plusJakartaSans = Plus_Jakarta_Sans({
  subsets: ['latin'],
  variable: '--font-plus-jakarta',
  display: 'swap',
});

const dmSans = DM_Sans({
  subsets: ['latin'],
  variable: '--font-dm-sans',
  display: 'swap',
});

const jetbrainsMono = JetBrains_Mono({
  subsets: ['latin'],
  variable: '--font-jetbrains-mono',
  display: 'swap',
});

export const metadata: Metadata = {
  title: '家庭聊天 · HearthChat Studio',
  description:
    'HearthChat 单端一体化 Kotlin 工程：直接进入聊天、视频通话与个人 AI 工坊，支持在设置中输入一次性授权码加入家庭 tsnet 网络，或输入口令码进入「授权自建网络」管理主备节点与 16 位 iPhone Safari 口令',
  openGraph: {
    title: '家庭聊天 · HearthChat Studio',
    description:
      'HearthChat 统一单端架构：直接进入使用，设置内支持加入家庭 tsnet 网络与口令码解锁自建主节点管理、主备协同及 16 位 iPhone Safari 网页口令',
    type: 'website',
  },
  twitter: {
    card: 'summary_large_image',
    title: '家庭聊天 · HearthChat Studio',
    description:
      'HearthChat 单端一体化家庭私密聊天：tsnet 组网、多人视频通话、主备域名自动兜底与设置内授权自建网络',
  },
};

export default function RootLayout({ children }: { children: React.ReactNode }) {
  return (
    <html
      lang="zh-CN"
      className={`${plusJakartaSans.variable} ${dmSans.variable} ${jetbrainsMono.variable}`}
    >
      <body suppressHydrationWarning>{children}</body>
    </html>
  );
}
