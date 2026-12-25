import { ChildProcess, spawn, SpawnOptions } from 'node:child_process';
import crypto from 'node:crypto';
import fs from 'node:fs';
import path from 'node:path';
import {
  PhysicalDeviceRecord,
  TransferConflictPolicy,
  TransferConflictResolution,
  TransferDirection,
  TransferJobRecord,
  TransportKind,
} from '../shared/contracts';
import {
  validateLocalPathString,
  validateRemoteStoragePath,
} from '../shared/validation';
import { DiagnosticsLogger } from './diagnosticsLogger';

export type SpawnFn = (command: string, args: string[], options: SpawnOptions) => ChildProcess;

export interface FileTransferHooks {
  onStateChanged: () => void;
  resolveAdbBinary: () => Promise<string | null>;
  statRemotePath: (
    adbPath: string,
    adbSerial: string,
    remotePath: string,
  ) => Promise<{ exists: boolean; isDirectory: boolean; sizeBytes: number | null }>;
  computeRemoteSha256: (
    adbPath: string,
    adbSerial: string,
    remotePath: string,
  ) => Promise<string>;
  deleteRemoteFile: (
    adbPath: string,
    adbSerial: string,
    remotePath: string,
  ) => Promise<void>;
}

interface ManagedTransferJob extends TransferJobRecord {
  resolvedAdbPath: string | null;
  tempLocalPath: string | null;
  activeProcess: ChildProcess | null;
  cancelRequested: boolean;
}

const MAX_TRANSFER_HISTORY = 80;

export function parseAdbProgressPercent(chunk: string): number | null {
  const matches = [...chunk.matchAll(/\[\s*(\d{1,3})%\]/g)];
  if (matches.length === 0) return null;
  const last = Number(matches[matches.length - 1][1]);
  if (!Number.isFinite(last)) return null;
  return Math.max(0, Math.min(100, last));
}

export async function computeLocalFileSha256(filePath: string): Promise<string> {
  return new Promise((resolve, reject) => {
    const hash = crypto.createHash('sha256');
    const stream = fs.createReadStream(filePath);
    stream.on('data', (chunk) => hash.update(chunk));
    stream.on('error', reject);
    stream.on('end', () => resolve(hash.digest('hex').toLowerCase()));
  });
}

export function splitStemExt(fileName: string): { stem: string; ext: string } {
  const ext = path.posix.extname(fileName);
  const stem = ext ? fileName.slice(0, -ext.length) : fileName;
  return { stem, ext };
}

export function buildRenamedCandidate(fileName: string, counter: number): string {
  const { stem, ext } = splitStemExt(fileName);
  return `${stem} (${counter})${ext}`;
}

export class FileTransferManager {
  private readonly jobs: ManagedTransferJob[] = [];
  private readonly spawnFn: SpawnFn;
  private jobSeq = 0;
  private queueRunning = false;

  constructor(
    private readonly logger: DiagnosticsLogger,
    private readonly hooks: FileTransferHooks,
    spawnFn: SpawnFn = spawn,
  ) {
    this.spawnFn = spawnFn;
  }

  listJobs(): TransferJobRecord[] {
    return this.jobs.map((job) => ({
      jobId: job.jobId,
      deviceKey: job.deviceKey,
      adbSerial: job.adbSerial,
      transportKind: job.transportKind,
      deviceName: job.deviceName,
      direction: job.direction,
      localPath: job.localPath,
      remotePath: job.remotePath,
      fileName: job.fileName,
      bytesTransferred: job.bytesTransferred,
      totalBytes: job.totalBytes,
      progressPercent: job.progressPercent,
      localSha256: job.localSha256,
      remoteSha256: job.remoteSha256,
      sha256Verified: job.sha256Verified,
      state: job.state,
      conflictPolicy: job.conflictPolicy,
      conflictReason: job.conflictReason,
      errorMessage: job.errorMessage,
      createdAtIso: job.createdAtIso,
      finishedAtIso: job.finishedAtIso,
    }));
  }

