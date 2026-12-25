import {
  ClipboardSyncStatus,
  DesktopSettings,
  IPC_CHANNELS,
  LiveSessionSummary,
  OperationResult,
  RemoteDirectoryListing,
  TransferConflictPolicy,
  TransferConflictResolution,
  TransferJobRecord,
  TransportKind,
  UniversalInputAction,
  WorkspaceLayoutMode,
  WorkspaceProfileSpec,
  WorkspaceSnapshot,
} from '../shared/contracts';
import {
  sanitizeDesktopSettings,
  validateApplyWorkspaceProfileRequest,
  validateArrangeWorkspaceRequest,
  validateBrowseRemoteDirRequest,
  validateCancelTransferRequest,
  validateConnectWirelessRequest,
  validateDisconnectWirelessRequest,
  validateEnqueueDownloadRequest,
  validateEnqueueUploadRequest,
  validatePairWirelessRequest,
  validateResolveTransferConflictRequest,
  validateRestartSessionRequest,
  validateSetClipboardSyncRequest,
  validateStartSessionRequest,
  validateStopSessionRequest,
  validateSyncClipboardRequest,
  validateUniversalKeyRequest,
  validateUniversalTextRequest,
} from '../shared/validation';
import { DiagnosticsLogger } from './diagnosticsLogger';

export interface IpcRegistrar {
  handle(
    channel: string,
    listener: (event: unknown, arg?: unknown) => Promise<unknown> | unknown,
  ): void;
}

export interface DesktopControllerActions {
  getSnapshot: () => Promise<WorkspaceSnapshot>;
  refreshAll: () => Promise<WorkspaceSnapshot>;
  pairWireless: (host: string, port: number, pairingCode: string) => Promise<string>;
  connectWireless: (host: string, port: number) => Promise<string>;
  disconnectWireless: (endpoint: string) => Promise<string>;
  startSession: (
    deviceKey: string,
    preferredTransport?: 'usb' | 'wifi',
    windowBounds?: { x: number; y: number; width: number; height: number },
  ) => Promise<LiveSessionSummary>;
  stopSession: (deviceKey: string) => Promise<void>;
  restartSession: (
    deviceKey: string,
    preferredTransport?: 'usb' | 'wifi',
  ) => Promise<LiveSessionSummary>;
  arrangeWorkspaces: (layout: WorkspaceLayoutMode) => Promise<string>;
  updateSettings: (nextPartial: Partial<DesktopSettings>, current: DesktopSettings) => Promise<DesktopSettings>;
  getCurrentSettings: () => DesktopSettings;
  clearDiagnostics: () => void;
  browseRemoteDir: (
    deviceKey: string,
    remotePath: string,
    preferredTransport?: TransportKind,
  ) => Promise<RemoteDirectoryListing>;
  pickLocalFiles: () => Promise<string[]>;
  pickLocalDir: () => Promise<string | null>;
  enqueueUpload: (
    deviceKey: string,
    localPaths: string[],
    remoteDir: string,
    conflictPolicy: TransferConflictPolicy,
    preferredTransport?: TransportKind,
  ) => Promise<TransferJobRecord[]>;
  enqueueDownload: (
    deviceKey: string,
    remotePaths: string[],
    localDir: string,
    conflictPolicy: TransferConflictPolicy,
    preferredTransport?: TransportKind,
  ) => Promise<TransferJobRecord[]>;
  resolveTransferConflict: (
    jobId: string,
    resolution: TransferConflictResolution,
  ) => Promise<void>;
  cancelTransfer: (jobId: string) => Promise<void>;
  clearFinishedTransfers: () => void;
  syncMacClipboard: (deviceKeys: string[]) => Promise<string>;
  setClipboardSync: (enabled: boolean, targetDeviceKeys: string[]) => Promise<ClipboardSyncStatus>;
  sendUniversalText: (deviceKeys: string[], text: string) => Promise<string>;
  sendUniversalKey: (deviceKeys: string[], action: UniversalInputAction) => Promise<string>;
  applyWorkspaceProfile: (profileId: WorkspaceProfileSpec['id']) => Promise<string>;
}

