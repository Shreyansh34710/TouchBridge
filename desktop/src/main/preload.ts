import { contextBridge, ipcRenderer, IpcRendererEvent, webUtils } from 'electron';
import type {
  ApplyWorkspaceProfileRequest,
  ArrangeWorkspaceRequest,
  BrowseRemoteDirRequest,
  CancelTransferRequest,
  ClipboardSyncStatus,
  ConnectWirelessRequest,
  DesktopBridgeApi,
  DesktopSettings,
  DisconnectWirelessRequest,
  EnqueueDownloadRequest,
  EnqueueUploadRequest,
  LiveSessionSummary,
  OperationResult,
  PairWirelessRequest,
  RemoteDirectoryListing,
  ResolveTransferConflictRequest,
  RestartSessionRequest,
  SetClipboardSyncRequest,
  StartSessionRequest,
  StopSessionRequest,
  SyncClipboardRequest,
  TransferJobRecord,
  UniversalKeyRequest,
  UniversalTextRequest,
  WorkspaceSnapshot,
} from '../shared/contracts';

// Sandbox mode only exposes Electron primitives at runtime; avoid relative CommonJS `require()`
// by keeping channel literals self-contained here (verified against `IPC_CHANNELS` in unit tests).
const CHANNELS = {
  GET_SNAPSHOT: 'tb:get-snapshot',
  REFRESH_DEVICES: 'tb:refresh-devices',
  PAIR_WIRELESS: 'tb:pair-wireless',
  CONNECT_WIRELESS: 'tb:connect-wireless',
  DISCONNECT_WIRELESS: 'tb:disconnect-wireless',
  START_SESSION: 'tb:start-session',
  STOP_SESSION: 'tb:stop-session',
  RESTART_SESSION: 'tb:restart-session',
  ARRANGE_WORKSPACES: 'tb:arrange-workspaces',
  UPDATE_SETTINGS: 'tb:update-settings',
  CLEAR_DIAGNOSTICS: 'tb:clear-diagnostics',
  BROWSE_REMOTE_DIR: 'tb:browse-remote-dir',
  PICK_LOCAL_FILES: 'tb:pick-local-files',
  PICK_LOCAL_DIR: 'tb:pick-local-dir',
  ENQUEUE_UPLOAD: 'tb:enqueue-upload',
  ENQUEUE_DOWNLOAD: 'tb:enqueue-download',
  RESOLVE_TRANSFER_CONFLICT: 'tb:resolve-transfer-conflict',
  CANCEL_TRANSFER: 'tb:cancel-transfer',
  CLEAR_FINISHED_TRANSFERS: 'tb:clear-finished-transfers',
  SYNC_MAC_CLIPBOARD: 'tb:sync-mac-clipboard',
  SET_CLIPBOARD_SYNC: 'tb:set-clipboard-sync',
  SEND_UNIVERSAL_TEXT: 'tb:send-universal-text',
  SEND_UNIVERSAL_KEY: 'tb:send-universal-key',
  APPLY_WORKSPACE_PROFILE: 'tb:apply-workspace-profile',
  SNAPSHOT_EVENT: 'tb:snapshot-event',
} as const;

