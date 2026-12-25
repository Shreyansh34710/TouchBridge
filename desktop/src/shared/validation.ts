import path from 'node:path';
import {
  ApplyWorkspaceProfileRequest,
  ArrangeWorkspaceRequest,
  BrowseRemoteDirRequest,
  CancelTransferRequest,
  ConnectWirelessRequest,
  DEFAULT_DESKTOP_SETTINGS,
  DesktopSettings,
  DisconnectWirelessRequest,
  EnqueueDownloadRequest,
  EnqueueUploadRequest,
  InputControlMode,
  OrientationLock,
  PairWirelessRequest,
  QUALITY_PRESETS,
  QualityPresetId,
  ResolveTransferConflictRequest,
  RestartSessionRequest,
  SetClipboardSyncRequest,
  StartSessionRequest,
  StopSessionRequest,
  SyncClipboardRequest,
  ThemeMode,
  TransferConflictPolicy,
  TransferConflictResolution,
  TransportKind,
  UniversalInputAction,
  UniversalKeyRequest,
  UniversalTextRequest,
  WindowPlacementBounds,
  WORKSPACE_PROFILES,
  WorkspaceLayoutMode,
} from './contracts';

const SAFE_ADB_SERIAL_RE = /^[a-zA-Z0-9._:-]{2,128}$/;
const SAFE_HOST_RE = /^[a-zA-Z0-9.-]{1,253}$/;
const IPV4_RE =
  /^(25[0-5]|2[0-4]\d|1\d\d|[1-9]?\d)(\.(25[0-5]|2[0-4]\d|1\d\d|[1-9]?\d)){3}$/;
const PAIRING_CODE_RE = /^\d{6}$/;

export function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value);
}

export function validateAdbSerial(raw: unknown): string {
  if (typeof raw !== 'string') {
    throw new Error('ADB target serial must be a string.');
  }
  const trimmed = raw.trim();
  if (!SAFE_ADB_SERIAL_RE.test(trimmed) || trimmed.startsWith('-')) {
    throw new Error('Invalid ADB serial or endpoint format.');
  }
  return trimmed;
}

export function validateDeviceKey(raw: unknown): string {
  return validateAdbSerial(raw);
}

export function validateHost(raw: unknown): string {
  if (typeof raw !== 'string') {
    throw new Error('Host must be a string.');
  }
  const trimmed = raw.trim();
  if (!trimmed || !SAFE_HOST_RE.test(trimmed) || trimmed.startsWith('-')) {
    throw new Error('Enter a valid IPv4 address or local hostname.');
  }
  if (/^\d+\.\d+\.\d+\.\d+$/.test(trimmed) && !IPV4_RE.test(trimmed)) {
    throw new Error('IPv4 address octets must be between 0 and 255.');
  }
  return trimmed;
}

export function validatePort(raw: unknown): number {
  const num = typeof raw === 'number' ? raw : typeof raw === 'string' ? Number(raw.trim()) : NaN;
  if (!Number.isInteger(num) || num < 1 || num > 65535) {
    throw new Error('Port must be an integer between 1 and 65535.');
  }
  return num;
}

export function validatePairingCode(raw: unknown): string {
  if (typeof raw !== 'string') {
    throw new Error('Pairing code must be a 6-digit string.');
  }
  const trimmed = raw.trim();
  if (!PAIRING_CODE_RE.test(trimmed)) {
    throw new Error('Wireless debugging pairing code must be exactly 6 digits.');
  }
  return trimmed;
}

export function validateBinaryOverridePath(raw: unknown): string {
  if (typeof raw !== 'string') {
    return '';
  }
  const trimmed = raw.trim();
  if (!trimmed) {
    return '';
  }
  if (trimmed.includes('\0') || trimmed.includes('\n') || trimmed.includes('\r')) {
    throw new Error('Binary path contains invalid control characters.');
  }
  return trimmed;
}

export function validatePairWirelessRequest(raw: unknown): PairWirelessRequest {
  if (!isRecord(raw)) {
    throw new Error('Invalid pairing payload.');
  }
  return {
    host: validateHost(raw.host),
    port: validatePort(raw.port),
    pairingCode: validatePairingCode(raw.pairingCode),
  };
}

