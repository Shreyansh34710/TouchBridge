import { EventEmitter } from 'node:events';
import { PassThrough } from 'node:stream';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { DiagnosticsLogger } from '../src/main/diagnosticsLogger';
import { buildScrcpyArgs, ScrcpySessionManager, SpawnedProcessLike } from '../src/main/scrcpyManager';
import { DEFAULT_DESKTOP_SETTINGS, PhysicalDeviceRecord } from '../src/shared/contracts';

class FakeProcess extends EventEmitter implements SpawnedProcessLike {
  public pid: number;
  public killed = false;
  public stdout = new PassThrough();
  public stderr = new PassThrough();
  public killSignals: Array<NodeJS.Signals | number | undefined> = [];
  public autoExitOnKill = true;

  constructor(pid: number) {
    super();
    this.pid = pid;
  }

  kill(signal?: NodeJS.Signals | number): boolean {
    this.killed = true;
    this.killSignals.push(signal);
    if (this.autoExitOnKill) {
      queueMicrotask(() => {
        this.emit('exit', 0, signal ?? 'SIGTERM');
      });
    }
    return true;
  }
}

function makeDevice(serial: string, model: string): PhysicalDeviceRecord {
  return {
    deviceKey: serial,
    hardwareSerial: serial,
    displayName: `Samsung ${model}`,
    manufacturer: 'Samsung',
    model,
    androidVersion: 'Android 16',
    sdkInt: 36,
    displayResolution: '720x1600',
    primaryAdbSerial: serial,
    primaryState: 'device',
    transports: [
      {
        adbSerial: serial,
        transportKind: serial.includes(':') ? 'wifi' : 'usb',
        state: 'device',
        transportId: '1',
        usbPortInfo: null,
        wirelessEndpoint: serial.includes(':') ? serial : null,
      },
    ],
    duplicateTransportsDetected: false,
    lastWirelessEndpoint: null,
    needsAuthorization: false,
    isOffline: false,
    actionableHint: null,
  };
}