  enqueueUpload(
    device: PhysicalDeviceRecord,
    localPathsRaw: string[],
    remoteDirRaw: string,
    conflictPolicy: TransferConflictPolicy,
    preferredTransport?: TransportKind,
  ): TransferJobRecord[] {
    const endpoint = this.pickEndpoint(device, preferredTransport);
    const remoteDir = validateRemoteStoragePath(remoteDirRaw);
    const created: ManagedTransferJob[] = [];

    for (const rawLocal of localPathsRaw) {
      const localPath = validateLocalPathString(rawLocal);
      let stat: fs.Stats;
      try {
        stat = fs.statSync(localPath);
      } catch {
        throw new Error(`Local file does not exist: ${path.basename(localPath)}`);
      }
      if (!stat.isFile()) {
        throw new Error(`Only regular files can be dropped/uploaded: ${path.basename(localPath)}`);
      }

      const fileName = path.basename(localPath);
      const remotePath = validateRemoteStoragePath(path.posix.join(remoteDir, fileName));
      const job = this.createJobRecord({
        device,
        adbSerial: endpoint.adbSerial,
        transportKind: endpoint.transportKind,
        direction: 'upload',
        localPath,
        remotePath,
        fileName,
        totalBytes: stat.size,
        conflictPolicy,
      });
      this.pushJob(job);
      created.push(job);
    }

    this.hooks.onStateChanged();
    void this.drainQueue();
    return created.map((j) => this.stripInternal(j));
  }

  enqueueDownload(
    device: PhysicalDeviceRecord,
    remotePathsRaw: string[],
    localDirRaw: string,
    conflictPolicy: TransferConflictPolicy,
    preferredTransport?: TransportKind,
  ): TransferJobRecord[] {
    const endpoint = this.pickEndpoint(device, preferredTransport);
    const localDir = validateLocalPathString(localDirRaw);
    let dirStat: fs.Stats;
    try {
      dirStat = fs.statSync(localDir);
    } catch {
      throw new Error(`Local download folder does not exist: ${localDir}`);
    }
    if (!dirStat.isDirectory()) {
      throw new Error(`Selected download target is not a folder: ${localDir}`);
    }

    const created: ManagedTransferJob[] = [];
    for (const rawRemote of remotePathsRaw) {
      const remotePath = validateRemoteStoragePath(rawRemote);
      if (remotePath === '/sdcard' || remotePath === '/storage/emulated/0') {
        throw new Error('Cannot download root Android storage directory directly.');
      }
      const fileName = path.posix.basename(remotePath);
      const localPath = path.join(localDir, fileName);
      const job = this.createJobRecord({
        device,
        adbSerial: endpoint.adbSerial,
        transportKind: endpoint.transportKind,
        direction: 'download',
        localPath,
        remotePath,
        fileName,
        totalBytes: 0,
        conflictPolicy,
      });
      this.pushJob(job);
      created.push(job);
    }

    this.hooks.onStateChanged();
    void this.drainQueue();
    return created.map((j) => this.stripInternal(j));
  }

  async resolveConflict(jobId: string, resolution: TransferConflictResolution): Promise<void> {
    const job = this.jobs.find((j) => j.jobId === jobId);
    if (!job || job.state !== 'conflict_pending') {
      throw new Error(`No pending conflict found for job ${jobId}.`);
    }

    if (resolution === 'cancel') {
      job.state = 'cancelled';
      job.conflictReason = null;
      job.finishedAtIso = new Date().toISOString();
      this.logger.info('transfer', `Cancelled conflicted transfer ${job.fileName}.`);
      this.hooks.onStateChanged();
      return;
    }

    if (resolution === 'skip') {
      job.state = 'skipped';
      job.conflictReason = 'Skipped by user conflict resolution.';
      job.finishedAtIso = new Date().toISOString();
      this.logger.info('transfer', `Skipped conflicted transfer ${job.fileName}.`);
      this.hooks.onStateChanged();
      return;
    }

    job.conflictPolicy = resolution;
    job.conflictReason = null;
    job.state = 'queued';
    this.hooks.onStateChanged();
    void this.drainQueue();
  }

