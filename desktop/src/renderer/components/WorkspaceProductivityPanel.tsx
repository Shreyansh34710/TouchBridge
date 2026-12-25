import React, { useEffect, useMemo, useState } from 'react';
import {
  ClipboardSyncStatus,
  PhysicalDeviceRecord,
  UniversalInputAction,
  WORKSPACE_PROFILES,
  WorkspaceLayoutMode,
  WorkspaceProfileSpec,
} from '../../shared/contracts';

interface WorkspaceProductivityPanelProps {
  devices: PhysicalDeviceRecord[];
  clipboardSync: ClipboardSyncStatus;
  currentLayout: WorkspaceLayoutMode;
  adbReady: boolean;
  onReportMessage: (tone: 'success' | 'error' | 'warning', text: string) => void;
  onArrangeWorkspace: (layout: WorkspaceLayoutMode) => Promise<void>;
}

const KEY_BUTTONS: ReadonlyArray<{ action: UniversalInputAction; label: string }> = [
  { action: 'BACK', label: 'Back' },
  { action: 'HOME', label: 'Home' },
  { action: 'RECENTS', label: 'Recents' },
  { action: 'WAKE_SCREEN', label: 'Wake Screen' },
  { action: 'VOLUME_DOWN', label: 'Vol -' },
  { action: 'VOLUME_MUTE', label: 'Mute' },
  { action: 'VOLUME_UP', label: 'Vol +' },
  { action: 'MEDIA_PREVIOUS', label: 'Prev' },
  { action: 'MEDIA_PLAY_PAUSE', label: 'Play / Pause' },
  { action: 'MEDIA_NEXT', label: 'Next' },
];