describe('Scrcpy command construction & session lifecycle', () => {
  afterEach(() => {
    vi.useRealTimers();
  });

  it('builds safe scrcpy argument arrays for view-only, always-on-top, uhid, and bounds', () => {
    const args = buildScrcpyArgs({
      adbSerial: '192.0.2.190:44465',
      windowTitle: 'TouchBridge • Tablet\nInject',
      settings: {
        ...DEFAULT_DESKTOP_SETTINGS,
        qualityPreset: 'low_bandwidth',
        maxSize: 1024,
        videoBitRateMbps: 4,
        maxFps: 30,
        viewOnly: true,
        alwaysOnTop: true,
        enableAudio: false,
        orientationLock: '90',
        printFps: true,
      },
      windowBounds: { x: 10, y: 20, width: 640, height: 800 },
    });

    expect(args).toContain('--serial=192.0.2.190:44465');
    expect(args).toContain('--window-title=TouchBridge • Tablet Inject');
    expect(args).toContain('--max-size=1024');
    expect(args).toContain('--video-bit-rate=4M');
    expect(args).toContain('--max-fps=30');
    expect(args).toContain('--no-control');
    expect(args).not.toContain('--stay-awake');
    expect(args).toContain('--always-on-top');
    expect(args).toContain('--no-audio');
    expect(args).toContain('--orientation=90');
    expect(args).toContain('--window-x=10');

    const uhidArgs = buildScrcpyArgs({
      adbSerial: 'TESTSERIALPHONE1',
      windowTitle: 'Phone',
      settings: {
        ...DEFAULT_DESKTOP_SETTINGS,
        viewOnly: false,
        inputMode: 'uhid',
      },
    });
    expect(uhidArgs).toContain('--mouse=uhid');
    expect(uhidArgs).toContain('--keyboard=uhid');
    expect(uhidArgs).toContain('--stay-awake');
  });

  it('manages simultaneous multi-device sessions, stops independently, and cleans all owned PIDs on quit', async () => {
    let nextPid = 5000;
    const spawned = new Map<number, FakeProcess>();
    const logger = new DiagnosticsLogger();

    const spawnedEnvs: Array<NodeJS.ProcessEnv | undefined> = [];

    const manager = new ScrcpySessionManager(
      DEFAULT_DESKTOP_SETTINGS,
      logger,
      {
        onStateChanged: () => {},
        isDeviceOnline: async () => true,
        resolveScrcpyBinary: async () => '/opt/homebrew/bin/scrcpy',
        resolveAdbBinary: async () => '/Users/test/Library/Android/sdk/platform-tools/adb',
      },
      (_cmd, _args, env) => {
        nextPid += 1;
        spawnedEnvs.push(env);
        const proc = new FakeProcess(nextPid);
        spawned.set(nextPid, proc);
        return proc;
      },
    );

    const phone = makeDevice('TESTSERIALPHONE1', 'SM-M076B');
    const tablet = makeDevice('TESTSERIALTAB001', 'SM-X205');

    const s1 = await manager.startSession(phone);
    const s2 = await manager.startSession(tablet);
    expect(s1.pid).toBe(5001);
    expect(s2.pid).toBe(5002);
    expect(spawnedEnvs[0]?.ADB).toBe('/Users/test/Library/Android/sdk/platform-tools/adb');
    expect(spawnedEnvs[0]?.PATH).toContain('/Users/test/Library/Android/sdk/platform-tools');
    expect(manager.getActiveCount()).toBe(2);

    // Enforces one session per physical device
    await expect(manager.startSession(phone)).rejects.toThrow(/already active/);

    // Parses FPS telemetry emitted by scrcpy stderr
    spawned.get(5001)!.stderr.write('[server] INFO: Device: samsung SM-M076B\n60.0 fps\n');
    await new Promise((r) => setTimeout(r, 20));
    expect(manager.listSessions().find((s) => s.deviceKey === phone.deviceKey)?.latestFps).toBe(60);

    // Stopping Phone does not terminate Tablet
    await manager.stopSession(phone.deviceKey);
    expect(spawned.get(5001)!.killed).toBe(true);
    expect(spawned.get(5002)!.killed).toBe(false);
    expect(manager.getActiveCount()).toBe(1);

    // Shutdown cleans remaining owned sessions
    await manager.stopAll();
    expect(spawned.get(5002)!.killed).toBe(true);
    expect(manager.getActiveCount()).toBe(0);
  });

  it('performs bounded reconnection on unexpected exit and surfaces missing binary failure cleanly', async () => {
    vi.useFakeTimers();
    let online = true;
    const procs: FakeProcess[] = [];
    const logger = new DiagnosticsLogger();

    const manager = new ScrcpySessionManager(
      { ...DEFAULT_DESKTOP_SETTINGS, autoReconnect: true },
      logger,
      {
        onStateChanged: () => {},
        isDeviceOnline: async () => online,
        resolveScrcpyBinary: async () => '/opt/homebrew/bin/scrcpy',
      },
      () => {
        const proc = new FakeProcess(8000 + procs.length);
        procs.push(proc);
        return proc;
      },
    );

    const phone = makeDevice('TESTSERIALPHONE1', 'SM-M076B');
    await manager.startSession(phone);
    procs[0].emit('exit', 2, null);

    expect(manager.listSessions()[0].state).toBe('reconnecting');
    await vi.advanceTimersByTimeAsync(1600);
    expect(procs).toHaveLength(2);

    // Now device goes permanently offline and exhausts bounded retries
    online = false;
    procs[1].emit('exit', 2, null);
    await vi.advanceTimersByTimeAsync(15000);
    expect(manager.listSessions()[0].state).toBe('error');
    expect(manager.listSessions()[0].reconnectAttempt).toBe(3);

    // Missing scrcpy binary fails cleanly
    const missingManager = new ScrcpySessionManager(
      DEFAULT_DESKTOP_SETTINGS,
      logger,
      {
        onStateChanged: () => {},
        isDeviceOnline: async () => true,
        resolveScrcpyBinary: async () => null,
      },
      () => new FakeProcess(9999),
    );
    await expect(missingManager.startSession(phone)).rejects.toThrow(/scrcpy binary was not found/);
  });
});