  async cancelJob(jobId: string): Promise<void> {
    const job = this.jobs.find((j) => j.jobId === jobId);
    if (!job) {
      throw new Error(`Transfer job ${jobId} was not found.`);
    }

    if (
      job.state === 'completed' ||
      job.state === 'cancelled' ||
      job.state === 'skipped' ||
      job.state === 'failed'
    ) {
      return;
    }

    job.cancelRequested = true;
    if (job.activeProcess) {
      try {
        job.activeProcess.kill('SIGTERM');
      } catch {
        // Ignore termination race.
      }
      setTimeout(() => {
        if (job.activeProcess && job.activeProcess.exitCode === null) {
          try {
            job.activeProcess.kill('SIGKILL');
          } catch {
            // Ignore termination race.
          }
        }
      }, 1500);
    } else {
      job.state = 'cancelled';
      job.errorMessage = 'Cancelled by user.';
      job.finishedAtIso = new Date().toISOString();
      this.hooks.onStateChanged();
    }
  }

  clearFinished(): void {
    for (let i = this.jobs.length - 1; i >= 0; i--) {
      const s = this.jobs[i].state;
      if (s === 'completed' || s === 'cancelled' || s === 'skipped' || s === 'failed') {
        this.jobs.splice(i, 1);
      }
    }
    this.hooks.onStateChanged();
  }

  async stopAll(): Promise<void> {
    const active = this.jobs.filter(
      (j) => j.state === 'queued' || j.state === 'transferring' || j.state === 'verifying',
    );
    await Promise.all(active.map((j) => this.cancelJob(j.jobId).catch(() => undefined)));
  }

  private pickEndpoint(device: PhysicalDeviceRecord, preferredTransport?: TransportKind) {
    const chosen = preferredTransport
      ? device.transports.find((t) => t.transportKind === preferredTransport && t.state === 'device') ??
        device.transports.find((t) => t.state === 'device')
      : device.transports.find((t) => t.adbSerial === device.primaryAdbSerial && t.state === 'device') ??
        device.transports.find((t) => t.state === 'device');

    if (!chosen) {
      throw new Error(`Device ${device.displayName} is not authorized/online for file transfer.`);
    }
    return chosen;
  }

  private createJobRecord(params: {
    device: PhysicalDeviceRecord;
    adbSerial: string;
    transportKind: TransportKind;
    direction: TransferDirection;
    localPath: string;
    remotePath: string;
    fileName: string;
    totalBytes: number;
    conflictPolicy: TransferConflictPolicy;
  }): ManagedTransferJob {
    this.jobSeq += 1;
    return {
      jobId: `xfer-${this.jobSeq}`,
      deviceKey: params.device.deviceKey,
      adbSerial: params.adbSerial,
      transportKind: params.transportKind,
      deviceName: params.device.displayName,
      direction: params.direction,
      localPath: params.localPath,
      remotePath: params.remotePath,
      fileName: params.fileName,
      bytesTransferred: 0,
      totalBytes: params.totalBytes,
      progressPercent: 0,
      localSha256: null,
      remoteSha256: null,
      sha256Verified: false,
      state: 'queued',
      conflictPolicy: params.conflictPolicy,
      conflictReason: null,
      errorMessage: null,
      createdAtIso: new Date().toISOString(),
      finishedAtIso: null,
      resolvedAdbPath: null,
      tempLocalPath: null,
      activeProcess: null,
      cancelRequested: false,
    };
  }

  private pushJob(job: ManagedTransferJob): void {
    this.jobs.unshift(job);
    if (this.jobs.length > MAX_TRANSFER_HISTORY) {
      for (let i = this.jobs.length - 1; i >= 0 && this.jobs.length > MAX_TRANSFER_HISTORY; i--) {
        const s = this.jobs[i].state;
        if (s === 'completed' || s === 'cancelled' || s === 'skipped' || s === 'failed') {
          this.jobs.splice(i, 1);
        }
      }
    }
  }

