import { ChildProcess, spawn } from 'node:child_process';
import { EventEmitter } from 'node:events';
import path from 'node:path';
import {
  DesktopSettings,
  LiveSessionSummary,
  PhysicalDeviceRecord,
  SessionLifecycleState,
  TransportKind,
  WindowPlacementBounds,
} from '../shared/contracts';
import {
  sessionSettingsRequireRestart,
  validateAdbSerial,
} from '../shared/validation';
import { DiagnosticsLogger } from './diagnosticsLogger';

export interface SpawnedProcessLike extends EventEmitter {
  pid?: number;
  killed: boolean;
  stdout: NodeJS.ReadableStream | null;
  stderr: NodeJS.ReadableStream | null;
  kill(signal?: NodeJS.Signals | number): boolean;
}

export type SpawnProcessFn = (
  command: string,
  args: string[],
  env?: NodeJS.ProcessEnv,
) => SpawnedProcessLike;

const defaultSpawnFn: SpawnProcessFn = (command, args, env): SpawnedProcessLike => {
  const cp: ChildProcess = spawn(command, args, {
    stdio: ['ignore', 'pipe', 'pipe'],
    windowsHide: false,
    env: env ?? process.env,
  });
  return cp;
};

export interface ScrcpyCommandParams {
  adbSerial: string;
  windowTitle: string;
  settings: DesktopSettings;
  windowBounds?: WindowPlacementBounds;
}

export function buildScrcpyArgs(params: ScrcpyCommandParams): string[] {
  const serial = validateAdbSerial(params.adbSerial);
  const { settings } = params;
  const safeTitle = params.windowTitle.replace(/[\r\n\0]/g, ' ').trim().slice(0, 80);

  const args: string[] = [
    `--serial=${serial}`,
    `--window-title=${safeTitle || `TouchBridge • ${serial}`}`,
  ];

  if (settings.maxSize > 0) {
    args.push(`--max-size=${settings.maxSize}`);
  }
  args.push(`--video-bit-rate=${settings.videoBitRateMbps}M`);
  args.push(`--max-fps=${settings.maxFps}`);

  if (settings.viewOnly) {
    args.push('--no-control');
  } else {
    args.push(`--mouse=${settings.inputMode}`);
    args.push(`--keyboard=${settings.inputMode}`);
    if (settings.stayAwake) {
      args.push('--stay-awake');
    }
  }

  if (settings.alwaysOnTop) {
    args.push('--always-on-top');
  }
  if (!settings.enableAudio) {
    args.push('--no-audio');
  }
  if (settings.turnScreenOff) {
    args.push('--turn-screen-off');
  }
  if (settings.orientationLock !== 'auto') {
    args.push(`--orientation=${settings.orientationLock}`);
  }
  if (settings.printFps) {
    args.push('--print-fps');
  }

  if (params.windowBounds) {
    args.push(`--window-x=${params.windowBounds.x}`);
    args.push(`--window-y=${params.windowBounds.y}`);
    args.push(`--window-width=${params.windowBounds.width}`);
    args.push(`--window-height=${params.windowBounds.height}`);
  }

  return args;
}

export function parseScrcpyFpsLine(line: string): number | null {
  const m = /(\d+(?:\.\d+)?)\s*fps/i.exec(line);
  if (!m) return null;
  const n = Number(m[1]);
  return Number.isFinite(n) && n >= 0 ? Math.round(n * 10) / 10 : null;
}

interface ManagedSessionEntry {
  sessionId: string;
  deviceKey: string;
  hardwareSerial: string | null;
  adbSerial: string;
  transportKind: TransportKind;
  deviceName: string;
  windowTitle: string;
  pid: number | null;
  state: SessionLifecycleState;
  startedAtIso: string;
  lastExitCode: number | null;
  lastError: string | null;
  reconnectAttempt: number;
  maxReconnectAttempts: number;
  latestFps: number | null;
  appliedSettings: DesktopSettings;
  windowBounds?: WindowPlacementBounds;
  recentLogs: string[];
  process: SpawnedProcessLike | null;
  manualStopRequested: boolean;
  startupTimer: ReturnType<typeof setTimeout> | null;
  reconnectTimer: ReturnType<typeof setTimeout> | null;
  killEscalationTimer: ReturnType<typeof setTimeout> | null;
}

const MAX_SESSION_LOGS = 40;
const RECONNECT_BACKOFF_MS = [1500, 3000, 6000] as const;

export interface ScrcpyManagerHooks {
  onStateChanged: () => void;
  isDeviceOnline: (adbSerial: string) => Promise<boolean>;
  resolveScrcpyBinary: () => Promise<string | null>;
  resolveAdbBinary?: () => Promise<string | null>;
}

