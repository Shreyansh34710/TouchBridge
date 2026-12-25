import fs from 'node:fs';
import path from 'node:path';
import { describe, expect, it, vi } from 'vitest';
import { DiagnosticsLogger } from '../src/main/diagnosticsLogger';
import { DesktopControllerActions, IpcRegistrar, registerValidatedIpcHandlers } from '../src/main/ipcHandlers';
import { DEFAULT_DESKTOP_SETTINGS, IPC_CHANNELS, LiveSessionSummary } from '../src/shared/contracts';

function createMockSession(): LiveSessionSummary {
  return {
    sessionId: 'sess-1',
    deviceKey: 'TESTSERIALPHONE1',
    hardwareSerial: 'TESTSERIALPHONE1',
    adbSerial: 'TESTSERIALPHONE1',
    transportKind: 'usb',
    deviceName: 'Samsung SM-M076B',
    windowTitle: 'TouchBridge • Samsung SM-M076B [USB]',
    pid: 12345,
    state: 'running',
    startedAtIso: '2026-12-07T00:00:00.000Z',
    lastExitCode: null,
    lastError: null,
    reconnectAttempt: 0,
    maxReconnectAttempts: 3,
    latestFps: 60,
    appliedSettings: DEFAULT_DESKTOP_SETTINGS,
    restartRequiredForPendingSettings: false,
    recentLogs: [],
  };
}

describe('IPC handler allowlist & validation', () => {
  function setup() {
    const handlers = new Map<string, (ev: unknown, arg?: unknown) => Promise<unknown> | unknown>();
    const registrar: IpcRegistrar = {
      handle: (channel, listener) => {
        handlers.set(channel, listener);
      },
    };
    const logger = new DiagnosticsLogger();
    const actions: DesktopControllerActions = {
      getSnapshot: vi.fn(),
      refreshAll: vi.fn(),
      pairWireless: vi.fn(async () => 'Successfully paired'),
      connectWireless: vi.fn(async () => 'Connected to 192.0.2.190:44465'),
      disconnectWireless: vi.fn(async () => 'Disconnected'),
      startSession: vi.fn(async () => createMockSession()),
      stopSession: vi.fn(async () => undefined),
      restartSession: vi.fn(async () => createMockSession()),
      arrangeWorkspaces: vi.fn(async () => 'Arranged 2 window(s)'),
      updateSettings: vi.fn(async (s) => ({ ...DEFAULT_DESKTOP_SETTINGS, ...s })),
      getCurrentSettings: () => DEFAULT_DESKTOP_SETTINGS,
      clearDiagnostics: vi.fn(),
      browseRemoteDir: vi.fn(async () => ({
        deviceKey: 'TESTSERIALPHONE1',
        adbSerial: 'TESTSERIALPHONE1',
        currentPath: '/sdcard/Download',
        parentPath: '/sdcard',
        entries: [],
      })),
      pickLocalFiles: vi.fn(async () => []),
      pickLocalDir: vi.fn(async () => '/tmp'),
      enqueueUpload: vi.fn(async () => []),
      enqueueDownload: vi.fn(async () => []),
      resolveTransferConflict: vi.fn(async () => undefined),
      cancelTransfer: vi.fn(async () => undefined),
      clearFinishedTransfers: vi.fn(),
      syncMacClipboard: vi.fn(async () => 'Synced 5 chars'),
      setClipboardSync: vi.fn(async (enabled, targetDeviceKeys) => ({
        autoSyncEnabled: enabled,
        targetDeviceKeys,
        lastSyncedAtIso: null,
        lastSyncedCharCount: 0,
        lastSyncedTargetCount: 0,
        platformNote: 'Note',
      })),
      sendUniversalText: vi.fn(async () => 'Sent text'),
      sendUniversalKey: vi.fn(async () => 'Sent key'),
      applyWorkspaceProfile: vi.fn(async () => 'Applied profile'),
    };
    registerValidatedIpcHandlers(registrar, actions, logger);
    return { handlers, actions };
  }

  it('registers all explicit allowlisted channels and rejects malformed inputs safely', async () => {
    const { handlers, actions } = setup();
    expect(handlers.has(IPC_CHANNELS.START_SESSION)).toBe(true);
    expect(handlers.has(IPC_CHANNELS.PAIR_WIRELESS)).toBe(true);

    // Ensure sandboxed preload has zero runtime relative `require(...)` calls and matches IPC_CHANNELS.
    const preloadSrc = fs.readFileSync(
      path.resolve(import.meta.dirname, '../src/main/preload.ts'),
      'utf8',
    );
    expect(preloadSrc).not.toMatch(/import\s+\{[^}]*\}\s+from\s+['"]\.\.\/shared\/contracts['"]/);
    for (const val of Object.values(IPC_CHANNELS)) {
      expect(preloadSrc).toContain(`'${val}'`);
    }

    const badStart = (await handlers.get(IPC_CHANNELS.START_SESSION)!(null, {
      deviceKey: 'bad;serial',
    })) as { ok: boolean; message: string };
    expect(badStart.ok).toBe(false);
    expect(actions.startSession).not.toHaveBeenCalled();

    const badPair = (await handlers.get(IPC_CHANNELS.PAIR_WIRELESS)!(null, {
      host: '192.0.2.190',
      port: 37821,
      pairingCode: 'not-6-digits',
    })) as { ok: boolean; message: string };
    expect(badPair.ok).toBe(false);
    expect(actions.pairWireless).not.toHaveBeenCalled();

    const goodConnect = (await handlers.get(IPC_CHANNELS.CONNECT_WIRELESS)!(null, {
      host: '192.0.2.190',
      port: 44465,
    })) as { ok: boolean; data?: string };
    expect(goodConnect.ok).toBe(true);
    expect(actions.connectWireless).toHaveBeenCalledWith('192.0.2.190', 44465);

    const badBrowse = (await handlers.get(IPC_CHANNELS.BROWSE_REMOTE_DIR)!(null, {
      deviceKey: 'TESTSERIALPHONE1',
      remotePath: '/data/data/com.android.settings',
    })) as { ok: boolean; message: string };
    expect(badBrowse.ok).toBe(false);
    expect(actions.browseRemoteDir).not.toHaveBeenCalled();

    const traversalBrowse = (await handlers.get(IPC_CHANNELS.BROWSE_REMOTE_DIR)!(null, {
      deviceKey: 'TESTSERIALPHONE1',
      remotePath: '/sdcard/../data/system',
    })) as { ok: boolean; message: string };
    expect(traversalBrowse.ok).toBe(false);
    expect(actions.browseRemoteDir).not.toHaveBeenCalled();

    const badKey = (await handlers.get(IPC_CHANNELS.SEND_UNIVERSAL_KEY)!(null, {
      deviceKeys: ['TESTSERIALPHONE1'],
      action: 'REBOOT_BOOTLOADER',
    })) as { ok: boolean; message: string };
    expect(badKey.ok).toBe(false);
    expect(actions.sendUniversalKey).not.toHaveBeenCalled();
  });
});
