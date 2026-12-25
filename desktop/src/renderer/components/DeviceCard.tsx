import React, { useState } from 'react';
import {
  DesktopSettings,
  LiveSessionSummary,
  PhysicalDeviceRecord,
  TransportKind,
} from '../../shared/contracts';

interface DeviceCardProps {
  device: PhysicalDeviceRecord;
  session: LiveSessionSummary | undefined;
  settings: DesktopSettings;
  dependenciesReady: boolean;
  onLaunch: (deviceKey: string, transport: TransportKind) => Promise<void>;
  onRestart: (deviceKey: string, transport: TransportKind) => Promise<void>;
  onStop: (deviceKey: string) => Promise<void>;
  onDisconnectWifi: (endpoint: string) => Promise<void>;
}

export const DeviceCard: React.FC<DeviceCardProps> = ({
  device,
  session,
  settings,
  dependenciesReady,
  onLaunch,
  onRestart,
  onStop,
  onDisconnectWifi,
}) => {
  const defaultTransport =
    device.transports.find((t) => t.adbSerial === device.primaryAdbSerial)?.transportKind ??
    device.transports[0]?.transportKind ??
    'usb';

  const [selectedTransport, setSelectedTransport] = useState<TransportKind>(defaultTransport);
  const [busy, setBusy] = useState(false);

  const onlineSelected =
    device.transports.find((t) => t.transportKind === selectedTransport && t.state === 'device') ??
    device.transports.find((t) => t.state === 'device');
  const effectiveTransport = onlineSelected?.transportKind ?? selectedTransport;

  const isSessionActive =
    session !== undefined &&
    (session.state === 'starting' ||
      session.state === 'running' ||
      session.state === 'restarting' ||
      session.state === 'reconnecting');

  const wifiEndpoint = device.transports.find((t) => t.wirelessEndpoint)?.wirelessEndpoint ?? null;

  const stateBadgeClass =
    device.primaryState === 'device'
      ? 'badge-success'
      : device.needsAuthorization
        ? 'badge-warning'
        : 'badge-error';

  const handleAction = async (fn: () => Promise<void>) => {
    if (busy) return;
    setBusy(true);
    try {
      await fn();
    } finally {
      setBusy(false);
    }
  };

  return (
    <article className={`card ${isSessionActive ? 'card-selected' : ''}`}>
      <div className="card-header">
        <div>
          <h3 className="card-title">{device.displayName}</h3>
          <p className="card-subtitle">
            {device.androidVersion}
            {device.displayResolution ? ` • ${device.displayResolution}` : ''}
          </p>
        </div>

        <div className="row-wrap">
          {device.transports.map((t) => (
            <span
              key={t.adbSerial}
              className={`badge ${t.state === 'device' ? 'badge-info' : 'badge-warning'}`}
            >
              {t.transportKind === 'usb' ? 'USB' : 'Wi-Fi'}
              {t.state !== 'device' ? ` (${t.state})` : ''}
            </span>
          ))}
          <span className={`badge ${stateBadgeClass}`}>
            {device.primaryState === 'device' ? 'Authorized' : device.primaryState}
          </span>
        </div>
      </div>

      <div className="kv-grid">
        <div className="kv-item">
          <span className="kv-label">Hardware Serial</span>
          <span className="kv-value mono">{device.hardwareSerial ?? 'Pending authorization'}</span>
        </div>
        <div className="kv-item">
          <span className="kv-label">Primary ADB Target</span>
          <span className="kv-value mono">{device.primaryAdbSerial}</span>
        </div>
        <div className="kv-item">
          <span className="kv-label">Live Window</span>
          <span className="kv-value">
            {isSessionActive && session
              ? `${session.state.toUpperCase()} (${session.transportKind.toUpperCase()}, PID ${session.pid ?? '…'})`
              : session?.state === 'error'
                ? 'Error (see Live Sessions)'
                : 'Closed'}
          </span>
        </div>
        <div className="kv-item">
          <span className="kv-label">Live Telemetry / Mode</span>
          <span className="kv-value">
            {session && isSessionActive
              ? `${session.latestFps !== null ? `${session.latestFps} fps • ` : ''}${session.appliedSettings.viewOnly ? 'View-Only' : `Input:${session.appliedSettings.inputMode.toUpperCase()}`}`
              : `${settings.viewOnly ? 'View-Only' : `Input:${settings.inputMode.toUpperCase()}`} • ${settings.maxFps}fps`}
          </span>
        </div>
      </div>

      {device.actionableHint && (
        <div className="card-subtitle" style={{ color: device.isOffline || device.needsAuthorization ? 'var(--warning)' : 'var(--text-secondary)' }}>
          {device.actionableHint}
        </div>
      )}

      {session?.restartRequiredForPendingSettings && isSessionActive && (
        <div className="notice-banner notice-warning">
          <span>Settings changed since window opened. Restart window to apply.</span>
          <button
            type="button"
            className="btn"
            disabled={busy || !onlineSelected}
            onClick={() => void handleAction(() => onRestart(device.deviceKey, effectiveTransport))}
          >
            Restart Window
          </button>
        </div>
      )}

      {device.duplicateTransportsDetected && (
        <div className="field">
          <label htmlFor={`transport-${device.deviceKey}`}>Preferred Stream Transport (USB + Wi-Fi Both Active)</label>
          <select
            id={`transport-${device.deviceKey}`}
            className="select"
            value={effectiveTransport}
            onChange={(e) => setSelectedTransport(e.target.value as TransportKind)}
            disabled={busy}
          >
            {device.transports
              .filter((t) => t.state === 'device')
              .map((t) => (
                <option key={t.adbSerial} value={t.transportKind}>
                  {t.transportKind === 'usb' ? `USB (${t.adbSerial})` : `Wi-Fi (${t.adbSerial})`}
                </option>
              ))}
          </select>
        </div>
      )}

      <div className="row-wrap">
        {!isSessionActive ? (
          <button
            type="button"
            className="btn btn-primary"
            disabled={!dependenciesReady || !onlineSelected || busy}
            onClick={() => void handleAction(() => onLaunch(device.deviceKey, effectiveTransport))}
          >
            Open Screen
          </button>
        ) : (
          <>
            <button
              type="button"
              className="btn"
              disabled={!dependenciesReady || !onlineSelected || busy}
              onClick={() => void handleAction(() => onRestart(device.deviceKey, effectiveTransport))}
            >
              Restart Window
            </button>
            <button
              type="button"
              className="btn btn-danger"
              disabled={busy}
              onClick={() => void handleAction(() => onStop(device.deviceKey))}
            >
              Close Window
            </button>
          </>
        )}

        {wifiEndpoint && (
          <button
            type="button"
            className="btn"
            disabled={busy}
            onClick={() => void handleAction(() => onDisconnectWifi(wifiEndpoint))}
          >
            Disconnect Wi-Fi
          </button>
        )}
      </div>
    </article>
  );
};