export class ScrcpySessionManager {
  private readonly sessions = new Map<string, ManagedSessionEntry>();
  private readonly spawnFn: SpawnProcessFn;
  private readonly logger: DiagnosticsLogger;
  private readonly hooks: ScrcpyManagerHooks;
  private currentSettings: DesktopSettings;
  private sessionSeq = 0;

  constructor(
    initialSettings: DesktopSettings,
    logger: DiagnosticsLogger,
    hooks: ScrcpyManagerHooks,
    spawnFn: SpawnProcessFn = defaultSpawnFn,
  ) {
    this.currentSettings = { ...initialSettings };
    this.logger = logger;
    this.hooks = hooks;
    this.spawnFn = spawnFn;
  }

  updateCurrentSettings(settings: DesktopSettings): void {
    this.currentSettings = { ...settings };
  }

  listSessions(): LiveSessionSummary[] {
    return Array.from(this.sessions.values()).map((entry) => ({
      sessionId: entry.sessionId,
      deviceKey: entry.deviceKey,
      hardwareSerial: entry.hardwareSerial,
      adbSerial: entry.adbSerial,
      transportKind: entry.transportKind,
      deviceName: entry.deviceName,
      windowTitle: entry.windowTitle,
      pid: entry.pid,
      state: entry.state,
      startedAtIso: entry.startedAtIso,
      lastExitCode: entry.lastExitCode,
      lastError: entry.lastError,
      reconnectAttempt: entry.reconnectAttempt,
      maxReconnectAttempts: entry.maxReconnectAttempts,
      latestFps: entry.latestFps,
      appliedSettings: { ...entry.appliedSettings },
      restartRequiredForPendingSettings:
        (entry.state === 'running' || entry.state === 'starting') &&
        sessionSettingsRequireRestart(entry.appliedSettings, this.currentSettings),
      recentLogs: [...entry.recentLogs],
    }));
  }

  getActiveCount(): number {
    let count = 0;
    for (const s of this.sessions.values()) {
      if (
        s.state === 'starting' ||
        s.state === 'running' ||
        s.state === 'restarting' ||
        s.state === 'reconnecting'
      ) {
        count += 1;
      }
    }
    return count;
  }

  async startSession(
    device: PhysicalDeviceRecord,
    preferredTransport?: TransportKind,
    windowBounds?: WindowPlacementBounds,
  ): Promise<LiveSessionSummary> {
    const existing = this.sessions.get(device.deviceKey);
    if (
      existing &&
      (existing.state === 'starting' ||
        existing.state === 'running' ||
        existing.state === 'restarting' ||
        existing.state === 'reconnecting')
    ) {
      throw new Error(`A live session is already active for ${device.displayName}. Stop or restart it first.`);
    }

    const scrcpyPath = await this.hooks.resolveScrcpyBinary();
    if (!scrcpyPath) {
      throw new Error('scrcpy binary was not found. Check Diagnostics / Settings dependencies.');
    }
    const adbPath = this.hooks.resolveAdbBinary ? await this.hooks.resolveAdbBinary() : null;

    const chosenEndpoint = preferredTransport
      ? device.transports.find((t) => t.transportKind === preferredTransport && t.state === 'device') ??
        device.transports.find((t) => t.state === 'device')
      : device.transports.find((t) => t.adbSerial === device.primaryAdbSerial && t.state === 'device') ??
        device.transports.find((t) => t.state === 'device');

    if (!chosenEndpoint) {
      throw new Error(
        device.actionableHint ?? `Device ${device.displayName} is ${device.primaryState} and cannot open a live window.`,
      );
    }

    this.sessionSeq += 1;
    const settingsSnapshot = { ...this.currentSettings };
    const transportTag = chosenEndpoint.transportKind === 'wifi' ? 'Wi-Fi' : 'USB';
    const windowTitle = `TouchBridge • ${device.displayName} [${transportTag}]`;

    const entry: ManagedSessionEntry = {
      sessionId: `sess-${this.sessionSeq}`,
      deviceKey: device.deviceKey,
      hardwareSerial: device.hardwareSerial,
      adbSerial: chosenEndpoint.adbSerial,
      transportKind: chosenEndpoint.transportKind,
      deviceName: device.displayName,
      windowTitle,
      pid: null,
      state: 'starting',
      startedAtIso: new Date().toISOString(),
      lastExitCode: null,
      lastError: null,
      reconnectAttempt: 0,
      maxReconnectAttempts: RECONNECT_BACKOFF_MS.length,
      latestFps: null,
      appliedSettings: settingsSnapshot,
      windowBounds,
      recentLogs: [],
      process: null,
      manualStopRequested: false,
      startupTimer: null,
      reconnectTimer: null,
      killEscalationTimer: null,
    };

    this.sessions.set(device.deviceKey, entry);
    this.spawnForEntry(scrcpyPath, adbPath, entry);
    this.hooks.onStateChanged();

    return this.listSessions().find((s) => s.deviceKey === device.deviceKey)!;
  }

