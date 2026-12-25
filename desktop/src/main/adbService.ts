import path from 'node:path';
import { execFile } from 'node:child_process';
import { promisify } from 'node:util';
import {
  AdbConnectionState,
  MdnsDiscoveredEndpoint,
  PhysicalDeviceRecord,
  RawAdbDeviceLine,
  RemoteBrowseEntry,
  RemoteDirectoryListing,
  TransportEndpoint,
  TransportKind,
  UniversalInputAction,
} from '../shared/contracts';
import {
  hasNonPrintableAscii,
  quoteAndroidShellArg,
  validateAdbSerial,
  validateHost,
  validatePairingCode,
  validatePort,
  validateRemoteStoragePath,
} from '../shared/validation';
import { DiagnosticsLogger } from './diagnosticsLogger';

const execFileAsync = promisify(execFile);

export type ExecFileFn = (
  file: string,
  args: string[],
  timeoutMs: number,
) => Promise<{ stdout: string; stderr: string }>;

const defaultExecFile: ExecFileFn = async (file, args, timeoutMs) => {
  const { stdout, stderr } = await execFileAsync(file, args, {
    timeout: timeoutMs,
    maxBuffer: 2 * 1024 * 1024,
  });
  return { stdout, stderr };
};

export interface QueriedDeviceMetadata {
  hardwareSerial: string | null;
  manufacturer: string;
  model: string;
  androidVersion: string;
  sdkInt: number | null;
  displayResolution: string | null;
}

const KNOWN_ADB_STATES = new Set<AdbConnectionState>([
  'device',
  'unauthorized',
  'offline',
  'recovery',
  'sideload',
  'authorizing',
]);

export function inferTransportKind(adbSerial: string): TransportKind {
  if (
    adbSerial.includes(':') ||
    adbSerial.includes('_adb-tls-connect._tcp') ||
    adbSerial.includes('_adb-tls-pairing._tcp')
  ) {
    return 'wifi';
  }
  return 'usb';
}

export function extractWirelessEndpoint(adbSerial: string): string | null {
  if (inferTransportKind(adbSerial) !== 'wifi') return null;
  return adbSerial.includes(':') ? adbSerial : null;
}

export function parseAdbDevicesOutput(stdout: string): RawAdbDeviceLine[] {
  const lines = stdout.split(/\r?\n/);
  const parsed: RawAdbDeviceLine[] = [];

  for (const raw of lines) {
    const trimmed = raw.trim();
    if (!trimmed || trimmed.startsWith('List of devices attached') || trimmed.startsWith('*')) {
      continue;
    }

    const parts = trimmed.split(/\s+/);
    if (parts.length < 2) continue;

    const adbSerial = parts[0];
    const stateToken = parts[1];
    const state: AdbConnectionState = KNOWN_ADB_STATES.has(stateToken as AdbConnectionState)
      ? (stateToken as AdbConnectionState)
      : 'unknown';

    let usbPortInfo: string | null = null;
    let product: string | null = null;
    let model: string | null = null;
    let deviceCode: string | null = null;
    let transportId: string | null = null;

    for (const token of parts.slice(2)) {
      if (token.startsWith('usb:')) {
        usbPortInfo = token.slice(4);
      } else if (token.startsWith('product:')) {
        product = token.slice(8);
      } else if (token.startsWith('model:')) {
        model = token.slice(6).replace(/_/g, ' ');
      } else if (token.startsWith('device:')) {
        deviceCode = token.slice(7);
      } else if (token.startsWith('transport_id:')) {
        transportId = token.slice(13);
      }
    }

    parsed.push({
      adbSerial,
      state,
      usbPortInfo,
      product,
      model,
      deviceCode,
      transportId,
      transportKind: inferTransportKind(adbSerial),
      wirelessEndpoint: extractWirelessEndpoint(adbSerial),
      rawLine: trimmed,
    });
  }

  return parsed;
}