export function validateConnectWirelessRequest(raw: unknown): ConnectWirelessRequest {
  if (!isRecord(raw)) {
    throw new Error('Invalid wireless connection payload.');
  }
  return {
    host: validateHost(raw.host),
    port: validatePort(raw.port),
  };
}

export function validateDisconnectWirelessRequest(raw: unknown): DisconnectWirelessRequest {
  if (!isRecord(raw)) {
    throw new Error('Invalid wireless disconnect payload.');
  }
  const endpoint = validateAdbSerial(raw.endpoint);
  if (!endpoint.includes(':')) {
    throw new Error('Wireless disconnect expects host:port endpoint.');
  }
  const idx = endpoint.lastIndexOf(':');
  const host = validateHost(endpoint.slice(0, idx));
  const port = validatePort(endpoint.slice(idx + 1));
  return { endpoint: `${host}:${port}` };
}

function validateTransportKind(raw: unknown): TransportKind | undefined {
  if (raw === undefined) return undefined;
  if (raw === 'usb' || raw === 'wifi') return raw;
  throw new Error('Invalid transport type.');
}

function validateWindowBounds(raw: unknown): WindowPlacementBounds | undefined {
  if (raw === undefined) return undefined;
  if (!isRecord(raw)) {
    throw new Error('Invalid window placement bounds.');
  }
  const x = Number(raw.x);
  const y = Number(raw.y);
  const width = Number(raw.width);
  const height = Number(raw.height);
  if (
    !Number.isFinite(x) ||
    !Number.isFinite(y) ||
    !Number.isFinite(width) ||
    !Number.isFinite(height) ||
    width < 240 ||
    width > 6000 ||
    height < 240 ||
    height > 6000 ||
    x < -4000 ||
    x > 10000 ||
    y < -4000 ||
    y > 10000
  ) {
    throw new Error('Window placement dimensions are out of safe desktop bounds.');
  }
  return {
    x: Math.round(x),
    y: Math.round(y),
    width: Math.round(width),
    height: Math.round(height),
  };
}

export function validateStartSessionRequest(raw: unknown): StartSessionRequest {
  if (!isRecord(raw)) {
    throw new Error('Invalid start session payload.');
  }
  return {
    deviceKey: validateDeviceKey(raw.deviceKey),
    preferredTransport: validateTransportKind(raw.preferredTransport),
    windowBounds: validateWindowBounds(raw.windowBounds),
  };
}

export function validateStopSessionRequest(raw: unknown): StopSessionRequest {
  if (!isRecord(raw)) {
    throw new Error('Invalid stop session payload.');
  }
  return {
    deviceKey: validateDeviceKey(raw.deviceKey),
  };
}

export function validateRestartSessionRequest(raw: unknown): RestartSessionRequest {
  if (!isRecord(raw)) {
    throw new Error('Invalid restart session payload.');
  }
  return {
    deviceKey: validateDeviceKey(raw.deviceKey),
    preferredTransport: validateTransportKind(raw.preferredTransport),
  };
}

export function validateArrangeWorkspaceRequest(raw: unknown): ArrangeWorkspaceRequest {
  if (!isRecord(raw)) {
    throw new Error('Invalid arrange workspace payload.');
  }
  const layout = raw.layout;
  if (
    layout !== 'side_by_side' &&
    layout !== 'focus_primary' &&
    layout !== 'grid' &&
    layout !== 'cascade' &&
    layout !== 'default'
  ) {
    throw new Error('Unsupported workspace layout mode.');
  }
  return { layout };
}

const VALID_UNIVERSAL_ACTIONS = new Set<UniversalInputAction>([
  'BACK',
  'HOME',
  'RECENTS',
  'WAKE_SCREEN',
  'VOLUME_UP',
  'VOLUME_DOWN',
  'VOLUME_MUTE',
  'MEDIA_PLAY_PAUSE',
  'MEDIA_NEXT',
  'MEDIA_PREVIOUS',
]);

export function validateDeviceKeysArray(raw: unknown, allowEmpty = false): string[] {
  if (!Array.isArray(raw)) {
    throw new Error('Target device keys must be an array.');
  }
  if (!allowEmpty && raw.length === 0) {
    throw new Error('Select at least one online Android target.');
  }
  if (raw.length > 16) {
    throw new Error('Too many target devices selected.');
  }
  return Array.from(new Set(raw.map((k) => validateDeviceKey(k))));
}

