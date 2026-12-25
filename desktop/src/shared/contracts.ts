export type ThemeMode = 'dark' | 'light' | 'system';

export type TransportKind = 'usb' | 'wifi';

export type AdbConnectionState =
  | 'device'
  | 'unauthorized'
  | 'offline'
  | 'recovery'
  | 'sideload'
  | 'authorizing'
  | 'unknown';

export type QualityPresetId = 'ultra' | 'balanced' | 'low_bandwidth' | 'custom';

export type InputControlMode = 'sdk' | 'uhid';

export type OrientationLock = 'auto' | '0' | '90' | '180' | '270';

export type WorkspaceLayoutMode =
  | 'side_by_side'
  | 'focus_primary'
  | 'grid'
  | 'cascade'
  | 'default';

export type UniversalInputAction =
  | 'BACK'
  | 'HOME'
  | 'RECENTS'
  | 'WAKE_SCREEN'
  | 'VOLUME_UP'
  | 'VOLUME_DOWN'
  | 'VOLUME_MUTE'
  | 'MEDIA_PLAY_PAUSE'
  | 'MEDIA_NEXT'
  | 'MEDIA_PREVIOUS';

export interface WorkspaceProfileSpec {
  id: 'dual_uhid_work' | 'wifi_low_bw' | 'presenter_safe';
  name: string;
  description: string;
  patch: Partial<DesktopSettings>;
}

export const WORKSPACE_PROFILES: readonly WorkspaceProfileSpec[] = [
  {
    id: 'dual_uhid_work',
    name: 'Dual Workstation (HID)',
    description: 'Balanced 720p/60fps, physical HID keyboard/mouse, side-by-side tiling.',
    patch: {
      qualityPreset: 'balanced',
      inputMode: 'uhid',
      viewOnly: false,
      alwaysOnTop: false,
      workspaceLayout: 'side_by_side',
    },
  },
  {
    id: 'wifi_low_bw',
    name: 'Resilient Campus Wi-Fi',
    description: '1024px / 4 Mbps / 30fps with audio & grid tiling for multi-device wireless stability.',
    patch: {
      qualityPreset: 'low_bandwidth',
      inputMode: 'sdk',
      viewOnly: false,
      workspaceLayout: 'grid',
    },
  },
  {
    id: 'presenter_safe',
    name: 'Presenter View-Only',
    description: 'Disables remote input (--no-control), pins floating window on top, Focus Primary layout.',
    patch: {
      qualityPreset: 'balanced',
      viewOnly: true,
      alwaysOnTop: true,
      workspaceLayout: 'focus_primary',
    },
  },
] as const;

export interface QualityPresetSpec {
  id: Exclude<QualityPresetId, 'custom'>;
  label: string;
  description: string;
  maxSize: number;
  videoBitRateMbps: number;
  maxFps: number;
}

export const QUALITY_PRESETS: readonly QualityPresetSpec[] = [
  {
    id: 'ultra',
    label: 'Ultra / Native',
    description: 'Native resolution, 16 Mbps, up to 60 fps (recommended over USB)',
    maxSize: 0,
    videoBitRateMbps: 16,
    maxFps: 60,
  },
  {
    id: 'balanced',
    label: 'Balanced',
    description: 'Max 1600 px, 8 Mbps, 60 fps (great for USB & strong 5 GHz Wi-Fi)',
    maxSize: 1600,
    videoBitRateMbps: 8,
    maxFps: 60,
  },
  {
    id: 'low_bandwidth',
    label: 'Low Bandwidth (Wi-Fi)',
    description: 'Max 1024 px, 4 Mbps, 30 fps (resilient on congested campus Wi-Fi)',
    maxSize: 1024,
    videoBitRateMbps: 4,
    maxFps: 30,
  },
] as const;

export interface DesktopSettings {
  themeMode: ThemeMode;
  qualityPreset: QualityPresetId;
  maxSize: number;
  videoBitRateMbps: number;
  maxFps: number;
  viewOnly: boolean;
  alwaysOnTop: boolean;
  inputMode: InputControlMode;
  enableAudio: boolean;
  stayAwake: boolean;
  turnScreenOff: boolean;
  orientationLock: OrientationLock;
  printFps: boolean;
  autoReconnect: boolean;
  autoClipboardSync: boolean;
  workspaceLayout: WorkspaceLayoutMode;
  customAdbPath: string;
  customScrcpyPath: string;
}

export const DEFAULT_DESKTOP_SETTINGS: DesktopSettings = {
  themeMode: 'dark',
  qualityPreset: 'balanced',
  maxSize: 1600,
  videoBitRateMbps: 8,
  maxFps: 60,
  viewOnly: false,
  alwaysOnTop: false,
  inputMode: 'sdk',
  enableAudio: true,
  stayAwake: true,
  turnScreenOff: false,
  orientationLock: 'auto',
  printFps: true,
  autoReconnect: true,
  autoClipboardSync: false,
  workspaceLayout: 'side_by_side',
  customAdbPath: '',
  customScrcpyPath: '',
};