export function parseAdbMdnsOutput(stdout: string): MdnsDiscoveredEndpoint[] {
  const results: MdnsDiscoveredEndpoint[] = [];
  for (const raw of stdout.split(/\r?\n/)) {
    const trimmed = raw.trim();
    if (!trimmed || trimmed.startsWith('List of')) continue;
    const parts = trimmed.split(/\s+/);
    if (parts.length >= 3) {
      results.push({
        serviceName: parts[0],
        regType: parts[1],
        hostPort: parts[2],
      });
    }
  }
  return results;
}

export function parseGetpropOutput(stdout: string): Omit<QueriedDeviceMetadata, 'displayResolution'> {
  const props = new Map<string, string>();
  const lineRe = /^\[([^\]]+)\]:\s*\[(.*)\]$/;
  for (const line of stdout.split(/\r?\n/)) {
    const m = lineRe.exec(line.trim());
    if (m) {
      props.set(m[1], m[2].trim());
    }
  }

  const serial = props.get('ro.serialno') || props.get('ro.boot.serialno') || null;
  const manufacturer = props.get('ro.product.manufacturer') || props.get('ro.product.brand') || '';
  const model = props.get('ro.product.model') || '';
  const androidVersion = props.get('ro.build.version.release') || '';
  const sdkRaw = props.get('ro.build.version.sdk');
  const sdkNum = sdkRaw ? Number(sdkRaw) : NaN;

  return {
    hardwareSerial: serial && serial.length > 0 ? serial : null,
    manufacturer,
    model,
    androidVersion,
    sdkInt: Number.isInteger(sdkNum) && sdkNum > 0 ? sdkNum : null,
  };
}

export function parseWmSizeOutput(stdout: string): string | null {
  const overrideMatch = /Override size:\s*(\d+x\d+)/i.exec(stdout);
  if (overrideMatch) return overrideMatch[1];
  const physicalMatch = /Physical size:\s*(\d+x\d+)/i.exec(stdout);
  if (physicalMatch) return physicalMatch[1];
  return null;
}

const LS_LONG_RE =
  /^([dlcbps-])\S+\s+\d+\s+\S+\s+\S+\s+(\d+)\s+(\d{4}-\d{2}-\d{2}\s+\d{2}:\d{2}|\w{3}\s+\d+\s+[\d:]+)\s+(.+)$/;

export function parseAndroidLsOutput(stdout: string, currentPathRaw: string): RemoteBrowseEntry[] {
  const base = validateRemoteStoragePath(currentPathRaw);
  const entries: RemoteBrowseEntry[] = [];

  for (const rawLine of stdout.split(/\r?\n/)) {
    const trimmed = rawLine.trimEnd();
    if (!trimmed || trimmed.startsWith('total ')) continue;
    const match = LS_LONG_RE.exec(trimmed);
    if (!match) continue;

    const kindChar = match[1];
    const sizeNum = Number(match[2]);
    const modifiedText = match[3].replace(/\s+/g, ' ').trim();
    let name = match[4];

    if (kindChar === 'l') {
      const arrowIdx = name.indexOf(' -> ');
      if (arrowIdx > 0) {
        name = name.slice(0, arrowIdx);
      }
    }
    name = name.replace(/\/$/, '');
    if (!name || name === '.' || name === '..' || name.includes('/')) continue;

    const isDirectory = kindChar === 'd';
    entries.push({
      name,
      fullPath: path.posix.join(base, name),
      isDirectory,
      sizeBytes: isDirectory ? null : Number.isFinite(sizeNum) ? sizeNum : null,
      modifiedText,
    });
  }

  return entries.sort((a, b) => {
    if (a.isDirectory !== b.isDirectory) return a.isDirectory ? -1 : 1;
    return a.name.localeCompare(b.name, undefined, { sensitivity: 'base' });
  });
}

