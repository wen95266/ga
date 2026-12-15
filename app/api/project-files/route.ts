import { promises as fs } from 'node:fs';
import path from 'node:path';
import { NextResponse } from 'next/server';

export interface ProjectFileEntry {
  path: string;
  module: 'root' | 'shared' | 'member-core' | 'admin-app' | 'workflow';
  size: number;
  lines: number;
  content: string;
}

const KOTLIN_ROOT = path.join(process.cwd(), 'kotlin-family-chat');
const IGNORED_DIRS = new Set([
  'build',
  '.gradle',
  '.git',
  '.idea',
  '.cxx',
  'dist-client',
  'dist-server',
  'dist-member',
  'dist-admin',
  'release-assets',
]);
const BINARY_EXTENSIONS = new Set([
  '.jar',
  '.so',
  '.png',
  '.jpg',
  '.jpeg',
  '.webp',
  '.apk',
  '.aab',
  '.keystore',
  '.jks',
  '.bin',
  '.task',
  '.tflite',
  '.zip',
]);

async function isInsideRoot(realRoot: string, candidatePath: string): Promise<string | null> {
  const realCandidate = await fs.realpath(candidatePath).catch(() => null);
  if (!realCandidate) return null;
  if (realCandidate !== realRoot && !realCandidate.startsWith(realRoot + path.sep)) {
    return null;
  }
  return realCandidate;
}

async function walkFiles(dir: string, realRoot: string): Promise<string[]> {
  const entries = await fs.readdir(dir, { withFileTypes: true });
  const results: string[] = [];
  for (const entry of entries) {
    if (entry.name === 'local.properties' || entry.isSymbolicLink()) continue;
    const fullPath = path.join(dir, entry.name);
    const realCandidate = await isInsideRoot(realRoot, fullPath);
    if (!realCandidate) continue;

    if (entry.isDirectory()) {
      if (IGNORED_DIRS.has(entry.name)) continue;
      results.push(...(await walkFiles(realCandidate, realRoot)));
    } else if (entry.isFile()) {
      const ext = path.extname(entry.name).toLowerCase();
      if (BINARY_EXTENSIONS.has(ext)) continue;
      results.push(path.relative(realRoot, realCandidate).replace(/\\/g, '/'));
    }
  }
  return results;
}

function classifyModule(relPath: string): ProjectFileEntry['module'] {
  if (relPath.startsWith('.github/') || relPath.startsWith('scripts/')) return 'workflow';
  if (relPath.startsWith('shared/')) return 'shared';
  if (relPath.startsWith('member-core/')) return 'member-core';
  if (relPath.startsWith('admin-app/')) return 'admin-app';
  return 'root';
}

export async function GET() {
  try {
    const realRoot = await fs.realpath(KOTLIN_ROOT).catch(() => null);
    if (!realRoot) {
      return NextResponse.json({ error: '未找到 Kotlin 工程目录' }, { status: 404 });
    }

    const relPaths = await walkFiles(realRoot, realRoot);
    relPaths.sort((a, b) => a.localeCompare(b));

    const maybeFiles = await Promise.all(
      relPaths.map(async (relPath): Promise<ProjectFileEntry | null> => {
        const fullPath = path.resolve(realRoot, relPath);
        const verifiedPath = await isInsideRoot(realRoot, fullPath);
        if (!verifiedPath) return null;
        const stat = await fs.lstat(verifiedPath);
        if (!stat.isFile() || stat.isSymbolicLink()) return null;
        const buf = await fs.readFile(verifiedPath);
        if (buf.includes(0)) return null;
        const content = buf.toString('utf-8');
        return {
          path: relPath,
          module: classifyModule(relPath),
          size: buf.byteLength,
          lines: content.split('\n').length,
          content,
        };
      })
    );
    const files = maybeFiles.filter((f): f is ProjectFileEntry => f !== null);

    return NextResponse.json({
      projectName: 'HearthChat',
      fileCount: files.length,
      files,
    });
  } catch (error) {
    return NextResponse.json(
      { error: error instanceof Error ? error.message : '读取 Kotlin 工程文件失败' },
      { status: 500 }
    );
  }
}
