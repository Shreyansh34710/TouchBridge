import { app, BrowserWindow, clipboard, dialog, ipcMain, nativeTheme, screen } from 'electron';
import crypto from 'node:crypto';
import path from 'node:path';
import {
  ClipboardSyncStatus,
  DependencyCheckResult,
  DesktopSettings,
  IPC_CHANNELS,
  MdnsDiscoveredEndpoint,
  PhysicalDeviceRecord,
  TransportKind,
  WORKSPACE_PROFILES,
  WorkspaceSnapshot,
} from '../shared/contracts';
import {
  hasNonPrintableAscii,
} from '../shared/validation';
import { AdbService } from './adbService';
import { checkDesktopDependencies } from './binaryResolver';
import { DiagnosticsLogger } from './diagnosticsLogger';
import { FileTransferManager } from './fileTransferManager';
import { registerValidatedIpcHandlers } from './ipcHandlers';
import { ScrcpySessionManager } from './scrcpyManager';
import { SettingsStore } from './settingsStore';
import { computeWindowBoundsForSlot } from './workspaceArrangement';

let mainWindow: BrowserWindow | null = null;
let pollTimer: ReturnType<typeof setInterval> | null = null;
let clipboardTimer: ReturnType<typeof setInterval> | null = null;
let cleanupInProgress = false;
let cleanupCompleted = false;
let pollBusy = false;
let lastClipboardSha256 = '';
let clipboardTargetDeviceKeys: string[] = [];
let clipboardSyncMeta: Omit<ClipboardSyncStatus, 'autoSyncEnabled' | 'targetDeviceKeys'> = {
  lastSyncedAtIso: null,
  lastSyncedCharCount: 0,
  lastSyncedTargetCount: 0,
  platformNote:
    'Android 10-16 restricts background clipboard reads; Cmd+C inside an active scrcpy window syncs Android -> Mac, while Push / Auto-Sync pushes Mac text cleanly to Android.',
};

const logger = new DiagnosticsLogger();
let settingsStore: SettingsStore;
let adbService: AdbService;
let scrcpyManager: ScrcpySessionManager;
let fileTransferManager: FileTransferManager;

let latestDeps: DependencyCheckResult = {
  adb: {
    name: 'adb',
    found: false,
    resolvedPath: null,
    version: null,
    error: 'Pending initialization',
    source: 'missing',
  },
  scrcpy: {
    name: 'scrcpy',
    found: false,
    resolvedPath: null,
    version: null,
    error: 'Pending initialization',
    source: 'missing',
  },
  ready: false,
  platform: process.platform,
  arch: process.arch,
  osRelease: '',
};
let latestDevices: PhysicalDeviceRecord[] = [];
let latestMdns: MdnsDiscoveredEndpoint[] = [];
let lastRefreshedAtIso = new Date().toISOString();

function applyThemeToNative(mode: DesktopSettings['themeMode']): void {
  nativeTheme.themeSource = mode;
}

function currentClipboardSyncStatus(): ClipboardSyncStatus {
  const settings = settingsStore.getSettings();
  return {
    autoSyncEnabled: settings.autoClipboardSync,
    targetDeviceKeys: [...clipboardTargetDeviceKeys],
    ...clipboardSyncMeta,
  };
}

function buildSnapshot(): WorkspaceSnapshot {
  return {
    dependencies: latestDeps,
    devices: latestDevices,
    mdnsEndpoints: latestMdns,
    sessions: scrcpyManager.listSessions(),
    transfers: fileTransferManager.listJobs(),
    clipboardSync: currentClipboardSyncStatus(),
    defaultDownloadDir: app.getPath('downloads'),
    settings: settingsStore.getSettings(),
    diagnostics: logger.list(),
    lastRefreshedAtIso,
    isPollingPaused: false,
  };
}

function broadcastSnapshot(): void {
  if (!mainWindow || mainWindow.isDestroyed()) return;
  mainWindow.webContents.send(IPC_CHANNELS.SNAPSHOT_EVENT, buildSnapshot());
}