const KEYCODE_BY_ACTION: Record<UniversalInputAction, number> = {
  BACK: 4,
  HOME: 3,
  RECENTS: 187,
  WAKE_SCREEN: 224,
  VOLUME_UP: 24,
  VOLUME_DOWN: 25,
  VOLUME_MUTE: 164,
  MEDIA_PLAY_PAUSE: 85,
  MEDIA_NEXT: 87,
  MEDIA_PREVIOUS: 88,
};

export function encodeAdbInputTextArg(rawText: string): string {
  const cleaned = rawText.replace(/[\r\n]/g, ' ').trim();
  if (!cleaned || cleaned.length > 512) {
    throw new Error('ADB input text must be 1..512 characters.');
  }
  if (hasNonPrintableAscii(cleaned)) {
    throw new Error('Printable ASCII characters only for ADB input text injection.');
  }
  // Android `input text` treats `%s` as space and requires POSIX quoting on remote mksh.
  const spaceEncoded = cleaned.replace(/ /g, '%s');
  return quoteAndroidShellArg(spaceEncoded);
}

export function parseSha256SumOutput(stdout: string): string {
  const match = /\b([a-fA-F0-9]{64})\b/.exec(stdout.trim());
  if (!match) {
    throw new Error(`Unexpected sha256sum output from Android: ${stdout.trim()}`);
  }
  return match[1].toLowerCase();
}

function capitalizeManufacturer(name: string): string {
  const trimmed = name.trim();
  if (!trimmed) return '';
  return trimmed.charAt(0).toUpperCase() + trimmed.slice(1);
}

function selectPrimaryTransport(transports: TransportEndpoint[]): TransportEndpoint {
  const onlineUsb = transports.find((t) => t.transportKind === 'usb' && t.state === 'device');
  if (onlineUsb) return onlineUsb;
  const onlineWifi = transports.find((t) => t.transportKind === 'wifi' && t.state === 'device');
  if (onlineWifi) return onlineWifi;
  const usbAny = transports.find((t) => t.transportKind === 'usb');
  return usbAny ?? transports[0];
}