export function registerValidatedIpcHandlers(
  ipcMain: IpcRegistrar,
  actions: DesktopControllerActions,
  logger: DiagnosticsLogger,
): void {
  const safeInvoke = async <T>(
    channel: string,
    fn: () => Promise<T>,
  ): Promise<OperationResult<T>> => {
    try {
      const data = await fn();
      return { ok: true, message: 'OK', data };
    } catch (err) {
      const msg = err instanceof Error ? err.message : String(err);
      logger.warn('ipc', `${channel} rejected: ${msg}`);
      return { ok: false, message: msg };
    }
  };

  ipcMain.handle(IPC_CHANNELS.GET_SNAPSHOT, async () => {
    return actions.getSnapshot();
  });

  ipcMain.handle(IPC_CHANNELS.REFRESH_DEVICES, async () => {
    return safeInvoke(IPC_CHANNELS.REFRESH_DEVICES, () => actions.refreshAll());
  });

  ipcMain.handle(IPC_CHANNELS.PAIR_WIRELESS, async (_ev, raw) => {
    return safeInvoke(IPC_CHANNELS.PAIR_WIRELESS, async () => {
      const req = validatePairWirelessRequest(raw);
      return actions.pairWireless(req.host, req.port, req.pairingCode);
    });
  });

  ipcMain.handle(IPC_CHANNELS.CONNECT_WIRELESS, async (_ev, raw) => {
    return safeInvoke(IPC_CHANNELS.CONNECT_WIRELESS, async () => {
      const req = validateConnectWirelessRequest(raw);
      return actions.connectWireless(req.host, req.port);
    });
  });

  ipcMain.handle(IPC_CHANNELS.DISCONNECT_WIRELESS, async (_ev, raw) => {
    return safeInvoke(IPC_CHANNELS.DISCONNECT_WIRELESS, async () => {
      const req = validateDisconnectWirelessRequest(raw);
      return actions.disconnectWireless(req.endpoint);
    });
  });

  ipcMain.handle(IPC_CHANNELS.START_SESSION, async (_ev, raw) => {
    return safeInvoke(IPC_CHANNELS.START_SESSION, async () => {
      const req = validateStartSessionRequest(raw);
      return actions.startSession(req.deviceKey, req.preferredTransport, req.windowBounds);
    });
  });

  ipcMain.handle(IPC_CHANNELS.STOP_SESSION, async (_ev, raw) => {
    return safeInvoke(IPC_CHANNELS.STOP_SESSION, async () => {
      const req = validateStopSessionRequest(raw);
      await actions.stopSession(req.deviceKey);
    });
  });

  ipcMain.handle(IPC_CHANNELS.RESTART_SESSION, async (_ev, raw) => {
    return safeInvoke(IPC_CHANNELS.RESTART_SESSION, async () => {
      const req = validateRestartSessionRequest(raw);
      return actions.restartSession(req.deviceKey, req.preferredTransport);
    });
  });

  ipcMain.handle(IPC_CHANNELS.ARRANGE_WORKSPACES, async (_ev, raw) => {
    return safeInvoke(IPC_CHANNELS.ARRANGE_WORKSPACES, async () => {
      const req = validateArrangeWorkspaceRequest(raw);
      return actions.arrangeWorkspaces(req.layout);
    });
  });

  ipcMain.handle(IPC_CHANNELS.UPDATE_SETTINGS, async (_ev, raw) => {
    return safeInvoke(IPC_CHANNELS.UPDATE_SETTINGS, async () => {
      const current = actions.getCurrentSettings();
      const validated = sanitizeDesktopSettings(raw, current);
      return actions.updateSettings(validated, current);
    });
  });

  ipcMain.handle(IPC_CHANNELS.CLEAR_DIAGNOSTICS, async () => {
    return safeInvoke(IPC_CHANNELS.CLEAR_DIAGNOSTICS, async () => {
      actions.clearDiagnostics();
    });
  });

  ipcMain.handle(IPC_CHANNELS.BROWSE_REMOTE_DIR, async (_ev, raw) => {
    return safeInvoke(IPC_CHANNELS.BROWSE_REMOTE_DIR, async () => {
      const req = validateBrowseRemoteDirRequest(raw);
      return actions.browseRemoteDir(req.deviceKey, req.remotePath, req.preferredTransport);
    });
  });

  ipcMain.handle(IPC_CHANNELS.PICK_LOCAL_FILES, async () => {
    return safeInvoke(IPC_CHANNELS.PICK_LOCAL_FILES, () => actions.pickLocalFiles());
  });

  ipcMain.handle(IPC_CHANNELS.PICK_LOCAL_DIR, async () => {
    return safeInvoke(IPC_CHANNELS.PICK_LOCAL_DIR, () => actions.pickLocalDir());
  });

  ipcMain.handle(IPC_CHANNELS.ENQUEUE_UPLOAD, async (_ev, raw) => {
    return safeInvoke(IPC_CHANNELS.ENQUEUE_UPLOAD, async () => {
      const req = validateEnqueueUploadRequest(raw);
      return actions.enqueueUpload(
        req.deviceKey,
        req.localPaths,
        req.remoteDir,
        req.conflictPolicy,
        req.preferredTransport,
      );
    });
  });

  ipcMain.handle(IPC_CHANNELS.ENQUEUE_DOWNLOAD, async (_ev, raw) => {
    return safeInvoke(IPC_CHANNELS.ENQUEUE_DOWNLOAD, async () => {
      const req = validateEnqueueDownloadRequest(raw);
      return actions.enqueueDownload(
        req.deviceKey,
        req.remotePaths,
        req.localDir,
        req.conflictPolicy,
        req.preferredTransport,
      );
    });
  });

  ipcMain.handle(IPC_CHANNELS.RESOLVE_TRANSFER_CONFLICT, async (_ev, raw) => {
    return safeInvoke(IPC_CHANNELS.RESOLVE_TRANSFER_CONFLICT, async () => {
      const req = validateResolveTransferConflictRequest(raw);
      await actions.resolveTransferConflict(req.jobId, req.resolution);
    });
  });

  ipcMain.handle(IPC_CHANNELS.CANCEL_TRANSFER, async (_ev, raw) => {
    return safeInvoke(IPC_CHANNELS.CANCEL_TRANSFER, async () => {
      const req = validateCancelTransferRequest(raw);
      await actions.cancelTransfer(req.jobId);
    });
  });

  ipcMain.handle(IPC_CHANNELS.CLEAR_FINISHED_TRANSFERS, async () => {
    return safeInvoke(IPC_CHANNELS.CLEAR_FINISHED_TRANSFERS, async () => {
      actions.clearFinishedTransfers();
    });
  });

  ipcMain.handle(IPC_CHANNELS.SYNC_MAC_CLIPBOARD, async (_ev, raw) => {
    return safeInvoke(IPC_CHANNELS.SYNC_MAC_CLIPBOARD, async () => {
      const req = validateSyncClipboardRequest(raw);
      return actions.syncMacClipboard(req.deviceKeys);
    });
  });

  ipcMain.handle(IPC_CHANNELS.SET_CLIPBOARD_SYNC, async (_ev, raw) => {
    return safeInvoke(IPC_CHANNELS.SET_CLIPBOARD_SYNC, async () => {
      const req = validateSetClipboardSyncRequest(raw);
      return actions.setClipboardSync(req.enabled, req.targetDeviceKeys);
    });
  });

  ipcMain.handle(IPC_CHANNELS.SEND_UNIVERSAL_TEXT, async (_ev, raw) => {
    return safeInvoke(IPC_CHANNELS.SEND_UNIVERSAL_TEXT, async () => {
      const req = validateUniversalTextRequest(raw);
      return actions.sendUniversalText(req.deviceKeys, req.text);
    });
  });

  ipcMain.handle(IPC_CHANNELS.SEND_UNIVERSAL_KEY, async (_ev, raw) => {
    return safeInvoke(IPC_CHANNELS.SEND_UNIVERSAL_KEY, async () => {
      const req = validateUniversalKeyRequest(raw);
      return actions.sendUniversalKey(req.deviceKeys, req.action);
    });
  });

  ipcMain.handle(IPC_CHANNELS.APPLY_WORKSPACE_PROFILE, async (_ev, raw) => {
    return safeInvoke(IPC_CHANNELS.APPLY_WORKSPACE_PROFILE, async () => {
      const req = validateApplyWorkspaceProfileRequest(raw);
      return actions.applyWorkspaceProfile(req.profileId);
    });
  });
}