export function hasNonPrintableAscii(text: string): boolean {
  for (let i = 0; i < text.length; i += 1) {
    const code = text.charCodeAt(i);
    if (code < 0x20 || code > 0x7e) return true;
  }
  return false;
}

export function validateUniversalTextRequest(raw: unknown): UniversalTextRequest {
  if (!isRecord(raw)) {
    throw new Error('Invalid universal text payload.');
  }
  if (typeof raw.text !== 'string') {
    throw new Error('Text input must be a string.');
  }
  const cleaned = raw.text.replace(/[\r\n]/g, ' ').trim();
  if (!cleaned || cleaned.length > 512) {
    throw new Error('Text input must be between 1 and 512 characters.');
  }
  if (hasNonPrintableAscii(cleaned)) {
    throw new Error('Universal ADB input text supports printable ASCII characters only (use Live Window paste for emojis/non-ASCII).');
  }
  return {
    deviceKeys: validateDeviceKeysArray(raw.deviceKeys),
    text: cleaned,
  };
}

export function validateUniversalKeyRequest(raw: unknown): UniversalKeyRequest {
  if (!isRecord(raw)) {
    throw new Error('Invalid universal key payload.');
  }
  const action = raw.action;
  if (typeof action !== 'string' || !VALID_UNIVERSAL_ACTIONS.has(action as UniversalInputAction)) {
    throw new Error('Unsupported universal key action.');
  }
  return {
    deviceKeys: validateDeviceKeysArray(raw.deviceKeys),
    action: action as UniversalInputAction,
  };
}

export function validateSyncClipboardRequest(raw: unknown): SyncClipboardRequest {
  if (!isRecord(raw)) {
    throw new Error('Invalid clipboard sync payload.');
  }
  return {
    deviceKeys: validateDeviceKeysArray(raw.deviceKeys),
  };
}

export function validateSetClipboardSyncRequest(raw: unknown): SetClipboardSyncRequest {
  if (!isRecord(raw)) {
    throw new Error('Invalid clipboard sync setting payload.');
  }
  return {
    enabled: Boolean(raw.enabled),
    targetDeviceKeys: validateDeviceKeysArray(raw.targetDeviceKeys, true),
  };
}

export function validateApplyWorkspaceProfileRequest(raw: unknown): ApplyWorkspaceProfileRequest {
  if (!isRecord(raw) || typeof raw.profileId !== 'string') {
    throw new Error('Invalid workspace profile request.');
  }
  const found = WORKSPACE_PROFILES.find((p) => p.id === raw.profileId);
  if (!found) {
    throw new Error('Unknown workspace profile.');
  }
  return { profileId: found.id };
}

const JOB_ID_RE = /^[a-zA-Z0-9_-]{3,64}$/;
const ALLOWED_REMOTE_ROOTS = ['/sdcard', '/storage/emulated/0'];

