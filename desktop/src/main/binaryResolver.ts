import { execFile } from 'node:child_process';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { promisify } from 'node:util';
import { BinaryStatus, DependencyCheckResult, DesktopSettings } from '../shared/contracts';

const execFileAsync = promisify(execFile);

function isExecutableFile(candidate: string): boolean {
  try {
    const st = fs.statSync(candidate);
    if (!st.isFile()) return false;
    fs.accessSync(candidate, fs.constants.X_OK);
    return true;
  } catch {
    return false;
  }
}

export function getCandidateBinaryPaths(binary: 'adb' | 'scrcpy', customPath: string): Array<{
  path: string;
  source: BinaryStatus['source'];
}> {
  const results: Array<{ path: string; source: BinaryStatus['source'] }> = [];
  const seen = new Set<string>();
  const add = (p: string, source: BinaryStatus['source']) => {
    const trimmed = p.trim();
    if (!trimmed || seen.has(trimmed)) return;
    seen.add(trimmed);
    results.push({ path: trimmed, source });
  };

  if (customPath.trim()) {
    add(customPath.trim(), 'custom');
  }

  const envPath = process.env.PATH ?? '';
  for (const dir of envPath.split(path.delimiter)) {
    if (dir.trim()) {
      add(path.join(dir.trim(), binary), 'path');
    }
  }

  const home = os.homedir();
  const standardDirs =
    binary === 'adb'
      ? [
          path.join(home, 'Library/Android/sdk/platform-tools'),
          path.join(home, 'Android/Sdk/platform-tools'),
          process.env.ANDROID_HOME ? path.join(process.env.ANDROID_HOME, 'platform-tools') : '',
          process.env.ANDROID_SDK_ROOT ? path.join(process.env.ANDROID_SDK_ROOT, 'platform-tools') : '',
          '/opt/homebrew/bin',
          '/opt/homebrew/share/android-commandlinetools/platform-tools',
          '/usr/local/bin',
          '/opt/local/bin',
        ]
      : [
          '/opt/homebrew/bin',
          '/usr/local/bin',
          '/opt/local/bin',
        ];

  for (const dir of standardDirs) {
    if (dir) {
      add(path.join(dir, binary), 'standard');
    }
  }

  return results;
}

export async function probeBinary(
  binary: 'adb' | 'scrcpy',
  customPath: string,
): Promise<BinaryStatus> {
  const candidates = getCandidateBinaryPaths(binary, customPath);

  if (customPath.trim() && !isExecutableFile(customPath.trim())) {
    return {
      name: binary,
      found: false,
      resolvedPath: null,
      version: null,
      source: 'custom',
      error: `Custom ${binary} path is missing or not executable: ${customPath.trim()}`,
    };
  }

  for (const cand of candidates) {
    if (!isExecutableFile(cand.path)) continue;
    try {
      const args = binary === 'adb' ? ['version'] : ['--version'];
      const { stdout, stderr } = await execFileAsync(cand.path, args, { timeout: 4000 });
      const combined = `${stdout}\n${stderr}`.trim();
      const firstLine =
        combined
          .split(/\r?\n/)
          .map((l) => l.trim())
          .find((l) => l.length > 0) ?? `${binary} detected`;
      return {
        name: binary,
        found: true,
        resolvedPath: cand.path,
        version: firstLine,
        source: cand.source,
        error: null,
      };
    } catch (err) {
      return {
        name: binary,
        found: false,
        resolvedPath: cand.path,
        version: null,
        source: cand.source,
        error: err instanceof Error ? err.message : `Failed to execute ${binary}`,
      };
    }
  }

  const installHint =
    binary === 'adb'
      ? 'Install Android Platform Tools (`brew install android-platform-tools` or Android Studio SDK).'
      : 'Install scrcpy locally (`brew install scrcpy`).';
  return {
    name: binary,
    found: false,
    resolvedPath: null,
    version: null,
    source: 'missing',
    error: `${binary} binary not found on PATH or standard macOS locations. ${installHint}`,
  };
}

export async function checkDesktopDependencies(
  settings: DesktopSettings,
): Promise<DependencyCheckResult> {
  const [adb, scrcpy] = await Promise.all([
    probeBinary('adb', settings.customAdbPath),
    probeBinary('scrcpy', settings.customScrcpyPath),
  ]);
  return {
    adb,
    scrcpy,
    ready: adb.found && scrcpy.found,
    platform: process.platform,
    arch: process.arch,
    osRelease: os.release(),
  };
}