export interface BinaryStatus {
  name: 'adb' | 'scrcpy';
  found: boolean;
  resolvedPath: string | null;
  version: string | null;
  error: string | null;
  source: 'custom' | 'path' | 'standard' | 'missing';
}

export interface DependencyCheckResult {
  adb: BinaryStatus;
  scrcpy: BinaryStatus;
  ready: boolean;
  platform: string;
  arch: string;
  osRelease: string;
}

export interface RawAdbDeviceLine {
  adbSerial: string;
  state: AdbConnectionState;
  usbPortInfo: string | null;
  product: string | null;
  model: string | null;
  deviceCode: string | null;
  transportId: string | null;
  transportKind: TransportKind;
  wirelessEndpoint: string | null;
  rawLine: string;
}

export interface TransportEndpoint {
  adbSerial: string;
  transportKind: TransportKind;
  state: AdbConnectionState;
  transportId: string | null;
  usbPortInfo: string | null;
  wirelessEndpoint: string | null;
}

export interface PhysicalDeviceRecord {
  deviceKey: string;
  hardwareSerial: string | null;
  displayName: string;
  manufacturer: string;
  model: string;
  androidVersion: string;
  sdkInt: number | null;
  displayResolution: string | null;
  primaryAdbSerial: string;
  primaryState: AdbConnectionState;
  transports: TransportEndpoint[];
  duplicateTransportsDetected: boolean;
  lastWirelessEndpoint: string | null;
  needsAuthorization: boolean;
  isOffline: boolean;
  actionableHint: string | null;
}

export interface MdnsDiscoveredEndpoint {
  serviceName: string;
  regType: string;
  hostPort: string;
}

export type SessionLifecycleState =
  | 'starting'
  | 'running'
  | 'restarting'
  | 'reconnecting'
  | 'stopped'
  | 'error';

export interface WindowPlacementBounds {
  x: number;
  y: number;
  width: number;
  height: number;
}

export interface LiveSessionSummary {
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
  restartRequiredForPendingSettings: boolean;
  recentLogs: string[];
}

export type TransferDirection = 'upload' | 'download';

export type TransferConflictPolicy = 'ask' | 'rename' | 'overwrite' | 'skip';

export type TransferConflictResolution = 'overwrite' | 'rename' | 'skip' | 'cancel';

export type TransferJobState =
  | 'queued'
  | 'conflict_pending'
  | 'transferring'
  | 'verifying'
  | 'completed'
  | 'cancelled'
  | 'skipped'
  | 'failed';

export interface RemoteBrowseEntry {
  name: string;
  fullPath: string;
  isDirectory: boolean;
  sizeBytes: number | null;
  modifiedText: string;
}

export interface RemoteDirectoryListing {
  deviceKey: string;
  adbSerial: string;
  currentPath: string;
  parentPath: string | null;
  entries: RemoteBrowseEntry[];
}

export interface TransferJobRecord {
  jobId: string;
  deviceKey: string;
  adbSerial: string;
  transportKind: TransportKind;
  deviceName: string;
  direction: TransferDirection;
  localPath: string;
  remotePath: string;
  fileName: string;
  bytesTransferred: number;
  totalBytes: number;
  progressPercent: number;
  localSha256: string | null;
  remoteSha256: string | null;
  sha256Verified: boolean;
  state: TransferJobState;
  conflictPolicy: TransferConflictPolicy;
  conflictReason: string | null;
  errorMessage: string | null;
  createdAtIso: string;
  finishedAtIso: string | null;
}

export interface DiagnosticLogEntry {
  id: string;
  timestampIso: string;
  level: 'info' | 'warn' | 'error';
  category: 'app' | 'adb' | 'scrcpy' | 'ipc' | 'security' | 'transfer';
  message: string;
}

export interface PairWirelessRequest {
  host: string;
  port: number;
  pairingCode: string;
}

export interface ConnectWirelessRequest {
  host: string;
  port: number;
}

export interface DisconnectWirelessRequest {
  endpoint: string;
}

export interface StartSessionRequest {
  deviceKey: string;
  preferredTransport?: TransportKind;
  windowBounds?: WindowPlacementBounds;
}

export interface StopSessionRequest {
  deviceKey: string;
}

export interface RestartSessionRequest {
  deviceKey: string;
  preferredTransport?: TransportKind;
}

export interface ArrangeWorkspaceRequest {
  layout: WorkspaceLayoutMode;
}