async function refreshAll(includeDependencies = true): Promise<WorkspaceSnapshot> {
  if (includeDependencies) {
    latestDeps = await checkDesktopDependencies(settingsStore.getSettings());
  }

  if (latestDeps.adb.found && latestDeps.adb.resolvedPath) {
    try {
      const adbPath = latestDeps.adb.resolvedPath;
      const [devices, mdns] = await Promise.all([
        adbService.listDevices(adbPath),
        adbService.listMdnsServices(adbPath),
      ]);
      latestDevices = devices;
      latestMdns = mdns;
      scrcpyManager.reconcileInventory(devices);
    } catch (err) {
      logger.warn(
        'adb',
        `Device refresh failed: ${err instanceof Error ? err.message : String(err)}`,
      );
    }
  } else {
    latestDevices = [];
    latestMdns = [];
  }

  lastRefreshedAtIso = new Date().toISOString();
  broadcastSnapshot();
  return buildSnapshot();
}

function computeAutoWindowBounds(
  device: PhysicalDeviceRecord,
  explicitIndex?: number,
  explicitTotal?: number,
) {
  const settings = settingsStore.getSettings();
  if (settings.workspaceLayout === 'default') {
    return undefined;
  }
  const workArea = screen.getPrimaryDisplay().workArea;
  const activeCount = scrcpyManager.getActiveCount();
  const total = explicitTotal ?? Math.max(1, activeCount + (explicitIndex === undefined ? 1 : 0));
  const index = explicitIndex ?? activeCount;
  return computeWindowBoundsForSlot(
    workArea,
    index,
    total,
    settings.workspaceLayout,
    device.displayResolution,
  );
}

async function createMainWindow(): Promise<void> {
  const win = new BrowserWindow({
    width: 1240,
    height: 820,
    minWidth: 940,
    minHeight: 640,
    title: 'TouchBridge — macOS Live Workspace',
    backgroundColor: '#101014',
    titleBarStyle: 'hiddenInset',
    trafficLightPosition: { x: 16, y: 16 },
    webPreferences: {
      preload: path.join(__dirname, 'preload.js'),
      contextIsolation: true,
      nodeIntegration: false,
      sandbox: true,
      webSecurity: true,
      webviewTag: false,
      allowRunningInsecureContent: false,
      devTools: !app.isPackaged,
    },
  });

  // Strict Electron hardening: deny popups, external navigations, and runtime permission prompts.
  win.webContents.setWindowOpenHandler(() => ({ action: 'deny' }));
  win.webContents.on('will-navigate', (event, url) => {
    const devServerUrl = process.env.VITE_DEV_SERVER_URL ?? 'http://127.0.0.1:5173';
    if (!app.isPackaged && url.startsWith(devServerUrl)) {
      return;
    }
    if (url.startsWith('file://')) {
      return;
    }
    logger.warn('security', `Blocked unexpected navigation target: ${url}`);
    event.preventDefault();
  });
  win.webContents.session.setPermissionRequestHandler((_wc, permission, callback) => {
    logger.warn('security', `Denied web permission request: ${permission}`);
    callback(false);
  });

  const devUrl = !app.isPackaged ? process.env.ELECTRON_RENDERER_URL : undefined;

  if (devUrl) {
    await win.loadURL(devUrl);
  } else {
    const prodHtml = path.resolve(__dirname, '../renderer/index.html');
    if (!app.isPackaged && process.env.TB_USE_DEV_SERVER === '1') {
      await win.loadURL('http://127.0.0.1:5173');
    } else {
      await win.loadFile(prodHtml);
    }
  }

  win.on('closed', () => {
    if (mainWindow === win) {
      mainWindow = null;
    }
  });

  mainWindow = win;
}

