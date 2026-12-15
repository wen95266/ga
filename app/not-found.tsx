import Link from 'next/link';

export default function NotFound() {
  return (
    <div className="min-h-screen bg-[#F5F6F4] flex items-center justify-center p-6">
      <div className="max-w-sm w-full bg-white rounded-[20px] border border-[#E1E5E0] p-6 text-center space-y-4">
        <div className="text-3xl font-mono font-bold text-[#0F6E63]">404</div>
        <h1 className="text-base font-bold text-[#111827]">页面不存在</h1>
        <p className="text-xs text-[#5D6660]">
          您访问的路径未找到，请返回 HearthChat Kotlin Studio 主工作台。
        </p>
        <Link
          href="/"
          className="inline-flex items-center justify-center px-4 h-10 rounded-xl bg-[#0F6E63] text-white text-xs font-semibold hover:bg-[#0C4A42] transition-colors"
        >
          返回工作台首页
        </Link>
      </div>
    </div>
  );
}
