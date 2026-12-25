import React, { useEffect, useMemo, useState } from 'react';
import {
  PhysicalDeviceRecord,
  RemoteDirectoryListing,
  TransferConflictPolicy,
  TransferConflictResolution,
  TransferJobRecord,
  TransportKind,
} from '../../shared/contracts';

interface FileTransferPanelProps {
  devices: PhysicalDeviceRecord[];
  transfers: TransferJobRecord[];
  defaultDownloadDir: string;
  adbReady: boolean;
  onReportMessage: (tone: 'success' | 'error' | 'warning', text: string) => void;
}

const QUICK_REMOTE_DIRS = [
  '/sdcard',
  '/sdcard/Download',
  '/sdcard/Documents',
  '/sdcard/Pictures',
  '/sdcard/TouchBridge',
];

function formatBytes(bytes: number | null): string {
  if (bytes === null || !Number.isFinite(bytes)) return '—';
  if (bytes < 1024) return `${bytes} B`;
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`;
  if (bytes < 1024 * 1024 * 1024) return `${(bytes / (1024 * 1024)).toFixed(1)} MB`;
  return `${(bytes / (1024 * 1024 * 1024)).toFixed(2)} GB`;
}

export const FileTransferPanel: React.FC<FileTransferPanelProps> = ({
  devices,
  transfers,
  defaultDownloadDir,
  adbReady,
  onReportMessage,
}) => {
  const onlineDevices = useMemo(
    () => devices.filter((d) => d.transports.some((t) => t.state === 'device')),
    [devices],
  );

  const [selectedDeviceKey, setSelectedDeviceKey] = useState<string>('');
  const [selectedTransport, setSelectedTransport] = useState<TransportKind>('usb');
  const [conflictPolicy, setConflictPolicy] = useState<TransferConflictPolicy>('ask');
  const [localDir, setLocalDir] = useState<string>(defaultDownloadDir);
  const [remoteDir, setRemoteDir] = useState<string>('/sdcard/Download');
  const [listing, setListing] = useState<RemoteDirectoryListing | null>(null);
  const [selectedRemoteFiles, setSelectedRemoteFiles] = useState<string[]>([]);
  const [browsing, setBrowsing] = useState(false);
  const [dragOver, setDragOver] = useState(false);

  const activeDevice = useMemo(
    () =>
      onlineDevices.find((d) => d.deviceKey === selectedDeviceKey) ??
      onlineDevices[0] ??
      null,
    [onlineDevices, selectedDeviceKey],
  );

  const availableTransports = useMemo(() => {
    if (!activeDevice) return [];
    return activeDevice.transports.filter((t) => t.state === 'device');
  }, [activeDevice]);

  const effectiveTransport: TransportKind = useMemo(() => {
    if (availableTransports.some((t) => t.transportKind === selectedTransport)) {
      return selectedTransport;
    }
    return availableTransports[0]?.transportKind ?? 'usb';
  }, [availableTransports, selectedTransport]);

  useEffect(() => {
    if (!localDir && defaultDownloadDir) {
      setLocalDir(defaultDownloadDir);
    }
  }, [defaultDownloadDir, localDir]);

  useEffect(() => {
    if (activeDevice && activeDevice.deviceKey !== selectedDeviceKey) {
      setSelectedDeviceKey(activeDevice.deviceKey);
    }
  }, [activeDevice, selectedDeviceKey]);

  const loadDirectory = async (dirPath: string) => {
    if (!activeDevice || !adbReady) return;
    setBrowsing(true);
    try {
      const res = await window.touchbridgeDesktop.browseRemoteDir({
        deviceKey: activeDevice.deviceKey,
        preferredTransport: effectiveTransport,
        remotePath: dirPath,
      });
      if (res.ok && res.data) {
        setListing(res.data);
        setRemoteDir(res.data.currentPath);
        setSelectedRemoteFiles([]);
      } else {
        onReportMessage('error', res.message);
      }
    } finally {
      setBrowsing(false);
    }
  };

  useEffect(() => {
    if (activeDevice && adbReady) {
      void loadDirectory(remoteDir);
    } else {
      setListing(null);
    }
    // Reload when target device changes.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [activeDevice?.deviceKey, adbReady]);

  const enqueueFilesToAndroid = async (localPaths: string[]) => {
    if (!activeDevice) {
      onReportMessage('error', 'Select an authorized Android device first.');
      return;
    }
    if (localPaths.length === 0) return;
    const res = await window.touchbridgeDesktop.enqueueUpload({
      deviceKey: activeDevice.deviceKey,
      preferredTransport: effectiveTransport,
      localPaths,
      remoteDir,
      conflictPolicy,
    });
    if (res.ok && res.data) {
      onReportMessage(
        'success',
        `Queued ${res.data.length} upload(s) to ${activeDevice.displayName}:${remoteDir}.`,
      );
    } else {
      onReportMessage('error', res.message);
    }
  };

  const handleDrop = (e: React.DragEvent<HTMLDivElement>) => {
    e.preventDefault();
    e.stopPropagation();
    setDragOver(false);
    const files = Array.from(e.dataTransfer.files ?? []);
    if (files.length === 0) return;
    const paths = window.touchbridgeDesktop.getDroppedFilePaths(files);
    if (paths.length === 0) {
      onReportMessage(
        'error',
        'Could not resolve Finder file paths for dropped items. Use "Choose Mac Files" if dropping virtual objects.',
      );
      return;
    }
    void enqueueFilesToAndroid(paths);
  };

  const handlePickUploadFiles = async () => {
    const pickRes = await window.touchbridgeDesktop.pickLocalFiles();
    if (!pickRes.ok) {
      onReportMessage('error', pickRes.message);
      return;
    }
    if (pickRes.data && pickRes.data.length > 0) {
      await enqueueFilesToAndroid(pickRes.data);
    }
  };

  const handlePickDownloadDir = async () => {
    const res = await window.touchbridgeDesktop.pickLocalDir();
    if (res.ok && res.data) {
      setLocalDir(res.data);
    } else if (!res.ok) {
      onReportMessage('error', res.message);
    }
  };

  const handleDownloadSelected = async () => {
    if (!activeDevice || selectedRemoteFiles.length === 0) return;
    const res = await window.touchbridgeDesktop.enqueueDownload({
      deviceKey: activeDevice.deviceKey,
      preferredTransport: effectiveTransport,
      remotePaths: selectedRemoteFiles,
      localDir,
      conflictPolicy,
    });
    if (res.ok && res.data) {
      onReportMessage(
        'success',
        `Queued ${res.data.length} download(s) into ${localDir}.`,
      );
      setSelectedRemoteFiles([]);
    } else {
      onReportMessage('error', res.message);
    }
  };

  const toggleRemoteSelection = (fullPath: string) => {
    setSelectedRemoteFiles((prev) =>
      prev.includes(fullPath) ? prev.filter((p) => p !== fullPath) : [...prev, fullPath],
    );
  };

  const handleResolveConflict = async (jobId: string, resolution: TransferConflictResolution) => {
    const res = await window.touchbridgeDesktop.resolveTransferConflict({ jobId, resolution });
    if (!res.ok) {
      onReportMessage('error', res.message);
    }
  };

  const handleCancel = async (jobId: string) => {
    const res = await window.touchbridgeDesktop.cancelTransfer({ jobId });
    if (!res.ok) {
      onReportMessage('error', res.message);
    }
  };

  const stateBadge = (job: TransferJobRecord) => {
    if (job.state === 'completed') return 'badge-success';
    if (job.state === 'conflict_pending' || job.state === 'cancelled' || job.state === 'skipped') {
      return 'badge-warning';
    }
    if (job.state === 'failed') return 'badge-error';
    return 'badge-info';
  };

  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: 16 }}>
      <section className="card" aria-label="Target Device & Transfer Policy">
        <div className="card-header">
          <div>
            <h3 className="card-title">Bidirectional File Transfer (D2)</h3>
            <p className="card-subtitle">
              Drag files directly from macOS Finder onto the drop zone below, or browse Android{' '}
              <span className="mono">/sdcard</span> storage with automatic SHA-256 verification.
            </p>
          </div>
        </div>

        <div className="field-row">
          <div className="field" style={{ flex: 2 }}>
            <label htmlFor="xfer-device">Target Android Device</label>
            <select
              id="xfer-device"
              className="select"
              value={activeDevice?.deviceKey ?? ''}
              onChange={(e) => setSelectedDeviceKey(e.target.value)}
              disabled={onlineDevices.length === 0}
            >
              {onlineDevices.length === 0 ? (
                <option value="">No authorized Android device online</option>
              ) : (
                onlineDevices.map((d) => (
                  <option key={d.deviceKey} value={d.deviceKey}>
                    {d.displayName} ({d.primaryAdbSerial})
                  </option>
                ))
              )}
            </select>
          </div>

          <div className="field" style={{ flex: 1 }}>
            <label htmlFor="xfer-transport">Transport</label>
            <select
              id="xfer-transport"
              className="select"
              value={effectiveTransport}
              onChange={(e) => setSelectedTransport(e.target.value as TransportKind)}
              disabled={availableTransports.length === 0}
            >
              {availableTransports.map((t) => (
                <option key={t.adbSerial} value={t.transportKind}>
                  {t.transportKind === 'usb' ? `USB (${t.adbSerial})` : `Wi-Fi (${t.adbSerial})`}
                </option>
              ))}
            </select>
          </div>

          <div className="field" style={{ flex: 1 }}>
            <label htmlFor="xfer-conflict">Conflict Handling</label>
            <select
              id="xfer-conflict"
              className="select"
              value={conflictPolicy}
              onChange={(e) => setConflictPolicy(e.target.value as TransferConflictPolicy)}
            >
              <option value="ask">Ask Every Time</option>
              <option value="rename">Auto-Rename (Keep Both)</option>
              <option value="overwrite">Overwrite Existing</option>
              <option value="skip">Skip If Exists</option>
            </select>
          </div>
        </div>

        <div className="field-row">
          <div className="field" style={{ flex: 3 }}>
            <label htmlFor="xfer-local-dir">Mac Download Destination Folder</label>
            <input
              id="xfer-local-dir"
              className="input mono"
              value={localDir}
              readOnly
            />
          </div>
          <button type="button" className="btn" onClick={() => void handlePickDownloadDir()}>
            Choose Mac Folder
          </button>
        </div>
      </section>

      <div
        className={`drop-zone ${dragOver ? 'drop-zone-active' : ''}`}
        onDragEnter={(e) => {
          e.preventDefault();
          setDragOver(true);
        }}
        onDragOver={(e) => {
          e.preventDefault();
          setDragOver(true);
        }}
        onDragLeave={() => setDragOver(false)}
        onDrop={handleDrop}
        role="region"
        aria-label="Finder Drag and Drop Upload Target"
      >
        <div>
          <strong>Drop Finder Files Here to Send to Android</strong>
          <p className="card-subtitle" style={{ marginTop: 4 }}>
            Target directory on Android: <span className="mono">{remoteDir}</span>
          </p>
        </div>
        <button
          type="button"
          className="btn btn-primary"
          disabled={!activeDevice || !adbReady}
          onClick={() => void handlePickUploadFiles()}
        >
          Choose Mac Files &amp; Send
        </button>
      </div>

      <section className="card" aria-label="Android Storage Browser">
        <div className="card-header">
          <div>
            <h3 className="card-title">Android Shared Storage Browser</h3>
            <p className="card-subtitle mono">
              {activeDevice
                ? `${activeDevice.displayName} • ${remoteDir}`
                : 'Connect an authorized Android device to browse /sdcard'}
            </p>
          </div>
          <div className="row-wrap">
            {listing?.parentPath && (
              <button
                type="button"
                className="btn"
                disabled={browsing || !activeDevice}
                onClick={() => void loadDirectory(listing.parentPath!)}
              >
                Up
              </button>
            )}
            <button
              type="button"
              className="btn"
              disabled={browsing || !activeDevice}
              onClick={() => void loadDirectory(remoteDir)}
            >
              {browsing ? 'Loading...' : 'Refresh Folder'}
            </button>
            <button
              type="button"
              className="btn btn-primary"
              disabled={!activeDevice || selectedRemoteFiles.length === 0}
              onClick={() => void handleDownloadSelected()}
            >
              Download Selected ({selectedRemoteFiles.length})
            </button>
          </div>
        </div>

        <div className="row-wrap">
          {QUICK_REMOTE_DIRS.map((dir) => (
            <button
              key={dir}
              type="button"
              className={`btn ${remoteDir === dir ? 'btn-primary' : ''}`}
              disabled={!activeDevice || browsing}
              onClick={() => void loadDirectory(dir)}
            >
              {dir}
            </button>
          ))}
        </div>

        {!listing || listing.entries.length === 0 ? (
          <div className="empty-state">
            {browsing
              ? 'Loading directory...'
              : activeDevice
                ? 'Folder is empty or not yet created on device.'
                : 'No online device selected.'}
          </div>
        ) : (
          <div className="file-list">
            {listing.entries.map((entry) => {
              const checked = selectedRemoteFiles.includes(entry.fullPath);
              return (
                <div
                  key={entry.fullPath}
                  className={`file-row ${checked ? 'file-row-selected' : ''}`}
                >
                  <div className="row-wrap" style={{ flex: 1 }}>
                    {entry.isDirectory ? (
                      <button
                        type="button"
                        className="btn"
                        onClick={() => void loadDirectory(entry.fullPath)}
                      >
                        [Folder] {entry.name}
                      </button>
                    ) : (
                      <label className="file-check-label">
                        <input
                          type="checkbox"
                          checked={checked}
                          onChange={() => toggleRemoteSelection(entry.fullPath)}
                        />
                        <span>{entry.name}</span>
                      </label>
                    )}
                  </div>
                  <span className="mono" style={{ color: 'var(--text-secondary)' }}>
                    {entry.isDirectory ? 'DIR' : formatBytes(entry.sizeBytes)} • {entry.modifiedText}
                  </span>
                </div>
              );
            })}
          </div>
        )}
      </section>

      <section className="card" aria-label="Transfer Queue & SHA-256 Ledger">
        <div className="card-header">
          <div>
            <h3 className="card-title">Transfer Queue ({transfers.length})</h3>
            <p className="card-subtitle">
              Every completed transfer verifies matching Mac and Android SHA-256 checksums.
            </p>
          </div>
          {transfers.length > 0 && (
            <button
              type="button"
              className="btn"
              onClick={() => void window.touchbridgeDesktop.clearFinishedTransfers()}
            >
              Clear Finished
            </button>
          )}
        </div>

        {transfers.length === 0 ? (
          <div className="empty-state">No file transfers queued yet.</div>
        ) : (
          <div style={{ display: 'flex', flexDirection: 'column', gap: 10 }}>
            {transfers.map((job) => (
              <div key={job.jobId} className="transfer-item">
                <div className="card-header">
                  <div>
                    <strong>{job.fileName}</strong>
                    <div className="card-subtitle mono">
                      {job.direction === 'upload' ? 'Mac -> Android' : 'Android -> Mac'} •{' '}
                      {job.deviceName} ({job.transportKind.toUpperCase()}) •{' '}
                      {formatBytes(job.totalBytes)}
                    </div>
                  </div>
                  <div className="row-wrap">
                    {job.sha256Verified && (
                      <span className="badge badge-success mono">
                        SHA-256 Verified ({job.localSha256?.slice(0, 8)})
                      </span>
                    )}
                    <span className={`badge ${stateBadge(job)}`}>
                      {job.state.replace('_', ' ').toUpperCase()} ({job.progressPercent}%)
                    </span>
                  </div>
                </div>

                <div className="progress-track">
                  <div
                    className="progress-fill"
                    style={{ width: `${Math.max(0, Math.min(100, job.progressPercent))}%` }}
                  />
                </div>

                {job.conflictReason && (
                  <div className="notice-banner notice-warning">
                    <span>{job.conflictReason}</span>
                    {job.state === 'conflict_pending' && (
                      <div className="row-wrap">
                        <button
                          type="button"
                          className="btn btn-primary"
                          onClick={() => void handleResolveConflict(job.jobId, 'overwrite')}
                        >
                          Overwrite
                        </button>
                        <button
                          type="button"
                          className="btn"
                          onClick={() => void handleResolveConflict(job.jobId, 'rename')}
                        >
                          Rename
                        </button>
                        <button
                          type="button"
                          className="btn"
                          onClick={() => void handleResolveConflict(job.jobId, 'skip')}
                        >
                          Skip
                        </button>
                        <button
                          type="button"
                          className="btn btn-danger"
                          onClick={() => void handleResolveConflict(job.jobId, 'cancel')}
                        >
                          Cancel
                        </button>
                      </div>
                    )}
                  </div>
                )}

                {job.errorMessage && (
                  <div className="card-subtitle" style={{ color: 'var(--error)' }}>
                    {job.errorMessage}
                  </div>
                )}

                {(job.state === 'queued' ||
                  job.state === 'transferring' ||
                  job.state === 'verifying') && (
                  <div className="row-wrap">
                    <button
                      type="button"
                      className="btn btn-danger"
                      onClick={() => void handleCancel(job.jobId)}
                    >
                      Cancel Transfer
                    </button>
                  </div>
                )}
              </div>
            ))}
          </div>
        )}
      </section>
    </div>
  );
};