const api: DesktopBridgeApi = {
  getSnapshot: (): Promise<WorkspaceSnapshot> => ipcRenderer.invoke(CHANNELS.GET_SNAPSHOT),
  refreshDevices: (): Promise<OperationResult<WorkspaceSnapshot>> =>
    ipcRenderer.invoke(CHANNELS.REFRESH_DEVICES),
  pairWireless: (req: PairWirelessRequest): Promise<OperationResult<string>> =>
    ipcRenderer.invoke(CHANNELS.PAIR_WIRELESS, req),
  connectWireless: (req: ConnectWirelessRequest): Promise<OperationResult<string>> =>
    ipcRenderer.invoke(CHANNELS.CONNECT_WIRELESS, req),
  disconnectWireless: (req: DisconnectWirelessRequest): Promise<OperationResult<string>> =>
    ipcRenderer.invoke(CHANNELS.DISCONNECT_WIRELESS, req),
  startSession: (req: StartSessionRequest): Promise<OperationResult<LiveSessionSummary>> =>
    ipcRenderer.invoke(CHANNELS.START_SESSION, req),
  stopSession: (req: StopSessionRequest): Promise<OperationResult<void>> =>
    ipcRenderer.invoke(CHANNELS.STOP_SESSION, req),
  restartSession: (req: RestartSessionRequest): Promise<OperationResult<LiveSessionSummary>> =>
    ipcRenderer.invoke(CHANNELS.RESTART_SESSION, req),
  arrangeWorkspaces: (req: ArrangeWorkspaceRequest): Promise<OperationResult<string>> =>
    ipcRenderer.invoke(CHANNELS.ARRANGE_WORKSPACES, req),
  updateSettings: (
    partial: Partial<DesktopSettings>,
  ): Promise<OperationResult<DesktopSettings>> => ipcRenderer.invoke(CHANNELS.UPDATE_SETTINGS, partial),
  clearDiagnostics: (): Promise<OperationResult<void>> =>
    ipcRenderer.invoke(CHANNELS.CLEAR_DIAGNOSTICS),
  browseRemoteDir: (
    req: BrowseRemoteDirRequest,
  ): Promise<OperationResult<RemoteDirectoryListing>> =>
    ipcRenderer.invoke(CHANNELS.BROWSE_REMOTE_DIR, req),
  pickLocalFiles: (): Promise<OperationResult<string[]>> =>
    ipcRenderer.invoke(CHANNELS.PICK_LOCAL_FILES),
  pickLocalDir: (): Promise<OperationResult<string | null>> =>
    ipcRenderer.invoke(CHANNELS.PICK_LOCAL_DIR),
  enqueueUpload: (req: EnqueueUploadRequest): Promise<OperationResult<TransferJobRecord[]>> =>
    ipcRenderer.invoke(CHANNELS.ENQUEUE_UPLOAD, req),
  enqueueDownload: (req: EnqueueDownloadRequest): Promise<OperationResult<TransferJobRecord[]>> =>
    ipcRenderer.invoke(CHANNELS.ENQUEUE_DOWNLOAD, req),
  resolveTransferConflict: (
    req: ResolveTransferConflictRequest,
  ): Promise<OperationResult<void>> =>
    ipcRenderer.invoke(CHANNELS.RESOLVE_TRANSFER_CONFLICT, req),
  cancelTransfer: (req: CancelTransferRequest): Promise<OperationResult<void>> =>
    ipcRenderer.invoke(CHANNELS.CANCEL_TRANSFER, req),
  clearFinishedTransfers: (): Promise<OperationResult<void>> =>
    ipcRenderer.invoke(CHANNELS.CLEAR_FINISHED_TRANSFERS),
  syncMacClipboard: (req: SyncClipboardRequest): Promise<OperationResult<string>> =>
    ipcRenderer.invoke(CHANNELS.SYNC_MAC_CLIPBOARD, req),
  setClipboardSync: (
    req: SetClipboardSyncRequest,
  ): Promise<OperationResult<ClipboardSyncStatus>> =>
    ipcRenderer.invoke(CHANNELS.SET_CLIPBOARD_SYNC, req),
  sendUniversalText: (req: UniversalTextRequest): Promise<OperationResult<string>> =>
    ipcRenderer.invoke(CHANNELS.SEND_UNIVERSAL_TEXT, req),
  sendUniversalKey: (req: UniversalKeyRequest): Promise<OperationResult<string>> =>
    ipcRenderer.invoke(CHANNELS.SEND_UNIVERSAL_KEY, req),
  applyWorkspaceProfile: (req: ApplyWorkspaceProfileRequest): Promise<OperationResult<string>> =>
    ipcRenderer.invoke(CHANNELS.APPLY_WORKSPACE_PROFILE, req),
  getDroppedFilePaths: (files: File[]): string[] => {
    const out: string[] = [];
    for (const f of files) {
      try {
        const p = webUtils.getPathForFile(f);
        if (p) out.push(p);
      } catch {
        // Ignore non-native file handles.
      }
    }
    return out;
  },
  onSnapshotChanged: (listener: (snapshot: WorkspaceSnapshot) => void): (() => void) => {
    const handler = (_event: IpcRendererEvent, snapshot: WorkspaceSnapshot) => {
      listener(snapshot);
    };
    ipcRenderer.on(CHANNELS.SNAPSHOT_EVENT, handler);
    return () => {
      ipcRenderer.removeListener(CHANNELS.SNAPSHOT_EVENT, handler);
    };
  },
};

contextBridge.exposeInMainWorld('touchbridgeDesktop', api);