export function reconcilePhysicalDevices(
  rawLines: RawAdbDeviceLine[],
  metadataByAdbSerial: ReadonlyMap<string, QueriedDeviceMetadata>,
  previousWirelessByKey: ReadonlyMap<string, string>,
): PhysicalDeviceRecord[] {
  const groups = new Map<string, {
    hardwareSerial: string | null;
    lines: RawAdbDeviceLine[];
    meta: QueriedDeviceMetadata | null;
  }>();

  for (const line of rawLines) {
    const meta = metadataByAdbSerial.get(line.adbSerial) ?? null;
    const hwSerial =
      meta?.hardwareSerial ??
      (line.transportKind === 'usb' && !line.adbSerial.includes(':') ? line.adbSerial : null);
    const groupKey = hwSerial ?? line.adbSerial;

    const existing = groups.get(groupKey);
    if (existing) {
      existing.lines.push(line);
      if (!existing.meta && meta) existing.meta = meta;
      if (!existing.hardwareSerial && hwSerial) existing.hardwareSerial = hwSerial;
    } else {
      groups.set(groupKey, {
        hardwareSerial: hwSerial,
        lines: [line],
        meta,
      });
    }
  }

  const baseModels = new Map<string, number>();
  const preliminary: Array<{
    deviceKey: string;
    hardwareSerial: string | null;
    manufacturer: string;
    rawModel: string;
    androidVersion: string;
    sdkInt: number | null;
    displayResolution: string | null;
    transports: TransportEndpoint[];
    primary: TransportEndpoint;
    lastWirelessEndpoint: string | null;
  }> = [];

  for (const [deviceKey, group] of groups.entries()) {
    const transports: TransportEndpoint[] = group.lines.map((l) => ({
      adbSerial: l.adbSerial,
      transportKind: l.transportKind,
      state: l.state,
      transportId: l.transportId,
      usbPortInfo: l.usbPortInfo,
      wirelessEndpoint: l.wirelessEndpoint,
    }));

    const primary = selectPrimaryTransport(transports);
    const firstModelLine = group.lines.find((l) => l.model);
    const rawModel = group.meta?.model || firstModelLine?.model || group.lines[0].adbSerial;
    const manufacturer = capitalizeManufacturer(group.meta?.manufacturer || '');
    const androidVersion = group.meta?.androidVersion
      ? `Android ${group.meta.androidVersion}`
      : primary.state === 'unauthorized'
        ? 'Authorization pending'
        : primary.state === 'offline'
          ? 'Offline'
          : 'Android';

    const wifiEndpoint =
      transports.find((t) => t.wirelessEndpoint)?.wirelessEndpoint ??
      previousWirelessByKey.get(deviceKey) ??
      null;

    const modelKey = `${manufacturer} ${rawModel}`.trim();
    baseModels.set(modelKey, (baseModels.get(modelKey) ?? 0) + 1);

    preliminary.push({
      deviceKey,
      hardwareSerial: group.hardwareSerial,
      manufacturer,
      rawModel,
      androidVersion,
      sdkInt: group.meta?.sdkInt ?? null,
      displayResolution: group.meta?.displayResolution ?? null,
      transports,
      primary,
      lastWirelessEndpoint: wifiEndpoint,
    });
  }

  return preliminary.map((item) => {
    const baseName = `${item.manufacturer} ${item.rawModel}`.trim();
    const duplicateModelName = (baseModels.get(baseName) ?? 0) > 1;
    const shortId = (item.hardwareSerial ?? item.primary.adbSerial).slice(-6);
    const displayName = duplicateModelName ? `${baseName} (${shortId})` : baseName;

    const needsAuthorization = item.transports.some((t) => t.state === 'unauthorized');
    const isOffline = item.primary.state === 'offline';

    let actionableHint: string | null = null;
    if (item.primary.state === 'unauthorized') {
      actionableHint =
        'Tap "Allow USB debugging" on the Android device screen, then refresh devices.';
    } else if (item.primary.state === 'offline') {
      actionableHint =
        item.primary.transportKind === 'wifi'
          ? 'Wireless endpoint is offline (Android may have rotated the Wireless Debugging port or dropped Wi-Fi). Reconnect with the current IP:port.'
          : 'USB connection reported offline. Unplug and re-seat the USB cable, then refresh.';
    } else if (item.transports.length > 1) {
      actionableHint =
        'Detected both USB and Wi-Fi ADB transports for this physical device. Choose preferred transport below.';
    }

    return {
      deviceKey: item.deviceKey,
      hardwareSerial: item.hardwareSerial,
      displayName,
      manufacturer: item.manufacturer || 'Android',
      model: item.rawModel,
      androidVersion: item.androidVersion,
      sdkInt: item.sdkInt,
      displayResolution: item.displayResolution,
      primaryAdbSerial: item.primary.adbSerial,
      primaryState: item.primary.state,
      transports: item.transports,
      duplicateTransportsDetected: item.transports.length > 1,
      lastWirelessEndpoint: item.lastWirelessEndpoint,
      needsAuthorization,
      isOffline,
      actionableHint,
    };
  });
}

export class AdbService {
  private readonly metadataCache = new Map<string, QueriedDeviceMetadata>();
  private readonly wirelessHistory = new Map<string, string>();
  private readonly execFn: ExecFileFn;
  private readonly logger: DiagnosticsLogger;

  constructor(logger: DiagnosticsLogger, execFn: ExecFileFn = defaultExecFile) {
    this.logger = logger;
    this.execFn = execFn;
  }

