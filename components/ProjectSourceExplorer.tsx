'use client';

import { useEffect, useMemo, useState } from 'react';
import {
  Check,
  Copy,
  Download,
  FileCode2,
  FolderGit2,
  RefreshCw,
  Search,
} from 'lucide-react';

interface ProjectFileEntry {
  path: string;
  module: 'root' | 'shared' | 'member-core' | 'admin-app' | 'workflow';
  size: number;
  lines: number;
  content: string;
}

interface ProjectFilesPayload {
  projectName: string;
  fileCount: number;
  files: ProjectFileEntry[];
}

type ModuleFilter = 'all' | 'shared' | 'member-core' | 'admin-app' | 'infra';

const MODULE_LABELS: Record<ProjectFileEntry['module'], string> = {
  shared: ':shared',
  'member-core': ':member-core',
  'admin-app': ':admin-app',
  workflow: 'CI / 构建脚本',
  root: 'Gradle / 文档',
};

function formatBytes(bytes: number): string {
  if (bytes < 1024) return `${bytes} B`;
  return `${(bytes / 1024).toFixed(1)} KB`;
}

export default function ProjectSourceExplorer() {
  const [data, setData] = useState<ProjectFilesPayload | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [moduleFilter, setModuleFilter] = useState<ModuleFilter>('all');
  const [query, setQuery] = useState('');
  const [selectedPath, setSelectedPath] = useState<string>('');
  const [copiedPath, setCopiedPath] = useState<string | null>(null);
  const [reloadKey, setReloadKey] = useState(0);

  useEffect(() => {
    const controller = new AbortController();

    fetch('/api/project-files', { signal: controller.signal })
      .then(async (res) => {
        if (!res.ok) {
          const payload = (await res.json().catch(() => ({}))) as { error?: string };
          throw new Error(payload.error || `请求失败 (${res.status})`);
        }
        return (await res.json()) as ProjectFilesPayload;
      })
      .then((payload) => {
        setData(payload);
        setSelectedPath((prev) => {
          if (prev && payload.files.some((f) => f.path === prev)) return prev;
          return (
            payload.files.find((f) => f.path === 'README.md')?.path ??
            payload.files[0]?.path ??
            ''
          );
        });
        setError(null);
        setLoading(false);
      })
      .catch((err: unknown) => {
        if (err instanceof DOMException && err.name === 'AbortError') return;
        setError(err instanceof Error ? err.message : '加载工程文件失败');
        setLoading(false);
      });

    return () => controller.abort();
  }, [reloadKey]);

  const handleRefresh = () => {
    setLoading(true);
    setError(null);
    setReloadKey((k) => k + 1);
  };

  const moduleCounts = useMemo(() => {
    const files = data?.files ?? [];
    return {
      all: files.length,
      shared: files.filter((f) => f.module === 'shared').length,
      'member-core': files.filter((f) => f.module === 'member-core').length,
      'admin-app': files.filter((f) => f.module === 'admin-app').length,
      infra: files.filter((f) => f.module === 'workflow' || f.module === 'root').length,
    };
  }, [data]);

  const filteredFiles = useMemo(() => {
    const files = data?.files ?? [];
    const normalizedQuery = query.trim().toLowerCase();
    return files.filter((file) => {
      const matchesModule =
        moduleFilter === 'all'
          ? true
          : moduleFilter === 'infra'
          ? file.module === 'workflow' || file.module === 'root'
          : file.module === moduleFilter;
      if (!matchesModule) return false;
      if (!normalizedQuery) return true;
      return file.path.toLowerCase().includes(normalizedQuery);
    });
  }, [data, moduleFilter, query]);

  const activeFile = useMemo(() => {
    return (
      filteredFiles.find((f) => f.path === selectedPath) ??
      filteredFiles[0] ??
      data?.files.find((f) => f.path === selectedPath) ??
      null
    );
  }, [data, filteredFiles, selectedPath]);

  const totalLines = useMemo(() => {
    return (data?.files ?? []).reduce((sum, f) => sum + f.lines, 0);
  }, [data]);

  const handleCopyFile = async (file: ProjectFileEntry) => {
    try {
      await navigator.clipboard.writeText(file.content);
      setCopiedPath(file.path);
      setTimeout(() => {
        setCopiedPath((prev) => (prev === file.path ? null : prev));
      }, 1600);
    } catch {
      // Ignore clipboard permission denial in restricted contexts
    }
  };

  return (
    <div className="max-w-6xl mx-auto px-4 py-4 md:py-6 space-y-4">
      <div className="bg-white border border-slate-200 rounded-2xl p-5 flex flex-col sm:flex-row sm:items-center sm:justify-between gap-4">
        <div className="space-y-1 min-w-0">
          <div className="flex items-center gap-2 text-base font-bold text-slate-900">
            <FolderGit2 className="w-5 h-5 text-slate-700 shrink-0" />
            <span>HearthChat Kotlin 单端一体化源码</span>
          </div>
          <p className="text-xs text-slate-500 tabular-nums">
            {data
              ? `${data.fileCount} 个源文件 · ${totalLines.toLocaleString()} 行代码 · 包含 :shared / :member-core / :admin-app 与 tsnet/cloudflared 交叉编译脚本`
              : '正在读取 kotlin-family-chat 工程文件索引...'}
          </p>
        </div>

        <div className="flex items-center gap-2 shrink-0">
          <button
            type="button"
            onClick={handleRefresh}
            className="h-10 px-3 rounded-xl border border-slate-200 bg-white hover:bg-slate-50 text-slate-700 text-xs font-medium inline-flex items-center gap-1.5 whitespace-nowrap shrink-0 transition-colors"
          >
            <RefreshCw className={`w-3.5 h-3.5 ${loading ? 'animate-spin' : ''}`} />
            刷新文件
          </button>
          <a
            href="/api/download-project"
            download="hearthchat-kotlin-unified.zip"
            className="h-10 px-4 rounded-xl bg-slate-900 hover:bg-slate-800 text-white text-xs font-medium inline-flex items-center gap-2 whitespace-nowrap shrink-0 transition-colors"
          >
            <Download className="w-4 h-4" />
            下载工程 ZIP
          </a>
        </div>
      </div>

      {error ? (
        <div className="bg-white border border-red-200 rounded-2xl p-6 text-center space-y-3">
          <p className="text-sm text-red-700">{error}</p>
          <button
            type="button"
            onClick={handleRefresh}
            className="px-4 py-2 rounded-xl bg-slate-900 text-white text-xs font-medium"
          >
            重新加载
          </button>
        </div>
      ) : (
        <div className="bg-white border border-slate-200 rounded-2xl overflow-hidden grid grid-cols-1 lg:grid-cols-12 min-h-[600px]">
          <aside className="lg:col-span-4 border-b lg:border-b-0 lg:border-r border-slate-200 bg-slate-50/60 flex flex-col">
            <div className="p-3 bg-white border-b border-slate-200 space-y-2.5">
              <div className="relative">
                <Search className="w-4 h-4 text-slate-400 absolute left-3 top-1/2 -translate-y-1/2 pointer-events-none" />
                <input
                  type="text"
                  value={query}
                  onChange={(e) => setQuery(e.target.value)}
                  placeholder="按文件路径或文件名筛选..."
                  className="w-full pl-9 pr-3 py-2 text-xs bg-slate-50 border border-slate-200 rounded-xl focus:outline-none focus:ring-2 focus:ring-slate-400 font-mono"
                />
              </div>

              <div className="flex flex-wrap gap-1">
                {(
                  [
                    { key: 'all', label: `全部 (${moduleCounts.all})` },
                    { key: 'shared', label: `:shared (${moduleCounts.shared})` },
                    { key: 'member-core', label: `:member-core (${moduleCounts['member-core']})` },
                    { key: 'admin-app', label: `:admin-app (${moduleCounts['admin-app']})` },
                    { key: 'infra', label: `CI/脚本 (${moduleCounts.infra})` },
                  ] as const
                ).map((tab) => (
                  <button
                    key={tab.key}
                    type="button"
                    onClick={() => setModuleFilter(tab.key)}
                    className={`px-2.5 py-1 rounded-lg text-[11px] font-medium tabular-nums whitespace-nowrap transition-colors ${
                      moduleFilter === tab.key
                        ? 'bg-slate-900 text-white'
                        : 'bg-slate-100 text-slate-600 hover:text-slate-900'
                    }`}
                  >
                    {tab.label}
                  </button>
                ))}
              </div>
            </div>

            <div className="flex-1 overflow-y-auto max-h-[540px] divide-y divide-slate-100">
              {loading && !data ? (
                <div className="p-6 text-xs text-slate-500 text-center">正在加载工程文件...</div>
              ) : filteredFiles.length === 0 ? (
                <div className="p-6 text-xs text-slate-500 text-center">
                  未找到匹配的源文件
                </div>
              ) : (
                filteredFiles.map((file) => {
                  const isSelected = activeFile?.path === file.path;
                  const fileName = file.path.split('/').pop() ?? file.path;
                  return (
                    <button
                      key={file.path}
                      type="button"
                      onClick={() => setSelectedPath(file.path)}
                      className={`w-full text-left px-3.5 py-2.5 transition-colors ${
                        isSelected
                          ? 'bg-sky-50 border-r-2 border-sky-600'
                          : 'hover:bg-white'
                      }`}
                    >
                      <div className="flex items-center justify-between gap-2">
                        <span
                          className={`text-xs font-mono font-medium truncate ${
                            isSelected ? 'text-sky-900' : 'text-slate-800'
                          }`}
                        >
                          {fileName}
                        </span>
                        <span className="text-[11px] font-mono tabular-nums text-slate-400 shrink-0">
                          {file.lines} 行
                        </span>
                      </div>
                      <div className="text-[11px] font-mono text-slate-500 truncate mt-0.5">
                        {MODULE_LABELS[file.module]} · {file.path}
                      </div>
                    </button>
                  );
                })
              )}
            </div>
          </aside>

          <section className="lg:col-span-8 flex flex-col min-w-0 bg-white">
            {activeFile ? (
              <>
                <div className="px-4 py-3 border-b border-slate-200 flex items-center justify-between gap-3 bg-white">
                  <div className="min-w-0">
                    <div className="flex items-center gap-2 text-xs font-mono font-semibold text-slate-900 truncate">
                      <FileCode2 className="w-4 h-4 text-slate-500 shrink-0" />
                      <span className="truncate">{activeFile.path}</span>
                    </div>
                    <div className="text-[11px] text-slate-500 tabular-nums mt-0.5">
                      {MODULE_LABELS[activeFile.module]} · {activeFile.lines} 行 ·{' '}
                      {formatBytes(activeFile.size)}
                    </div>
                  </div>
                  <button
                    type="button"
                    onClick={() => void handleCopyFile(activeFile)}
                    className="h-9 px-3 rounded-lg border border-slate-200 bg-white hover:bg-slate-50 text-xs font-medium text-slate-700 inline-flex items-center gap-1.5 whitespace-nowrap shrink-0 transition-colors"
                  >
                    {copiedPath === activeFile.path ? (
                      <>
                        <Check className="w-3.5 h-3.5 text-teal-600" />
                        已复制
                      </>
                    ) : (
                      <>
                        <Copy className="w-3.5 h-3.5" />
                        复制源码
                      </>
                    )}
                  </button>
                </div>

                <div className="flex-1 overflow-auto max-h-[590px] bg-slate-950 text-slate-100 p-4 font-mono text-xs leading-relaxed">
                  <table className="w-full border-collapse">
                    <tbody>
                      {activeFile.content.split('\n').map((line, index) => (
                        <tr key={`${activeFile.path}-${index}`} className="hover:bg-slate-900/70">
                          <td className="select-none pr-4 text-right text-slate-600 tabular-nums align-top w-10">
                            {index + 1}
                          </td>
                          <td className="whitespace-pre text-slate-100">{line || ' '}</td>
                        </tr>
                      ))}
                    </tbody>
                  </table>
                </div>
              </>
            ) : (
              <div className="flex-1 flex items-center justify-center p-8 text-xs text-slate-500">
                请从左侧选择一个 Kotlin 或配置文件查看源码
              </div>
            )}
          </section>
        </div>
      )}
    </div>
  );
}