  async stopSession(deviceKey: string): Promise<void> {
    const entry = this.sessions.get(deviceKey);
    if (!entry) return;

    entry.manualStopRequested = true;
    this.clearTimers(entry);

    if (entry.process && entry.pid) {
      await this.terminateOwnedProcess(entry);
    }

    entry.state = 'stopped';
    entry.pid = null;
    entry.process = null;
    this.logger.info('scrcpy', `Stopped live window for ${entry.deviceName} (${entry.adbSerial}).`);
    this.hooks.onStateChanged();
  }

  async restartSession(
    device: PhysicalDeviceRecord,
    preferredTransport?: TransportKind,
    windowBounds?: WindowPlacementBounds,
  ): Promise<LiveSessionSummary> {
    const existing = this.sessions.get(device.deviceKey);
    const preservedBounds = windowBounds ?? existing?.windowBounds;
    if (existing) {
      existing.state = 'restarting';
      this.hooks.onStateChanged();
      await this.stopSession(device.deviceKey);
    }
    return this.startSession(device, preferredTransport, preservedBounds);
  }

  async stopAll(): Promise<void> {
    const keys = Array.from(this.sessions.keys());
    await Promise.all(keys.map((key) => this.stopSession(key)));
  }

  reconcileInventory(devices: PhysicalDeviceRecord[]): void {
    const onlineSerials = new Set<string>();
    for (const d of devices) {
      for (const t of d.transports) {
        if (t.state === 'device') {
          onlineSerials.add(t.adbSerial);
        }
      }
    }

    let changed = false;
    for (const entry of this.sessions.values()) {
      if (entry.state === 'running' && !onlineSerials.has(entry.adbSerial)) {
        this.logger.warn(
          'scrcpy',
          `Active session ${entry.deviceName} (${entry.adbSerial}) transport disappeared from ADB.`,
        );
        changed = true;
      }
    }
    if (changed) {
      this.hooks.onStateChanged();
    }
  }

  private spawnForEntry(scrcpyPath: string, adbPath: string | null, entry: ManagedSessionEntry): void {
    const args = buildScrcpyArgs({
      adbSerial: entry.adbSerial,
      windowTitle: entry.windowTitle,
      settings: entry.appliedSettings,
      windowBounds: entry.windowBounds,
    });

    const spawnEnv: NodeJS.ProcessEnv = { ...process.env };
    const extraDirs = [path.dirname(scrcpyPath)];
    if (adbPath) {
      spawnEnv.ADB = adbPath;
      extraDirs.unshift(path.dirname(adbPath));
    }
    const existingPath = spawnEnv.PATH ?? '';
    spawnEnv.PATH = [...extraDirs, existingPath].filter(Boolean).join(path.delimiter);

    this.logger.info('scrcpy', `Launching ${scrcpyPath} ${args.join(' ')}`);
    const child = this.spawnFn(scrcpyPath, args, spawnEnv);
    entry.process = child;
    entry.pid = child.pid ?? null;

    const appendLog = (chunk: Buffer | string) => {
      const text = typeof chunk === 'string' ? chunk : chunk.toString('utf8');
      for (const rawLine of text.split(/\r?\n/)) {
        const line = rawLine.trim();
        if (!line) continue;

        const fps = parseScrcpyFpsLine(line);
        if (fps !== null) {
          entry.latestFps = fps;
        }
        if (line.includes('Texture:') || line.includes('Device:') || line.includes('INFO:')) {
          if (entry.state === 'starting' || entry.state === 'reconnecting') {
            entry.state = 'running';
            entry.reconnectAttempt = 0;
            this.hooks.onStateChanged();
          }
        }

        entry.recentLogs.push(line);
        if (entry.recentLogs.length > MAX_SESSION_LOGS) {
          entry.recentLogs.shift();
        }
      }
    };

    child.stdout?.on('data', appendLog);
    child.stderr?.on('data', appendLog);

    entry.startupTimer = setTimeout(() => {
      if (!entry.manualStopRequested && (entry.state === 'starting' || entry.state === 'reconnecting')) {
        entry.state = 'running';
        entry.reconnectAttempt = 0;
        this.hooks.onStateChanged();
      }
    }, 1200);

    child.on('error', (err: Error) => {
      this.clearTimers(entry);
      entry.process = null;
      entry.pid = null;
      if (entry.manualStopRequested) return;
      entry.state = 'error';
      entry.lastError = err.message;
      this.logger.error('scrcpy', `Process error for ${entry.deviceName}: ${err.message}`);
      this.hooks.onStateChanged();
    });

    child.on('exit', (code: number | null, signal: NodeJS.Signals | null) => {
      this.clearTimers(entry);
      entry.process = null;
      entry.pid = null;
      entry.lastExitCode = code;

      if (entry.manualStopRequested) {
        entry.state = 'stopped';
        this.hooks.onStateChanged();
        return;
      }

      const lastLines = entry.recentLogs.slice(-3).join(' | ');
      const detail =
        code === 0
          ? 'Live window closed by user.'
          : `scrcpy exited unexpectedly (code=${code ?? 'null'}, signal=${signal ?? 'none'})${lastLines ? `: ${lastLines}` : ''}`;

      if (code === 0) {
        entry.state = 'stopped';
        entry.lastError = null;
        this.logger.info('scrcpy', `${entry.deviceName} window closed cleanly.`);
        this.hooks.onStateChanged();
        return;
      }

      entry.lastError = detail;
      this.logger.warn('scrcpy', `${entry.deviceName}: ${detail}`);

      if (
        entry.appliedSettings.autoReconnect &&
        entry.reconnectAttempt < entry.maxReconnectAttempts &&
        !lastLines.toLowerCase().includes('unauthorized')
      ) {
        this.scheduleReconnect(entry);
      } else {
        entry.state = 'error';
        this.hooks.onStateChanged();
      }
    });
  }

