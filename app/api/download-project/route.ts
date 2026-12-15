import { promises as fs } from 'node:fs';
import path from 'node:path';
import JSZip from 'jszip';
import { NextResponse } from 'next/server';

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

async function isInsideRoot(realRoot: string, candidatePath: string): Promise<string | null> {
  const realCandidate = await fs.realpath(candidatePath).catch(() => null);
  if (!realCandidate) return null;
  if (realCandidate !== realRoot && !realCandidate.startsWith(realRoot + path.sep)) {
    return null;
  }
  return realCandidate;
}

async function addDirectoryToZip(zip: JSZip, currentDir: string, realRoot: string) {
  const entries = await fs.readdir(currentDir, { withFileTypes: true });
  for (const entry of entries) {
    if (entry.name === 'local.properties' || entry.isSymbolicLink()) continue;
    const fullPath = path.join(currentDir, entry.name);
    const realCandidate = await isInsideRoot(realRoot, fullPath);
    if (!realCandidate) continue;

    const relPath = path.relative(realRoot, realCandidate).replace(/\\/g, '/');
    if (entry.isDirectory()) {
      if (IGNORED_DIRS.has(entry.name)) continue;
      await addDirectoryToZip(zip, realCandidate, realRoot);
    } else if (entry.isFile()) {
      const stat = await fs.lstat(realCandidate);
      if (!stat.isFile() || stat.isSymbolicLink()) continue;
      const content = await fs.readFile(realCandidate);
      zip.file(relPath, content);
    }
  }
}

export async function GET() {
  try {
    const realRoot = await fs.realpath(KOTLIN_ROOT).catch(() => null);
    if (!realRoot) {
      return NextResponse.json({ error: '未找到 Kotlin 工程目录' }, { status: 404 });
    }

    const zip = new JSZip();
    await addDirectoryToZip(zip, realRoot, realRoot);
    const buffer = await zip.generateAsync({
      type: 'nodebuffer',
      compression: 'DEFLATE',
      compressionOptions: { level: 9 },
    });

    return new NextResponse(new Uint8Array(buffer), {
      status: 200,
      headers: {
        'Content-Type': 'application/zip',
        'Content-Disposition': 'attachment; filename="hearthchat-kotlin-unified.zip"',
        'Cache-Control': 'no-store',
      },
    });
  } catch (error) {
    return NextResponse.json(
      { error: error instanceof Error ? error.message : '打包工程 ZIP 失败' },
      { status: 500 }
    );
  }
}