function resolveOnlineEndpoint(deviceKey: string, preferredTransport?: TransportKind) {
  const device = latestDevices.find((d) => d.deviceKey === deviceKey);
  if (!device) {
    throw new Error(`Device ${deviceKey} is not currently connected.`);
  }
  const chosen = preferredTransport
    ? device.transports.find((t) => t.transportKind === preferredTransport && t.state === 'device') ??
      device.transports.find((t) => t.state === 'device')
    : device.transports.find((t) => t.adbSerial === device.primaryAdbSerial && t.state === 'device') ??
      device.transports.find((t) => t.state === 'device');
  if (!chosen) {
    throw new Error(`Device ${device.displayName} is ${device.primaryState} and offline for transfers.`);
  }
  return { device, chosen };
}

function wireServicesAndIpc(): void {
  settingsStore = new SettingsStore(app.getPath('userData'));
  applyThemeToNative(settingsStore.getSettings().themeMode);

  adbService = new AdbService(logger);
  fileTransferManager = new FileTransferManager(logger, {
    onStateChanged: () => broadcastSnapshot(),
    resolveAdbBinary: async () => {
      if (!latestDeps.adb.found) {
        latestDeps = await checkDesktopDependencies(settingsStore.getSettings());
      }
      return latestDeps.adb.found ? latestDeps.adb.resolvedPath : null;
    },
    statRemotePath: (adbPath, adbSerial, remotePath) =>
      adbService.statRemotePath(adbPath, adbSerial, remotePath),
    computeRemoteSha256: (adbPath, adbSerial, remotePath) =>
      adbService.computeRemoteSha256(adbPath, adbSerial, remotePath),
    deleteRemoteFile: (adbPath, adbSerial, remotePath) =>
      adbService.deleteRemoteFile(adbPath, adbSerial, remotePath),
  });
  scrcpyManager = new ScrcpySessionManager(settingsStore.getSettings(), logger, {
    onStateChanged: () => broadcastSnapshot(),
    isDeviceOnline: async (adbSerial) => {
      if (!latestDeps.adb.found || !latestDeps.adb.resolvedPath) return false;
      return adbService.isDeviceOnline(latestDeps.adb.resolvedPath, adbSerial);
    },
    resolveScrcpyBinary: async () => {
      latestDeps = await checkDesktopDependencies(settingsStore.getSettings());
      return latestDeps.scrcpy.found ? latestDeps.scrcpy.resolvedPath : null;
    },
    resolveAdbBinary: async () => {
      if (!latestDeps.adb.found) {
        latestDeps = await checkDesktopDependencies(settingsStore.getSettings());
      }
      return latestDeps.adb.found ? latestDeps.adb.resolvedPath : null;
    },
  });

  registerValidatedIpcHandlers(
    ipcMain,
    {
      getSnapshot: async () => buildSnapshot(),
      refreshAll: () => refreshAll(true),
      pairWireless: async (host, port, pairingCode) => {
        if (!latestDeps.adb.found || !latestDeps.adb.resolvedPath) {
          throw new Error('adb binary missing.');
        }
        const msg = await adbService.pairWireless(
          latestDeps.adb.resolvedPath,
          host,
          port,
          pairingCode,
        );
        await refreshAll(false);
        return msg;
      },
      connectWireless: async (host, port) => {
        if (!latestDeps.adb.found || !latestDeps.adb.resolvedPath) {
          throw new Error('adb binary missing.');
        }
        const msg = await adbService.connectWireless(latestDeps.adb.resolvedPath, host, port);
        await refreshAll(false);
        return msg;
      },
      disconnectWireless: async (endpoint) => {
        if (!latestDeps.adb.found || !latestDeps.adb.resolvedPath) {
          throw new Error('adb binary missing.');
        }
        const msg = await adbService.disconnectWireless(latestDeps.adb.resolvedPath, endpoint);
        await refreshAll(false);
        return msg;
      },
      startSession: async (deviceKey, preferredTransport, explicitBounds) => {
        await refreshAll(true);
        const device = latestDevices.find((d) => d.deviceKey === deviceKey);
        if (!device) {
          throw new Error(`Device ${deviceKey} is not currently connected.`);
        }
        const bounds = explicitBounds ?? computeAutoWindowBounds(device);
        return scrcpyManager.startSession(device, preferredTransport, bounds);
      },
      stopSession: async (deviceKey) => {
        await scrcpyManager.stopSession(deviceKey);
      },
      restartSession: async (deviceKey, preferredTransport) => {
        await refreshAll(true);
        const device = latestDevices.find((d) => d.deviceKey === deviceKey);
        if (!device) {
          throw new Error(`Device ${deviceKey} is not currently connected.`);
        }
        return scrcpyManager.restartSession(device, preferredTransport);
      },
      arrangeWorkspaces: async (layout) => {
        const updated = settingsStore.update({ workspaceLayout: layout });
        scrcpyManager.updateCurrentSettings(updated);
        const activeSessions = scrcpyManager
          .listSessions()
          .filter(
            (s) =>
              s.state === 'running' || s.state === 'starting' || s.state === 'reconnecting',
          );
        if (activeSessions.length === 0) {
          broadcastSnapshot();
          return `Saved workspace layout (${layout}). Newly launched windows will use this placement.`;
        }
        await Promise.all(
          activeSessions.map(async (sess, index) => {
            const dev = latestDevices.find((d) => d.deviceKey === sess.deviceKey);
            if (!dev) return;
            const bounds = computeAutoWindowBounds(dev, index, activeSessions.length);
            await scrcpyManager.restartSession(dev, sess.transportKind, bounds);
          }),
        );
        broadcastSnapshot();
        return `Arranged ${activeSessions.length} active TouchBridge window(s) cleanly in ${layout.replace('_', ' ')} layout.`;
      },
      updateSettings: async (nextValidated) => {
        const updated = settingsStore.update(nextValidated);
        applyThemeToNative(updated.themeMode);
        scrcpyManager.updateCurrentSettings(updated);
        latestDeps = await checkDesktopDependencies(updated);
        broadcastSnapshot();
        return updated;
      },
      getCurrentSettings: () => settingsStore.getSettings(),
      clearDiagnostics: () => {
        logger.clear();
        broadcastSnapshot();
      },
      browseRemoteDir: async (deviceKey, remotePath, preferredTransport) => {
        if (!latestDeps.adb.found || !latestDeps.adb.resolvedPath) {
          throw new Error('adb binary missing.');
        }
        const { chosen } = resolveOnlineEndpoint(deviceKey, preferredTransport);
        const listing = await adbService.listRemoteDirectory(
          latestDeps.adb.resolvedPath,
          chosen.adbSerial,
          remotePath,
        );
        return {
          deviceKey,
          ...listing,
        };
      },
      pickLocalFiles: async () => {
        if (!mainWindow || mainWindow.isDestroyed()) return [];
        const res = await dialog.showOpenDialog(mainWindow, {
          title: 'Choose files to send to Android',
          properties: ['openFile', 'multiSelections'],
        });
        return res.canceled ? [] : res.filePaths;
      },
      pickLocalDir: async () => {
        if (!mainWindow || mainWindow.isDestroyed()) return null;
        const res = await dialog.showOpenDialog(mainWindow, {
          title: 'Choose destination folder on Mac',
          defaultPath: app.getPath('downloads'),
          properties: ['openDirectory', 'createDirectory'],
        });
        return res.canceled ? null : res.filePaths[0] ?? null;
      },
      enqueueUpload: async (deviceKey, localPaths, remoteDir, conflictPolicy, preferredTransport) => {
        const device = latestDevices.find((d) => d.deviceKey === deviceKey);
        if (!device) {
          throw new Error(`Device ${deviceKey} is not currently connected.`);
        }
        return fileTransferManager.enqueueUpload(
          device,
          localPaths,
          remoteDir,
          conflictPolicy,
          preferredTransport,
        );
      },
      enqueueDownload: async (deviceKey, remotePaths, localDir, conflictPolicy, preferredTransport) => {
        const device = latestDevices.find((d) => d.deviceKey === deviceKey);
        if (!device) {
          throw new Error(`Device ${deviceKey} is not currently connected.`);
        }
        return fileTransferManager.enqueueDownload(
          device,
          remotePaths,
          localDir,
          conflictPolicy,
          preferredTransport,
        );
      },
      resolveTransferConflict: async (jobId, resolution) => {
        await fileTransferManager.resolveConflict(jobId, resolution);
      },
      cancelTransfer: async (jobId) => {
        await fileTransferManager.cancelJob(jobId);
      },
      clearFinishedTransfers: () => {
        fileTransferManager.clearFinished();
      },
      syncMacClipboard: async (deviceKeys) => {
        if (!latestDeps.adb.found || !latestDeps.adb.resolvedPath) {
          throw new Error('adb binary missing.');
        }
        const adbPath = latestDeps.adb.resolvedPath;
        const text = await clipboard.readText();
        if (!text || !text.trim()) {
          throw new Error('Mac clipboard currently has no text.');
        }
        const targets = deviceKeys.map((k) => resolveOnlineEndpoint(k));
        await Promise.all(
          targets.map(({ chosen }) => adbService.sendInputText(adbPath, chosen.adbSerial, text)),
        );
        const cleanedLen = text.trim().length;
        lastClipboardSha256 = crypto.createHash('sha256').update(text).digest('hex');
        clipboardSyncMeta = {
          ...clipboardSyncMeta,
          lastSyncedAtIso: new Date().toISOString(),
          lastSyncedCharCount: cleanedLen,
          lastSyncedTargetCount: targets.length,
        };
        logger.info('adb', `Pushed Mac clipboard (${cleanedLen} chars) to ${targets.length} device(s).`);
        broadcastSnapshot();
        return `Pushed ${cleanedLen} clipboard character(s) to ${targets.length} Android device(s).`;
      },
      setClipboardSync: async (enabled, targetDeviceKeys) => {
        settingsStore.update({ autoClipboardSync: enabled });
        clipboardTargetDeviceKeys = [...targetDeviceKeys];
        if (enabled) {
          const cur = (await clipboard.readText()) || '';
          lastClipboardSha256 = cur ? crypto.createHash('sha256').update(cur).digest('hex') : '';
          logger.info(
            'app',
            `Opt-in clipboard auto-sync enabled for ${targetDeviceKeys.length} target(s).`,
          );
        } else {
          logger.info('app', 'Clipboard auto-sync disabled.');
        }
        broadcastSnapshot();
        return currentClipboardSyncStatus();
      },
      sendUniversalText: async (deviceKeys, text) => {
        if (!latestDeps.adb.found || !latestDeps.adb.resolvedPath) {
          throw new Error('adb binary missing.');
        }
        const adbPath = latestDeps.adb.resolvedPath;
        const targets = deviceKeys.map((k) => resolveOnlineEndpoint(k));
        await Promise.all(
          targets.map(({ chosen }) => adbService.sendInputText(adbPath, chosen.adbSerial, text)),
        );
        logger.info('adb', `Sent universal text (${text.length} chars) to ${targets.length} device(s).`);
        return `Typed text on ${targets.length} Android device(s).`;
      },
      sendUniversalKey: async (deviceKeys, action) => {
        if (!latestDeps.adb.found || !latestDeps.adb.resolvedPath) {
          throw new Error('adb binary missing.');
        }
        const adbPath = latestDeps.adb.resolvedPath;
        const targets = deviceKeys.map((k) => resolveOnlineEndpoint(k));
        await Promise.all(
          targets.map(({ chosen }) => adbService.sendKeyEvent(adbPath, chosen.adbSerial, action)),
        );
        logger.info('adb', `Sent ${action} to ${targets.length} device(s).`);
        return `Dispatched ${action} to ${targets.length} device(s).`;
      },
      applyWorkspaceProfile: async (profileId) => {
        const spec = WORKSPACE_PROFILES.find((p) => p.id === profileId);
        if (!spec) {
          throw new Error('Unknown workspace profile.');
        }
        const updated = settingsStore.update(spec.patch);
        applyThemeToNative(updated.themeMode);
        scrcpyManager.updateCurrentSettings(updated);
        const activeSessions = scrcpyManager
          .listSessions()
          .filter(
            (s) =>
              s.state === 'running' || s.state === 'starting' || s.state === 'reconnecting',
          );
        await Promise.all(
          activeSessions.map(async (sess, idx) => {
            const dev = latestDevices.find((d) => d.deviceKey === sess.deviceKey);
            if (!dev) return;
            const bounds = computeAutoWindowBounds(dev, idx, activeSessions.length);
            await scrcpyManager.restartSession(dev, sess.transportKind, bounds);
          }),
        );
        broadcastSnapshot();
        return `Applied workspace profile "${spec.name}".`;
      },
    },
    logger,
  );
}

