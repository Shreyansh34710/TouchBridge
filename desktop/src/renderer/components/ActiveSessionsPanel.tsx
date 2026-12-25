import React from 'react';
import { LiveSessionSummary, WorkspaceLayoutMode } from '../../shared/contracts';

interface ActiveSessionsPanelProps {
  sessions: LiveSessionSummary[];
  currentLayout: WorkspaceLayoutMode;
  onStopSession: (deviceKey: string) => Promise<void>;
  onRestartSession: (deviceKey: string) => Promise<void>;
  onArrangeWorkspace: (layout: WorkspaceLayoutMode) => Promise<void>;
}

export const ActiveSessionsPanel: React.FC<ActiveSessionsPanelProps> = ({
  sessions,
  currentLayout,
  onStopSession,
  onRestartSession,
  onArrangeWorkspace,
}) => {
  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: 16 }}>
      <section className="card">
        <div className="card-header">
          <div>
            <h3 className="card-title">Workspace Arrangement & Native Split View</h3>
            <p className="card-subtitle">
              Each connected phone or tablet runs in an independent native scrcpy window owned by
              TouchBridge.
            </p>
          </div>
          <div className="row-wrap">
            <button
              type="button"
              className={`btn ${currentLayout === 'side_by_side' ? 'btn-primary' : ''}`}
              onClick={() => void onArrangeWorkspace('side_by_side')}
            >
              Tile Side-by-Side
            </button>
            <button
              type="button"
              className={`btn ${currentLayout === 'focus_primary' ? 'btn-primary' : ''}`}
              onClick={() => void onArrangeWorkspace('focus_primary')}
            >
              Focus Primary
            </button>
            <button
              type="button"
              className={`btn ${currentLayout === 'grid' ? 'btn-primary' : ''}`}
              onClick={() => void onArrangeWorkspace('grid')}
            >
              Grid
            </button>
            <button
              type="button"
              className={`btn ${currentLayout === 'cascade' ? 'btn-primary' : ''}`}
              onClick={() => void onArrangeWorkspace('cascade')}
            >
              Cascade Windows
            </button>
            <button
              type="button"
              className={`btn ${currentLayout === 'default' ? 'btn-primary' : ''}`}
              onClick={() => void onArrangeWorkspace('default')}
            >
              macOS Auto Sizing
            </button>
          </div>
        </div>
        <div className="card-subtitle">
          For full-screen macOS Split View, hover the green window button on any live device window
          or open <span className="mono">Window &rarr; Move &amp; Resize / Tile Window to Left or Right of Screen</span>.
          Closing one window does not interrupt other active device sessions.
        </div>
      </section>

      {sessions.length === 0 ? (
        <div className="empty-state">
          No active or recent live window sessions yet. Launch one from Devices &amp; Wireless.
        </div>
      ) : (
        sessions.map((sess) => {
          const active =
            sess.state === 'running' ||
            sess.state === 'starting' ||
            sess.state === 'restarting' ||
            sess.state === 'reconnecting';
          const badgeClass =
            sess.state === 'running'
              ? 'badge-success'
              : sess.state === 'error'
                ? 'badge-error'
                : sess.state === 'reconnecting' || sess.state === 'starting'
                  ? 'badge-warning'
                  : '';

          return (
            <section key={sess.sessionId} className={`card ${active ? 'card-selected' : ''}`}>
              <div className="card-header">
                <div>
                  <h3 className="card-title">{sess.windowTitle}</h3>
                  <p className="card-subtitle mono">
                    ADB Target: {sess.adbSerial} • PID: {sess.pid ?? 'exited'} • Started:{' '}
                    {new Date(sess.startedAtIso).toLocaleTimeString()}
                  </p>
                </div>
                <div className="row-wrap">
                  <span className={`badge ${badgeClass}`}>{sess.state.toUpperCase()}</span>
                  {sess.latestFps !== null && (
                    <span className="badge badge-info">{sess.latestFps} fps</span>
                  )}
                </div>
              </div>

              <div className="kv-grid">
                <div className="kv-item">
                  <span className="kv-label">Quality / Cap</span>
                  <span className="kv-value">
                    {sess.appliedSettings.maxSize === 0 ? 'Native' : `${sess.appliedSettings.maxSize}px`} •{' '}
                    {sess.appliedSettings.videoBitRateMbps} Mbps • {sess.appliedSettings.maxFps} fps
                  </span>
                </div>
                <div className="kv-item">
                  <span className="kv-label">Controls</span>
                  <span className="kv-value">
                    {sess.appliedSettings.viewOnly
                      ? 'View-Only (--no-control)'
                      : `${sess.appliedSettings.inputMode.toUpperCase()} mouse & keyboard`}
                    {sess.appliedSettings.alwaysOnTop ? ' • Always-on-Top' : ''}
                  </span>
                </div>
              </div>

              {sess.lastError && (
                <div className="notice-banner notice-error">
                  <span>{sess.lastError}</span>
                </div>
              )}

              {sess.restartRequiredForPendingSettings && active && (
                <div className="notice-banner notice-warning">
                  <span>
                    Workspace settings were modified while this window was open. Restart window to
                    apply.
                  </span>
                  <button
                    type="button"
                    className="btn"
                    onClick={() => void onRestartSession(sess.deviceKey)}
                  >
                    Apply &amp; Restart
                  </button>
                </div>
              )}

              <div className="row-wrap">
                <button
                  type="button"
                  className="btn"
                  onClick={() => void onRestartSession(sess.deviceKey)}
                >
                  Restart Session
                </button>
                {active && (
                  <button
                    type="button"
                    className="btn btn-danger"
                    onClick={() => void onStopSession(sess.deviceKey)}
                  >
                    Close Window
                  </button>
                )}
              </div>

              {sess.recentLogs.length > 0 && (
                <div className="log-box" aria-label={`Logs for ${sess.deviceName}`}>
                  {sess.recentLogs.slice(-10).map((line, i) => (
                    <div key={`${sess.sessionId}-log-${i}`} className="log-line">
                      {line}
                    </div>
                  ))}
                </div>
              )}
            </section>
          );
        })
      )}
    </div>
  );
};
