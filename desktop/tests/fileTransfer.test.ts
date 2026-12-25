import { EventEmitter } from 'node:events';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { ChildProcess } from 'node:child_process';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { parseAndroidLsOutput, parseSha256SumOutput } from '../src/main/adbService';
import { DiagnosticsLogger } from '../src/main/diagnosticsLogger';
import {
  computeLocalFileSha256,
  FileTransferManager,
  parseAdbProgressPercent,
  SpawnFn,
} from '../src/main/fileTransferManager';
import { PhysicalDeviceRecord } from '../src/shared/contracts';
import { quoteAndroidShellArg, validateRemoteStoragePath } from '../src/shared/validation';

function makeDevice(): PhysicalDeviceRecord {
  return {
    deviceKey: 'TESTSERIALPHONE1',
    hardwareSerial: 'TESTSERIALPHONE1',
    displayName: 'Samsung SM-M076B',
    manufacturer: 'Samsung',
    model: 'SM-M076B',
    androidVersion: 'Android 16 (API 36)',
    sdkInt: 36,
    displayResolution: '720x1600',
    primaryAdbSerial: 'TESTSERIALPHONE1',
    primaryState: 'device',
    transports: [
      {
        adbSerial: 'TESTSERIALPHONE1',
        transportKind: 'usb',
        state: 'device',
        transportId: '1',
        usbPortInfo: '1-1',
        wirelessEndpoint: null,
      },
    ],
    duplicateTransportsDetected: false,
    lastWirelessEndpoint: null,
    needsAuthorization: false,
    isOffline: false,
    actionableHint: null,
  };
}

class FakeChild extends EventEmitter {
  stdout = new EventEmitter();
  stderr = new EventEmitter();
  exitCode: number | null = null;
  killed = false;
  kill = vi.fn(() => {
    this.killed = true;
    this.exitCode = 143;
    this.emit('exit', 143);
    return true;
  });
}

describe('D2 file browser & validation helpers', () => {
  it('restricts remote paths to /sdcard and safely single-quotes shell args', () => {
    expect(validateRemoteStoragePath('/sdcard/Download/')).toBe('/sdcard/Download');
    expect(validateRemoteStoragePath('/storage/emulated/0/Docs/a b.txt')).toBe(
      '/storage/emulated/0/Docs/a b.txt',
    );
    expect(() => validateRemoteStoragePath('/sdcard/../etc/passwd')).toThrow();
    expect(() => validateRemoteStoragePath('/data/local/tmp')).toThrow();
    expect(() => validateRemoteStoragePath('/sdcard/foo\nrm -rf /')).toThrow();
    expect(quoteAndroidShellArg("My 'Test'; $(id).txt")).toBe("'My '\\''Test'\\''; $(id).txt'");
  });

  it('parses toybox ls -lA output with spaces, directories, and symlinks', () => {
    const sample = [
      'total 12',
      'drwxrwx--- 2 u0_a1 media_rw 3452 2026-12-07 10:15 .',
      'drwxrwx--- 4 root everybody 3452 2026-12-07 10:00 ..',
      '-rw-rw---- 1 u0_a1 media_rw 2048 2026-12-07 10:12 My Report (Final).pdf',
      'drwxrwx--- 2 u0_a1 media_rw 3452 2026-12-07 09:30 Pictures',
      'lrwxrwxrwx 1 u0_a1 media_rw 14 2026-12-07 09:00 latest.bin -> /sdcard/a.bin',
    ].join('\n');

    const entries = parseAndroidLsOutput(sample, '/sdcard/Download');
    expect(entries.map((e) => [e.name, e.isDirectory, e.sizeBytes])).toEqual([
      ['Pictures', true, null],
      ['latest.bin', false, 14],
      ['My Report (Final).pdf', false, 2048],
    ]);
    expect(
      parseSha256SumOutput(
        'e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855  /sdcard/empty.txt',
      ),
    ).toBe('e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855');
    expect(parseAdbProgressPercent('[ 47%] /sdcard/test.bin')).toBe(47);
  });
});