app.whenReady().then(async () => {
  logger.info('app', 'TouchBridge macOS Live Workspace initializing.');
  wireServicesAndIpc();
  await createMainWindow();
  await refreshAll(true);

  pollTimer = setInterval(() => {
    if (pollBusy || cleanupInProgress) return;
    pollBusy = true;
    void refreshAll(false).finally(() => {
      pollBusy = false;
    });
  }, 3000);

  clipboardTimer = setInterval(() => {
    void (async () => {
      if (cleanupInProgress) return;
      const settings = settingsStore.getSettings();
      if (!settings.autoClipboardSync || clipboardTargetDeviceKeys.length === 0) return;
      if (!latestDeps.adb.found || !latestDeps.adb.resolvedPath) return;
      const adbPath = latestDeps.adb.resolvedPath;
      const text = await clipboard.readText();
      if (!text || !text.trim() || text.trim().length > 512 || hasNonPrintableAscii(text.trim())) {
        return;
      }
      const digest = crypto.createHash('sha256').update(text).digest('hex');
      if (digest === lastClipboardSha256) return;
      lastClipboardSha256 = digest;
      const targets = clipboardTargetDeviceKeys
        .map((k) => latestDevices.find((d) => d.deviceKey === k))
        .filter((d): d is PhysicalDeviceRecord => Boolean(d && d.primaryState === 'device'));
      if (targets.length === 0) return;
      await Promise.all(
        targets.map((d) =>
          adbService.sendInputText(adbPath, d.primaryAdbSerial, text).catch(() => undefined),
        ),
      );
      clipboardSyncMeta = {
        ...clipboardSyncMeta,
        lastSyncedAtIso: new Date().toISOString(),
        lastSyncedCharCount: text.trim().length,
        lastSyncedTargetCount: targets.length,
      };
      logger.info(
        'adb',
        `Auto-synced Mac clipboard (${text.trim().length} chars) to ${targets.length} device(s).`,
      );
      broadcastSnapshot();
    })();
  }, 1500);

  app.on('activate', () => {
    if (BrowserWindow.getAllWindows().length === 0) {
      void createMainWindow();
    }
  });
});

app.on('before-quit', (event) => {
  if (cleanupCompleted) return;
  event.preventDefault();
  if (cleanupInProgress) return;
  cleanupInProgress = true;
  if (pollTimer) {
    clearInterval(pollTimer);
    pollTimer = null;
  }
  if (clipboardTimer) {
    clearInterval(clipboardTimer);
    clipboardTimer = null;
  }
  logger.info('app', 'Shutting down TouchBridge-owned scrcpy sessions and active file transfers...');
  void Promise.all([
    scrcpyManager.stopAll().catch(() => undefined),
    fileTransferManager.stopAll().catch(() => undefined),
  ])
    .finally(() => {
      cleanupCompleted = true;
      app.quit();
    });
});

app.on('window-all-closed', () => {
  app.quit();
});