  private stripInternal(job: ManagedTransferJob): TransferJobRecord {
    return {
      jobId: job.jobId,
      deviceKey: job.deviceKey,
      adbSerial: job.adbSerial,
      transportKind: job.transportKind,
      deviceName: job.deviceName,
      direction: job.direction,
      localPath: job.localPath,
      remotePath: job.remotePath,
      fileName: job.fileName,
      bytesTransferred: job.bytesTransferred,
      totalBytes: job.totalBytes,
      progressPercent: job.progressPercent,
      localSha256: job.localSha256,
      remoteSha256: job.remoteSha256,
      sha256Verified: job.sha256Verified,
      state: job.state,
      conflictPolicy: job.conflictPolicy,
      conflictReason: job.conflictReason,
      errorMessage: job.errorMessage,
      createdAtIso: job.createdAtIso,
      finishedAtIso: job.finishedAtIso,
    };
  }

  private async drainQueue(): Promise<void> {
    if (this.queueRunning) return;
    this.queueRunning = true;
    try {
      while (true) {
        const next = [...this.jobs].reverse().find((j) => j.state === 'queued');
        if (!next) break;
        await this.executeJob(next);
      }
    } finally {
      this.queueRunning = false;
    }
  }

  private async executeJob(job: ManagedTransferJob): Promise<void> {
    if (job.cancelRequested) {
      job.state = 'cancelled';
      job.errorMessage = 'Cancelled before transfer started.';
      job.finishedAtIso = new Date().toISOString();
      this.hooks.onStateChanged();
      return;
    }

    const adbPath = await this.hooks.resolveAdbBinary();
    if (!adbPath) {
      job.state = 'failed';
      job.errorMessage = 'adb binary is missing.';
      job.finishedAtIso = new Date().toISOString();
      this.hooks.onStateChanged();
      return;
    }
    job.resolvedAdbPath = adbPath;

    try {
      if (job.direction === 'upload') {
        await this.executeUpload(adbPath, job);
      } else {
        await this.executeDownload(adbPath, job);
      }
    } catch (err) {
      if (job.cancelRequested) {
        job.state = 'cancelled';
        job.errorMessage = 'Cancelled by user.';
      } else {
        job.state = 'failed';
        job.errorMessage = err instanceof Error ? err.message : String(err);
        this.logger.warn('transfer', `${job.fileName} failed: ${job.errorMessage}`);
      }
      job.finishedAtIso = new Date().toISOString();
      this.hooks.onStateChanged();
    }
  }