  async listDevices(adbPath: string): Promise<PhysicalDeviceRecord[]> {
    const { stdout } = await this.execFn(adbPath, ['devices', '-l'], 5000);
    const rawLines = parseAdbDevicesOutput(stdout);

    const metaBySerial = new Map<string, QueriedDeviceMetadata>();
    await Promise.all(
      rawLines.map(async (line) => {
        if (line.state !== 'device') return;
        const cached = this.metadataCache.get(line.adbSerial);
        if (cached && cached.hardwareSerial && cached.displayResolution) {
          metaBySerial.set(line.adbSerial, cached);
          return;
        }
        try {
          const meta = await this.fetchMetadata(adbPath, line.adbSerial);
          this.metadataCache.set(line.adbSerial, meta);
          metaBySerial.set(line.adbSerial, meta);
        } catch {
          if (cached) metaBySerial.set(line.adbSerial, cached);
        }
      }),
    );

    const records = reconcilePhysicalDevices(rawLines, metaBySerial, this.wirelessHistory);
    for (const rec of records) {
      if (rec.lastWirelessEndpoint) {
        this.wirelessHistory.set(rec.deviceKey, rec.lastWirelessEndpoint);
      }
    }
    return records;
  }

  async listMdnsServices(adbPath: string): Promise<MdnsDiscoveredEndpoint[]> {
    try {
      const { stdout } = await this.execFn(adbPath, ['mdns', 'services'], 4000);
      return parseAdbMdnsOutput(stdout);
    } catch {
      return [];
    }
  }

  async pairWireless(
    adbPath: string,
    hostRaw: string,
    portRaw: number,
    pairingCodeRaw: string,
  ): Promise<string> {
    const host = validateHost(hostRaw);
    const port = validatePort(portRaw);
    const code = validatePairingCode(pairingCodeRaw);
    const endpoint = `${host}:${port}`;

    this.logger.info('adb', `Running adb pair ${endpoint} ******`);
    const { stdout, stderr } = await this.execFn(adbPath, ['pair', endpoint, code], 15000);
    const output = `${stdout}\n${stderr}`.trim();
    if (!output.toLowerCase().includes('successfully paired')) {
      throw new Error(output || `Failed to pair with ${endpoint}`);
    }
    return output;
  }

  async connectWireless(adbPath: string, hostRaw: string, portRaw: number): Promise<string> {
    const host = validateHost(hostRaw);
    const port = validatePort(portRaw);
    const endpoint = `${host}:${port}`;

    this.logger.info('adb', `Connecting wireless debugging endpoint ${endpoint}`);
    const { stdout, stderr } = await this.execFn(adbPath, ['connect', endpoint], 10000);
    const output = `${stdout}\n${stderr}`.trim();
    const lower = output.toLowerCase();
    if (lower.includes('failed') || lower.includes('unable') || lower.includes('cannot connect')) {
      throw new Error(output);
    }
    return output || `Connected to ${endpoint}`;
  }

  async disconnectWireless(adbPath: string, endpointRaw: string): Promise<string> {
    const serial = validateAdbSerial(endpointRaw);
    if (!serial.includes(':')) {
      throw new Error('Only host:port wireless endpoints can be disconnected.');
    }
    this.logger.info('adb', `Disconnecting wireless endpoint ${serial}`);
    const { stdout, stderr } = await this.execFn(adbPath, ['disconnect', serial], 6000);
    this.metadataCache.delete(serial);
    return `${stdout}\n${stderr}`.trim() || `Disconnected ${serial}`;
  }

  async isDeviceOnline(adbPath: string, adbSerialRaw: string): Promise<boolean> {
    const target = validateAdbSerial(adbSerialRaw);
    try {
      const { stdout } = await this.execFn(adbPath, ['devices', '-l'], 4000);
      const lines = parseAdbDevicesOutput(stdout);
      return lines.some((l) => l.adbSerial === target && l.state === 'device');
    } catch {
      return false;
    }
  }

  async listRemoteDirectory(
    adbPath: string,
    adbSerialRaw: string,
    remotePathRaw: string,
  ): Promise<Omit<RemoteDirectoryListing, 'deviceKey'>> {
    const serial = validateAdbSerial(adbSerialRaw);
    const currentPath = validateRemoteStoragePath(remotePathRaw);
    const quoted = quoteAndroidShellArg(`${currentPath}/`);
    const { stdout } = await this.execFn(adbPath, ['-s', serial, 'shell', `ls -lA ${quoted}`], 8000);
    const entries = parseAndroidLsOutput(stdout, currentPath);
    const parentCandidate = path.posix.dirname(currentPath);
    const parentPath =
      currentPath === '/sdcard' || currentPath === '/storage/emulated/0'
        ? null
        : parentCandidate;
    return {
      adbSerial: serial,
      currentPath,
      parentPath,
      entries,
    };
  }