export interface BrowseRemoteDirRequest {
  deviceKey: string;
  preferredTransport?: TransportKind;
  remotePath: string;
}

export interface EnqueueUploadRequest {
  deviceKey: string;
  preferredTransport?: TransportKind;
  localPaths: string[];
  remoteDir: string;
  conflictPolicy: TransferConflictPolicy;
}

export interface EnqueueDownloadRequest {
  deviceKey: string;
  preferredTransport?: TransportKind;
  remotePaths: string[];
  localDir: string;
  conflictPolicy: TransferConflictPolicy;
}

export interface ResolveTransferConflictRequest {
  jobId: string;
  resolution: TransferConflictResolution;
}

export interface CancelTransferRequest {
  jobId: string;
}

export interface UniversalTextRequest {
  deviceKeys: string[];
  text: string;
}

export interface UniversalKeyRequest {
  deviceKeys: string[];
  action: UniversalInputAction;
}

export interface SyncClipboardRequest {
  deviceKeys: string[];
}

export interface SetClipboardSyncRequest {
  enabled: boolean;
  targetDeviceKeys: string[];
}

export interface ApplyWorkspaceProfileRequest {
  profileId: WorkspaceProfileSpec['id'];
}

export interface ClipboardSyncStatus {
  autoSyncEnabled: boolean;
  targetDeviceKeys: string[];
  lastSyncedAtIso: string | null;
  lastSyncedCharCount: number;
  lastSyncedTargetCount: number;
  platformNote: string;
}

export interface OperationResult<T = void> {
  ok: boolean;
  message: string;
  data?: T;
}

export interface WorkspaceSnapshot {
  dependencies: DependencyCheckResult;
  devices: PhysicalDeviceRecord[];
  mdnsEndpoints: MdnsDiscoveredEndpoint[];
  sessions: LiveSessionSummary[];
  transfers: TransferJobRecord[];
  clipboardSync: ClipboardSyncStatus;
  defaultDownloadDir: string;
  settings: DesktopSettings;
  diagnostics: DiagnosticLogEntry[];
  lastRefreshedAtIso: string;
  isPollingPaused: boolean;
}

export const IPC_CHANNELS = {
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

export interface DesktopBridgeApi {
  getSnapshot: () => Promise<WorkspaceSnapshot>;
  refreshDevices: () => Promise<OperationResult<WorkspaceSnapshot>>;
  pairWireless: (req: PairWirelessRequest) => Promise<OperationResult<string>>;
  connectWireless: (req: ConnectWirelessRequest) => Promise<OperationResult<string>>;
  disconnectWireless: (req: DisconnectWirelessRequest) => Promise<OperationResult<string>>;
  startSession: (req: StartSessionRequest) => Promise<OperationResult<LiveSessionSummary>>;
  stopSession: (req: StopSessionRequest) => Promise<OperationResult<void>>;
  restartSession: (req: RestartSessionRequest) => Promise<OperationResult<LiveSessionSummary>>;
  arrangeWorkspaces: (req: ArrangeWorkspaceRequest) => Promise<OperationResult<string>>;
  updateSettings: (partial: Partial<DesktopSettings>) => Promise<OperationResult<DesktopSettings>>;
  clearDiagnostics: () => Promise<OperationResult<void>>;
  browseRemoteDir: (
    req: BrowseRemoteDirRequest,
  ) => Promise<OperationResult<RemoteDirectoryListing>>;
  pickLocalFiles: () => Promise<OperationResult<string[]>>;
  pickLocalDir: () => Promise<OperationResult<string | null>>;
  enqueueUpload: (req: EnqueueUploadRequest) => Promise<OperationResult<TransferJobRecord[]>>;
  enqueueDownload: (req: EnqueueDownloadRequest) => Promise<OperationResult<TransferJobRecord[]>>;
  resolveTransferConflict: (
    req: ResolveTransferConflictRequest,
  ) => Promise<OperationResult<void>>;
  cancelTransfer: (req: CancelTransferRequest) => Promise<OperationResult<void>>;
  clearFinishedTransfers: () => Promise<OperationResult<void>>;
  syncMacClipboard: (req: SyncClipboardRequest) => Promise<OperationResult<string>>;
  setClipboardSync: (req: SetClipboardSyncRequest) => Promise<OperationResult<ClipboardSyncStatus>>;
  sendUniversalText: (req: UniversalTextRequest) => Promise<OperationResult<string>>;
  sendUniversalKey: (req: UniversalKeyRequest) => Promise<OperationResult<string>>;
  applyWorkspaceProfile: (req: ApplyWorkspaceProfileRequest) => Promise<OperationResult<string>>;
  getDroppedFilePaths: (files: File[]) => string[];
  onSnapshotChanged: (listener: (snapshot: WorkspaceSnapshot) => void) => () => void;
}