  private scheduleReconnect(entry: ManagedSessionEntry): void {
    const idx = entry.reconnectAttempt;
    entry.reconnectAttempt += 1;
    entry.state = 'reconnecting';
    const delayMs = RECONNECT_BACKOFF_MS[Math.min(idx, RECONNECT_BACKOFF_MS.length - 1)];
    this.logger.info(
      'scrcpy',
      `Scheduling reconnect ${entry.reconnectAttempt}/${entry.maxReconnectAttempts} for ${entry.deviceName} in ${delayMs}ms.`,
    );
    this.hooks.onStateChanged();

    entry.reconnectTimer = setTimeout(() => {
      void (async () => {
        if (entry.manualStopRequested) return;
        const online = await this.hooks.isDeviceOnline(entry.adbSerial);
        const scrcpyPath = await this.hooks.resolveScrcpyBinary();
        const adbPath = this.hooks.resolveAdbBinary ? await this.hooks.resolveAdbBinary() : null;
        if (!online || !scrcpyPath) {
          if (entry.reconnectAttempt < entry.maxReconnectAttempts) {
            this.scheduleReconnect(entry);
          } else {
            entry.state = 'error';
            entry.lastError = !scrcpyPath
              ? 'scrcpy binary missing during reconnect.'
              : `Device ${entry.adbSerial} remained offline after ${entry.maxReconnectAttempts} reconnect attempts.`;
            this.hooks.onStateChanged();
          }
          return;
        }
        this.spawnForEntry(scrcpyPath, adbPath, entry);
      })();
    }, delayMs);
  }

  private terminateOwnedProcess(entry: ManagedSessionEntry): Promise<void> {
    const child = entry.process;
    if (!child) return Promise.resolve();

    return new Promise((resolve) => {
      let finished = false;
      const done = () => {
        if (finished) return;
        finished = true;
        if (entry.killEscalationTimer) {
          clearTimeout(entry.killEscalationTimer);
          entry.killEscalationTimer = null;
        }
        resolve();
      };

      child.once('exit', done);
      try {
        child.kill('SIGTERM');
      } catch {
        done();
        return;
      }

      entry.killEscalationTimer = setTimeout(() => {
        if (!finished && child && !child.killed) {
          try {
            child.kill('SIGKILL');
          } catch {
            // ignore
          }
        }
        done();
      }, 2500);
    });
  }

  private clearTimers(entry: ManagedSessionEntry): void {
    if (entry.startupTimer) {
      clearTimeout(entry.startupTimer);
      entry.startupTimer = null;
    }
    if (entry.reconnectTimer) {
      clearTimeout(entry.reconnectTimer);
      entry.reconnectTimer = null;
    }
    if (entry.killEscalationTimer) {
      clearTimeout(entry.killEscalationTimer);
      entry.killEscalationTimer = null;
    }
  }
}