  private async executeUpload(adbPath: string, job: ManagedTransferJob): Promise<void> {
    const stat = await this.hooks.statRemotePath(adbPath, job.adbSerial, job.remotePath);
    if (stat.isDirectory) {
      throw new Error(`Destination path on Android is a directory: ${job.remotePath}`);
    }

    if (stat.exists) {
      if (job.conflictPolicy === 'ask') {
        job.state = 'conflict_pending';
        job.conflictReason = `Android destination already has "${job.fileName}".`;
        this.logger.info('transfer', `Conflict pending for upload ${job.fileName}.`);
        this.hooks.onStateChanged();
        return;
      }
      if (job.conflictPolicy === 'skip') {
        job.state = 'skipped';
        job.conflictReason = 'Skipped because destination file already exists.';
        job.finishedAtIso = new Date().toISOString();
        this.logger.info('transfer', `Skipped upload ${job.fileName} (already exists).`);
        this.hooks.onStateChanged();
        return;
      }
      if (job.conflictPolicy === 'rename') {
        const dir = path.posix.dirname(job.remotePath);
        let uniquePath: string | null = null;
        for (let i = 1; i <= 999; i++) {
          const candidateName = buildRenamedCandidate(job.fileName, i);
          const candidatePath = validateRemoteStoragePath(path.posix.join(dir, candidateName));
          const check = await this.hooks.statRemotePath(adbPath, job.adbSerial, candidatePath);
          if (!check.exists) {
            uniquePath = candidatePath;
            job.fileName = candidateName;
            break;
          }
        }
        if (!uniquePath) {
          throw new Error(`Unable to allocate unique remote name for ${job.fileName}`);
        }
        job.remotePath = uniquePath;
      }
    }

    job.localSha256 = await computeLocalFileSha256(job.localPath);
    job.state = 'transferring';
    job.progressPercent = 0;
    this.logger.info(
      'transfer',
      `Uploading ${job.fileName} (${job.totalBytes} B) -> ${job.remotePath} via ${job.transportKind.toUpperCase()}`,
    );
    this.hooks.onStateChanged();

    await this.runAdbTransferProcess(
      adbPath,
      ['-s', job.adbSerial, 'push', '-p', job.localPath, job.remotePath],
      job,
    );

    if (job.cancelRequested) {
      await this.hooks.deleteRemoteFile(adbPath, job.adbSerial, job.remotePath).catch(() => undefined);
      job.state = 'cancelled';
      job.errorMessage = 'Upload cancelled by user; partial remote file removed.';
      job.finishedAtIso = new Date().toISOString();
      this.hooks.onStateChanged();
      return;
    }

    job.state = 'verifying';
    job.progressPercent = 98;
    this.hooks.onStateChanged();

    const remoteDigest = await this.hooks.computeRemoteSha256(adbPath, job.adbSerial, job.remotePath);
    job.remoteSha256 = remoteDigest;
    if (remoteDigest !== job.localSha256) {
      throw new Error(
        `SHA-256 verification failed for ${job.fileName} (local=${job.localSha256.slice(0, 12)}, remote=${remoteDigest.slice(0, 12)}).`,
      );
    }

    job.sha256Verified = true;
    job.bytesTransferred = job.totalBytes;
    job.progressPercent = 100;
    job.state = 'completed';
    job.finishedAtIso = new Date().toISOString();
    this.logger.info(
      'transfer',
      `Verified upload ${job.fileName} (SHA-256 ${remoteDigest.slice(0, 12)}...).`,
    );
    this.hooks.onStateChanged();
  }