export const WorkspaceProductivityPanel: React.FC<WorkspaceProductivityPanelProps> = ({
  devices,
  clipboardSync,
  currentLayout,
  adbReady,
  onReportMessage,
  onArrangeWorkspace,
}) => {
  const onlineDevices = useMemo(
    () => devices.filter((d) => d.transports.some((t) => t.state === 'device')),
    [devices],
  );
  const [selectedKeys, setSelectedKeys] = useState<string[]>([]);
  const [universalText, setUniversalText] = useState('');
  const [busy, setBusy] = useState(false);

  useEffect(() => {
    const onlineSet = new Set(onlineDevices.map((d) => d.deviceKey));
    setSelectedKeys((prev) => {
      const retained = prev.filter((k) => onlineSet.has(k));
      return retained.length > 0 ? retained : onlineDevices.map((d) => d.deviceKey);
    });
  }, [onlineDevices]);

  const toggleTarget = (deviceKey: string) => {
    setSelectedKeys((prev) =>
      prev.includes(deviceKey) ? prev.filter((k) => k !== deviceKey) : [...prev, deviceKey],
    );
  };

  const runAction = async (fn: () => Promise<{ ok: boolean; message: string; data?: string }>) => {
    if (busy) return;
    setBusy(true);
    try {
      const res = await fn();
      onReportMessage(res.ok ? 'success' : 'error', res.ok ? res.data ?? res.message : res.message);
    } finally {
      setBusy(false);
    }
  };

  const handleToggleAutoClipboard = async (enabled: boolean) => {
    const res = await window.touchbridgeDesktop.setClipboardSync({
      enabled,
      targetDeviceKeys: selectedKeys,
    });
    if (!res.ok) {
      onReportMessage('error', res.message);
    }
  };

  const handleSendText = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!universalText.trim()) return;
    await runAction(() =>
      window.touchbridgeDesktop.sendUniversalText({
        deviceKeys: selectedKeys,
        text: universalText,
      }),
    );
    setUniversalText('');
  };

  const handleApplyProfile = async (profileId: WorkspaceProfileSpec['id']) => {
    await runAction(() => window.touchbridgeDesktop.applyWorkspaceProfile({ profileId }));
  };

  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: 16 }}>
      <section className="card" aria-label="Universal Target Scope">
        <div className="card-header">
          <div>
            <h3 className="card-title">Broadcast &amp; Input Target Selection (D3)</h3>
            <p className="card-subtitle">
              Choose which authorized Android devices receive Universal Input &amp; Shared Clipboard actions.
            </p>
          </div>
          <div className="row-wrap">
            <button
              type="button"
              className="btn"
              disabled={onlineDevices.length === 0}
              onClick={() => setSelectedKeys(onlineDevices.map((d) => d.deviceKey))}
            >
              Select All ({onlineDevices.length})
            </button>
          </div>
        </div>

        {onlineDevices.length === 0 ? (
          <div className="empty-state">No authorized online Android devices detected.</div>
        ) : (
          <div className="row-wrap">
            {onlineDevices.map((d) => {
              const checked = selectedKeys.includes(d.deviceKey);
              return (
                <button
                  key={d.deviceKey}
                  type="button"
                  className={`btn ${checked ? 'btn-primary' : ''}`}
                  onClick={() => toggleTarget(d.deviceKey)}
                >
                  {checked ? '✓ ' : ''}
                  {d.displayName} ({d.primaryAdbSerial})
                </button>
              );
            })}
          </div>
        )}
      </section>

      <section className="card" aria-label="Shared Clipboard Synchronization">
        <div className="card-header">
          <div>
            <h3 className="card-title">Shared Clipboard Sync</h3>
            <p className="card-subtitle">{clipboardSync.platformNote}</p>
          </div>
          <span className={`badge ${clipboardSync.autoSyncEnabled ? 'badge-success' : 'badge-info'}`}>
            {clipboardSync.autoSyncEnabled ? 'Auto-Sync ON' : 'Manual Sync'}
          </span>
        </div>

        <div className="toggle-row">
          <div>
            <strong>Auto-Sync Mac Clipboard Changes &rarr; Selected Devices</strong>
            <span>
              Monitors clipboard hash changes only (plaintext is never written to logs or disk).
            </span>
          </div>
          <input
            aria-label="Enable Mac clipboard auto-sync"
            type="checkbox"
            checked={clipboardSync.autoSyncEnabled}
            onChange={(e) => void handleToggleAutoClipboard(e.target.checked)}
          />
        </div>

        <div className="row-wrap" style={{ justifyContent: 'space-between' }}>
          <button
            type="button"
            className="btn btn-primary"
            disabled={!adbReady || selectedKeys.length === 0 || busy}
            onClick={() =>
              void runAction(() =>
                window.touchbridgeDesktop.syncMacClipboard({ deviceKeys: selectedKeys }),
              )
            }
          >
            Push Mac Clipboard Now
          </button>
          <span className="card-subtitle mono">
            {clipboardSync.lastSyncedAtIso
              ? `Last synced ${clipboardSync.lastSyncedCharCount} chars to ${clipboardSync.lastSyncedTargetCount} device(s) at ${new Date(clipboardSync.lastSyncedAtIso).toLocaleTimeString()}`
              : 'No clipboard push sent in this session'}
          </span>
        </div>
      </section>

      <section className="card" aria-label="Universal Input Dispatcher">
        <div className="card-header">
          <div>
            <h3 className="card-title">Universal Input &amp; Multi-Device Commands</h3>
            <p className="card-subtitle">
              Send navigation, volume, media keys, or focused text simultaneously across selected devices.
            </p>
          </div>
        </div>

        <form onSubmit={(e) => void handleSendText(e)} className="field-row">
          <div className="field" style={{ flex: 3 }}>
            <label htmlFor="universal-text-input">Type Text to Selected Android Device(s)</label>
            <input
              id="universal-text-input"
              className="input"
              placeholder="Printable ASCII text to inject into focused field..."
              value={universalText}
              onChange={(e) => setUniversalText(e.target.value)}
              disabled={!adbReady || selectedKeys.length === 0 || busy}
            />
          </div>
          <button
            type="submit"
            className="btn btn-primary"
            disabled={!adbReady || selectedKeys.length === 0 || !universalText.trim() || busy}
          >
            Send Text ({selectedKeys.length})
          </button>
        </form>

        <div className="row-wrap">
          {KEY_BUTTONS.map((btn) => (
            <button
              key={btn.action}
              type="button"
              className="btn"
              disabled={!adbReady || selectedKeys.length === 0 || busy}
              onClick={() =>
                void runAction(() =>
                  window.touchbridgeDesktop.sendUniversalKey({
                    deviceKeys: selectedKeys,
                    action: btn.action,
                  }),
                )
              }
            >
              {btn.label}
            </button>
          ))}
        </div>
      </section>

      <section className="card" aria-label="Advanced Workspace Profiles & Layouts">
        <div className="card-header">
          <div>
            <h3 className="card-title">Workspace Profiles &amp; Multi-Window Layouts</h3>
            <p className="card-subtitle">
              Apply a curated preset profile or rearrange active scrcpy live windows in 1 click.
            </p>
          </div>
        </div>

        <div className="grid-devices">
          {WORKSPACE_PROFILES.map((prof) => (
            <div key={prof.id} className="transfer-item">
              <strong>{prof.name}</strong>
              <span className="card-subtitle">{prof.description}</span>
              <button
                type="button"
                className="btn btn-primary"
                disabled={busy}
                onClick={() => void handleApplyProfile(prof.id)}
              >
                Apply Profile
              </button>
            </div>
          ))}
        </div>

        <div className="row-wrap">
          {(
            [
              ['side_by_side', 'Side-by-Side'],
              ['focus_primary', 'Focus Primary + Stack'],
              ['grid', '2-Col Grid'],
              ['cascade', 'Cascade'],
              ['default', 'macOS Auto'],
            ] as const
          ).map(([mode, label]) => (
            <button
              key={mode}
              type="button"
              className={`btn ${currentLayout === mode ? 'btn-primary' : ''}`}
              onClick={() => void onArrangeWorkspace(mode)}
            >
              {label}
            </button>
          ))}
        </div>
      </section>
    </div>
  );
};