describe('D2 FileTransferManager integrity, conflict, and cancellation', () => {
  const tempDirs: string[] = [];

  afterEach(() => {
    while (tempDirs.length > 0) {
      const dir = tempDirs.pop();
      if (dir) fs.rmSync(dir, { recursive: true, force: true });
    }
  });

  function mkTempDir(): string {
    const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'tb-d2-test-'));
    tempDirs.push(dir);
    return dir;
  }

  it('uploads with progress updates and fails closed on SHA-256 mismatch', async () => {
    const dir = mkTempDir();
    const src = path.join(dir, 'hello.txt');
    fs.writeFileSync(src, 'touchbridge-d2-payload');
    const trueSha = await computeLocalFileSha256(src);

    let mode: 'match' | 'mismatch' = 'match';
    const spawnFn: SpawnFn = () => {
      const child = new FakeChild();
      queueMicrotask(() => {
        child.stdout.emit('data', Buffer.from('[ 55%] /sdcard/Download/hello.txt\n'));
        child.exitCode = 0;
        child.emit('exit', 0);
      });
      return child as unknown as ChildProcess;
    };

    const manager = new FileTransferManager(
      new DiagnosticsLogger(),
      {
        onStateChanged: () => undefined,
        resolveAdbBinary: async () => '/usr/bin/adb',
        statRemotePath: async () => ({ exists: false, isDirectory: false, sizeBytes: null }),
        computeRemoteSha256: async () =>
          mode === 'match' ? trueSha : '0'.repeat(64),
        deleteRemoteFile: vi.fn(async () => undefined),
      },
      spawnFn,
    );

    const [okJob] = manager.enqueueUpload(makeDevice(), [src], '/sdcard/Download', 'overwrite');
    await vi.waitFor(() => {
      const cur = manager.listJobs().find((j) => j.jobId === okJob.jobId);
      expect(cur?.state).toBe('completed');
    });
    const completed = manager.listJobs().find((j) => j.jobId === okJob.jobId)!;
    expect(completed.sha256Verified).toBe(true);
    expect(completed.progressPercent).toBe(100);

    mode = 'mismatch';
    const [badJob] = manager.enqueueUpload(makeDevice(), [src], '/sdcard/Download', 'overwrite');
    await vi.waitFor(() => {
      const cur = manager.listJobs().find((j) => j.jobId === badJob.jobId);
      expect(cur?.state).toBe('failed');
    });
    const failed = manager.listJobs().find((j) => j.jobId === badJob.jobId)!;
    expect(failed.sha256Verified).toBe(false);
    expect(failed.errorMessage).toContain('SHA-256 verification failed');
  });

  it('handles download conflicts (ask -> rename) and atomic download verification', async () => {
    const dir = mkTempDir();
    const existing = path.join(dir, 'sample.txt');
    fs.writeFileSync(existing, 'existing-content');

    const pulledBytes = Buffer.from('remote-downloaded-content');
    const trueRemoteSha = await (async () => {
      const tmp = path.join(dir, '.hashcheck');
      fs.writeFileSync(tmp, pulledBytes);
      const h = await computeLocalFileSha256(tmp);
      fs.rmSync(tmp);
      return h;
    })();

    const spawnFn: SpawnFn = (_cmd, args) => {
      const child = new FakeChild();
      const destTemp = args[5];
      queueMicrotask(() => {
        fs.writeFileSync(destTemp, pulledBytes);
        child.exitCode = 0;
        child.emit('exit', 0);
      });
      return child as unknown as ChildProcess;
    };

    const manager = new FileTransferManager(
      new DiagnosticsLogger(),
      {
        onStateChanged: () => undefined,
        resolveAdbBinary: async () => '/usr/bin/adb',
        statRemotePath: async () => ({
          exists: true,
          isDirectory: false,
          sizeBytes: pulledBytes.length,
        }),
        computeRemoteSha256: async () => trueRemoteSha,
        deleteRemoteFile: vi.fn(async () => undefined),
      },
      spawnFn,
    );

    const [job] = manager.enqueueDownload(
      makeDevice(),
      ['/sdcard/Download/sample.txt'],
      dir,
      'ask',
    );

    await vi.waitFor(() => {
      expect(manager.listJobs().find((j) => j.jobId === job.jobId)?.state).toBe('conflict_pending');
    });

    await manager.resolveConflict(job.jobId, 'rename');
    await vi.waitFor(() => {
      expect(manager.listJobs().find((j) => j.jobId === job.jobId)?.state).toBe('completed');
    });

    const renamedFile = path.join(dir, 'sample (1).txt');
    expect(fs.readFileSync(existing, 'utf8')).toBe('existing-content');
    expect(fs.readFileSync(renamedFile, 'utf8')).toBe('remote-downloaded-content');
  });

  it('cancels active upload and deletes partial remote artifact', async () => {
    const dir = mkTempDir();
    const src = path.join(dir, 'large.bin');
    fs.writeFileSync(src, Buffer.alloc(1024, 7));

    let spawnedChild: FakeChild | null = null;
    const spawnFn: SpawnFn = () => {
      spawnedChild = new FakeChild();
      return spawnedChild as unknown as ChildProcess;
    };
    const deleteRemoteFile = vi.fn(async () => undefined);

    const manager = new FileTransferManager(
      new DiagnosticsLogger(),
      {
        onStateChanged: () => undefined,
        resolveAdbBinary: async () => '/usr/bin/adb',
        statRemotePath: async () => ({ exists: false, isDirectory: false, sizeBytes: null }),
        computeRemoteSha256: async () => 'a'.repeat(64),
        deleteRemoteFile,
      },
      spawnFn,
    );

    const [job] = manager.enqueueUpload(makeDevice(), [src], '/sdcard/Download', 'overwrite');
    await vi.waitFor(() => {
      expect(manager.listJobs().find((j) => j.jobId === job.jobId)?.state).toBe('transferring');
    });

    await manager.cancelJob(job.jobId);
    await vi.waitFor(() => {
      expect(manager.listJobs().find((j) => j.jobId === job.jobId)?.state).toBe('cancelled');
    });
    expect(deleteRemoteFile).toHaveBeenCalledWith(
      '/usr/bin/adb',
      'TESTSERIALPHONE1',
      '/sdcard/Download/large.bin',
    );
  });
});