  private async executeDownload(adbPath: string, job: ManagedTransferJob): Promise<void> {
    const stat = await this.hooks.statRemotePath(adbPath, job.adbSerial, job.remotePath);
    if (!stat.exists || stat.isDirectory) {
      throw new Error(`Android source file not found: ${job.remotePath}`);
    }
    if (stat.sizeBytes !== null) {
      job.totalBytes = stat.sizeBytes;
    }

    if (fs.existsSync(job.localPath)) {
      if (job.conflictPolicy === 'ask') {
        job.state = 'conflict_pending';
        job.conflictReason = `Mac destination already has "${job.fileName}".`;
        this.logger.info('transfer', `Conflict pending for download ${job.fileName}.`);
        this.hooks.onStateChanged();
        return;
      }
      if (job.conflictPolicy === 'skip') {
        job.state = 'skipped';
        job.conflictReason = 'Skipped because local file already exists.';
        job.finishedAtIso = new Date().toISOString();
        this.logger.info('transfer', `Skipped download ${job.fileName} (already exists).`);
        this.hooks.onStateChanged();
        return;
      }
      if (job.conflictPolicy === 'rename') {
        const dir = path.dirname(job.localPath);
        let uniqueLocal: string | null = null;
        for (let i = 1; i <= 999; i++) {
          const candidateName = buildRenamedCandidate(job.fileName, i);
          const candidatePath = path.join(dir, candidateName);
          if (!fs.existsSync(candidatePath)) {
            uniqueLocal = candidatePath;
            job.fileName = candidateName;
            break;
          }
        }
        if (!uniqueLocal) {
          throw new Error(`Unable to allocate unique local name for ${job.fileName}`);
        }
        job.localPath = uniqueLocal;
      }
    }

    const tempPath = `${job.localPath}.tbpart.${job.jobId}`;
    job.tempLocalPath = tempPath;
    job.state = 'transferring';
    job.progressPercent = 0;
    this.logger.info(
      'transfer',
      `Downloading ${job.remotePath} (${job.totalBytes} B) -> ${job.localPath} via ${job.transportKind.toUpperCase()}`,
    );
    this.hooks.onStateChanged();

    let pollTimer: ReturnType<typeof setInterval> | null = null;
    if (job.totalBytes > 0) {
      pollTimer = setInterval(() => {
        try {
          if (fs.existsSync(tempPath)) {
            const bytes = fs.statSync(tempPath).size;
            job.bytesTransferred = Math.min(bytes, job.totalBytes);
            job.progressPercent = Math.min(95, Math.round((job.bytesTransferred / job.totalBytes) * 95));
            this.hooks.onStateChanged();
          }
        } catch {
          // Ignore transient stat race.
        }
      }, 250);
    }

    try {
      await this.runAdbTransferProcess(
        adbPath,
        ['-s', job.adbSerial, 'pull', '-p', job.remotePath, tempPath],
        job,
      );
    } finally {
      if (pollTimer) clearInterval(pollTimer);
    }

    if (job.cancelRequested) {
      fs.rmSync(tempPath, { force: true });
      job.tempLocalPath = null;
      job.state = 'cancelled';
      job.errorMessage = 'Download cancelled by user; temporary file deleted.';
      job.finishedAtIso = new Date().toISOString();
      this.hooks.onStateChanged();
      return;
    }

    job.state = 'verifying';
    job.progressPercent = 98;
    this.hooks.onStateChanged();

    const [localDigest, remoteDigest] = await Promise.all([
      computeLocalFileSha256(tempPath),
      this.hooks.computeRemoteSha256(adbPath, job.adbSerial, job.remotePath),
    ]);
    job.localSha256 = localDigest;
    job.remoteSha256 = remoteDigest;

    if (localDigest !== remoteDigest) {
      fs.rmSync(tempPath, { force: true });
      job.tempLocalPath = null;
      throw new Error(
        `SHA-256 verification failed for ${job.fileName} (local=${localDigest.slice(0, 12)}, remote=${remoteDigest.slice(0, 12)}).`,
      );
    }

    fs.renameSync(tempPath, job.localPath);
    job.tempLocalPath = null;
    job.totalBytes = fs.statSync(job.localPath).size;
    job.bytesTransferred = job.totalBytes;
    job.sha256Verified = true;
    job.progressPercent = 100;
    job.state = 'completed';
    job.finishedAtIso = new Date().toISOString();
    this.logger.info(
      'transfer',
      `Verified download ${job.fileName} (SHA-256 ${localDigest.slice(0, 12)}...).`,
    );
    this.hooks.onStateChanged();
  }

  private runAdbTransferProcess(
    adbPath: string,
    args: string[],
    job: ManagedTransferJob,
  ): Promise<void> {
    return new Promise((resolve, reject) => {
      const child = this.spawnFn(adbPath, args, {
        stdio: ['ignore', 'pipe', 'pipe'],
        shell: false,
      });
      job.activeProcess = child;

      let errTail = '';
      const onChunk = (chunk: Buffer) => {
        const text = chunk.toString('utf8');
        errTail = (errTail + text).slice(-600);
        const pct = parseAdbProgressPercent(text);
        if (pct !== null && pct > job.progressPercent) {
          job.progressPercent = Math.min(95, pct);
          if (job.totalBytes > 0) {
            job.bytesTransferred = Math.round((pct / 100) * job.totalBytes);
          }
          this.hooks.onStateChanged();
        }
      };

      child.stdout?.on('data', onChunk);
      child.stderr?.on('data', onChunk);

      child.once('error', (err) => {
        job.activeProcess = null;
        reject(err);
      });

      child.once('exit', (code) => {
        job.activeProcess = null;
        if (job.cancelRequested) {
          resolve();
          return;
        }
        if (code === 0) {
          resolve();
        } else {
          reject(new Error(errTail.trim() || `adb exited with code ${code ?? 'unknown'}`));
        }
      });
    });
  }
}