export function quoteAndroidShellArg(arg: string): string {
  return `'${arg.replace(/'/g, `'\\''`)}'`;
}

export function validateRemoteStoragePath(raw: unknown): string {
  if (typeof raw !== 'string') {
    throw new Error('Android path must be a string.');
  }
  const trimmed = raw.trim();
  if (!trimmed || trimmed.length > 512) {
    throw new Error('Android path is empty or too long.');
  }
  if (/[\0\r\n]/.test(trimmed)) {
    throw new Error('Android path contains invalid control characters.');
  }
  const normalized = path.posix.normalize(trimmed).replace(/\/+$/, '') || '/';
  const rawSegments = trimmed.split('/');
  if (rawSegments.includes('..')) {
    throw new Error('Parent traversal segments (..) are not allowed in Android storage paths.');
  }
  const isAllowed = ALLOWED_REMOTE_ROOTS.some(
    (root) => normalized === root || normalized.startsWith(`${root}/`),
  );
  if (!isAllowed) {
    throw new Error('Android file access is restricted to /sdcard shared storage.');
  }
  return normalized;
}

export function validateLocalPathString(raw: unknown): string {
  if (typeof raw !== 'string') {
    throw new Error('Local file path must be a string.');
  }
  const trimmed = raw.trim();
  if (!trimmed || trimmed.length > 1024 || /[\0\r\n]/.test(trimmed)) {
    throw new Error('Local file path is empty or contains invalid characters.');
  }
  return path.resolve(trimmed);
}

export function validateTransferConflictPolicy(raw: unknown): TransferConflictPolicy {
  if (raw === 'ask' || raw === 'rename' || raw === 'overwrite' || raw === 'skip') {
    return raw;
  }
  throw new Error('Unsupported transfer conflict policy.');
}

export function validateTransferConflictResolution(raw: unknown): TransferConflictResolution {
  if (raw === 'overwrite' || raw === 'rename' || raw === 'skip' || raw === 'cancel') {
    return raw;
  }
  throw new Error('Unsupported conflict resolution action.');
}

export function validateJobId(raw: unknown): string {
  if (typeof raw !== 'string' || !JOB_ID_RE.test(raw.trim())) {
    throw new Error('Invalid transfer job identifier.');
  }
  return raw.trim();
}

export function validateBrowseRemoteDirRequest(raw: unknown): BrowseRemoteDirRequest {
  if (!isRecord(raw)) {
    throw new Error('Invalid remote browse request.');
  }
  return {
    deviceKey: validateDeviceKey(raw.deviceKey),
    preferredTransport: validateTransportKind(raw.preferredTransport),
    remotePath: validateRemoteStoragePath(raw.remotePath),
  };
}

export function validateEnqueueUploadRequest(raw: unknown): EnqueueUploadRequest {
  if (!isRecord(raw)) {
    throw new Error('Invalid upload request.');
  }
  if (!Array.isArray(raw.localPaths) || raw.localPaths.length === 0 || raw.localPaths.length > 32) {
    throw new Error('Select between 1 and 32 local files to upload.');
  }
  return {
    deviceKey: validateDeviceKey(raw.deviceKey),
    preferredTransport: validateTransportKind(raw.preferredTransport),
    localPaths: raw.localPaths.map((p) => validateLocalPathString(p)),
    remoteDir: validateRemoteStoragePath(raw.remoteDir),
    conflictPolicy: validateTransferConflictPolicy(raw.conflictPolicy),
  };
}

export function validateEnqueueDownloadRequest(raw: unknown): EnqueueDownloadRequest {
  if (!isRecord(raw)) {
    throw new Error('Invalid download request.');
  }
  if (
    !Array.isArray(raw.remotePaths) ||
    raw.remotePaths.length === 0 ||
    raw.remotePaths.length > 32
  ) {
    throw new Error('Select between 1 and 32 Android files to download.');
  }
  return {
    deviceKey: validateDeviceKey(raw.deviceKey),
    preferredTransport: validateTransportKind(raw.preferredTransport),
    remotePaths: raw.remotePaths.map((p) => validateRemoteStoragePath(p)),
    localDir: validateLocalPathString(raw.localDir),
    conflictPolicy: validateTransferConflictPolicy(raw.conflictPolicy),
  };
}

export function validateResolveTransferConflictRequest(
  raw: unknown,
): ResolveTransferConflictRequest {
  if (!isRecord(raw)) {
    throw new Error('Invalid conflict resolution payload.');
  }
  return {
    jobId: validateJobId(raw.jobId),
    resolution: validateTransferConflictResolution(raw.resolution),
  };
}

export function validateCancelTransferRequest(raw: unknown): CancelTransferRequest {
  if (!isRecord(raw)) {
    throw new Error('Invalid cancel transfer payload.');
  }
  return {
    jobId: validateJobId(raw.jobId),
  };
}

function clampInt(raw: unknown, fallback: number, min: number, max: number): number {
  const n = typeof raw === 'number' && Number.isFinite(raw) ? Math.round(raw) : fallback;
  return Math.max(min, Math.min(max, n));
}

export function sanitizeDesktopSettings(
  raw: unknown,
  base: DesktopSettings = DEFAULT_DESKTOP_SETTINGS,
): DesktopSettings {
  if (!isRecord(raw)) {
    return { ...base };
  }

  const themeMode: ThemeMode =
    raw.themeMode === 'dark' || raw.themeMode === 'light' || raw.themeMode === 'system'
      ? raw.themeMode
      : base.themeMode;

  const qualityPreset: QualityPresetId =
    raw.qualityPreset === 'ultra' ||
    raw.qualityPreset === 'balanced' ||
    raw.qualityPreset === 'low_bandwidth' ||
    raw.qualityPreset === 'custom'
      ? raw.qualityPreset
      : base.qualityPreset;

  const presetSpec =
    qualityPreset !== 'custom' ? QUALITY_PRESETS.find((p) => p.id === qualityPreset) : undefined;

  const maxSizeRaw =
    raw.maxSize !== undefined
      ? Number(raw.maxSize) === 0
        ? 0
        : clampInt(raw.maxSize, base.maxSize, 640, 2560)
      : base.maxSize;
  const maxSize = presetSpec ? presetSpec.maxSize : maxSizeRaw;

  const videoBitRateMbps = presetSpec
    ? presetSpec.videoBitRateMbps
    : clampInt(raw.videoBitRateMbps, base.videoBitRateMbps, 2, 24);

  const maxFps = presetSpec
    ? presetSpec.maxFps
    : clampInt(raw.maxFps, base.maxFps, 15, 60);

  const inputMode: InputControlMode =
    raw.inputMode === 'sdk' || raw.inputMode === 'uhid' ? raw.inputMode : base.inputMode;

  const orientationLock: OrientationLock =
    raw.orientationLock === 'auto' ||
    raw.orientationLock === '0' ||
    raw.orientationLock === '90' ||
    raw.orientationLock === '180' ||
    raw.orientationLock === '270'
      ? raw.orientationLock
      : base.orientationLock;

  const workspaceLayout: WorkspaceLayoutMode =
    raw.workspaceLayout === 'side_by_side' ||
    raw.workspaceLayout === 'focus_primary' ||
    raw.workspaceLayout === 'grid' ||
    raw.workspaceLayout === 'cascade' ||
    raw.workspaceLayout === 'default'
      ? raw.workspaceLayout
      : base.workspaceLayout;

  return {
    themeMode,
    qualityPreset,
    maxSize,
    videoBitRateMbps,
    maxFps,
    viewOnly: typeof raw.viewOnly === 'boolean' ? raw.viewOnly : base.viewOnly,
    alwaysOnTop: typeof raw.alwaysOnTop === 'boolean' ? raw.alwaysOnTop : base.alwaysOnTop,
    inputMode,
    enableAudio: typeof raw.enableAudio === 'boolean' ? raw.enableAudio : base.enableAudio,
    stayAwake: typeof raw.stayAwake === 'boolean' ? raw.stayAwake : base.stayAwake,
    turnScreenOff: typeof raw.turnScreenOff === 'boolean' ? raw.turnScreenOff : base.turnScreenOff,
    orientationLock,
    printFps: typeof raw.printFps === 'boolean' ? raw.printFps : base.printFps,
    autoReconnect: typeof raw.autoReconnect === 'boolean' ? raw.autoReconnect : base.autoReconnect,
    autoClipboardSync:
      typeof raw.autoClipboardSync === 'boolean' ? raw.autoClipboardSync : base.autoClipboardSync,
    workspaceLayout,
    customAdbPath:
      raw.customAdbPath !== undefined
        ? validateBinaryOverridePath(raw.customAdbPath)
        : base.customAdbPath,
    customScrcpyPath:
      raw.customScrcpyPath !== undefined
        ? validateBinaryOverridePath(raw.customScrcpyPath)
        : base.customScrcpyPath,
  };
}

export function sessionSettingsRequireRestart(a: DesktopSettings, b: DesktopSettings): boolean {
  return (
    a.qualityPreset !== b.qualityPreset ||
    a.maxSize !== b.maxSize ||
    a.videoBitRateMbps !== b.videoBitRateMbps ||
    a.maxFps !== b.maxFps ||
    a.viewOnly !== b.viewOnly ||
    a.alwaysOnTop !== b.alwaysOnTop ||
    a.inputMode !== b.inputMode ||
    a.enableAudio !== b.enableAudio ||
    a.stayAwake !== b.stayAwake ||
    a.turnScreenOff !== b.turnScreenOff ||
    a.orientationLock !== b.orientationLock ||
    a.printFps !== b.printFps
  );
}