  async statRemotePath(
    adbPath: string,
    adbSerialRaw: string,
    remotePathRaw: string,
  ): Promise<{ exists: boolean; isDirectory: boolean; sizeBytes: number | null }> {
    const serial = validateAdbSerial(adbSerialRaw);
    const safePath = validateRemoteStoragePath(remotePathRaw);
    const q = quoteAndroidShellArg(safePath);
    const { stdout } = await this.execFn(
      adbPath,
      [
        '-s',
        serial,
        'shell',
        `if [ -d ${q} ]; then echo DIR; elif [ -f ${q} ]; then echo "FILE:$(stat -c %s ${q} 2>/dev/null || wc -c < ${q})"; else echo MISSING; fi`,
      ],
      6000,
    );
    const line = stdout.trim();
    if (line === 'DIR') {
      return { exists: true, isDirectory: true, sizeBytes: null };
    }
    if (line.startsWith('FILE:')) {
      const size = Number(line.slice(5).trim());
      return { exists: true, isDirectory: false, sizeBytes: Number.isFinite(size) ? size : null };
    }
    return { exists: false, isDirectory: false, sizeBytes: null };
  }

  async computeRemoteSha256(
    adbPath: string,
    adbSerialRaw: string,
    remotePathRaw: string,
  ): Promise<string> {
    const serial = validateAdbSerial(adbSerialRaw);
    const safePath = validateRemoteStoragePath(remotePathRaw);
    const q = quoteAndroidShellArg(safePath);
    const { stdout } = await this.execFn(
      adbPath,
      ['-s', serial, 'shell', `sha256sum ${q}`],
      60000,
    );
    return parseSha256SumOutput(stdout);
  }

  async deleteRemoteFile(
    adbPath: string,
    adbSerialRaw: string,
    remotePathRaw: string,
  ): Promise<void> {
    const serial = validateAdbSerial(adbSerialRaw);
    const safePath = validateRemoteStoragePath(remotePathRaw);
    const q = quoteAndroidShellArg(safePath);
    await this.execFn(adbPath, ['-s', serial, 'shell', `rm -f ${q}`], 6000);
  }

  async sendKeyEvent(
    adbPath: string,
    adbSerialRaw: string,
    action: UniversalInputAction,
  ): Promise<void> {
    const serial = validateAdbSerial(adbSerialRaw);
    const code = KEYCODE_BY_ACTION[action];
    await this.execFn(adbPath, ['-s', serial, 'shell', 'input', 'keyevent', String(code)], 6000);
  }

  async sendInputText(adbPath: string, adbSerialRaw: string, rawText: string): Promise<void> {
    const serial = validateAdbSerial(adbSerialRaw);
    const quoted = encodeAdbInputTextArg(rawText);
    await this.execFn(adbPath, ['-s', serial, 'shell', `input text ${quoted}`], 8000);
  }

  private async fetchMetadata(adbPath: string, serialRaw: string): Promise<QueriedDeviceMetadata> {
    const serial = validateAdbSerial(serialRaw);
    const [propsRes, wmRes] = await Promise.all([
      this.execFn(adbPath, ['-s', serial, 'shell', 'getprop'], 4000),
      this.execFn(adbPath, ['-s', serial, 'shell', 'wm', 'size'], 3500).catch(() => ({
        stdout: '',
        stderr: '',
      })),
    ]);
    const propInfo = parseGetpropOutput(propsRes.stdout);
    const res = parseWmSizeOutput(wmRes.stdout);
    return {
      ...propInfo,
      displayResolution: res,
    };
  }
}
