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
            <h3 className="card-title">Window layout</h3>
            <p className="card-subtitle">
              Arrange open device screens side by side, in a grid, or focused.
            </p>
          </div>
          <div className="row-wrap">
            <button
              type="button"
              className={`btn ${currentLayout === 'side_by_side' ? 'btn-primary' : ''}`}
              onClick={() => void onArrangeWorkspace('side_by_side')}
            >
              Side-by-side
            </button>
            <button
              type="button"
              className={`btn ${currentLayout === 'focus_primary' ? 'btn-primary' : ''}`}
              onClick={() => void onArrangeWorkspace('focus_primary')}
            >
              Focus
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
              Cascade
            </button>
            <button
              type="button"
              className={`btn ${currentLayout === 'default' ? 'btn-primary' : ''}`}
              onClick={() => void onArrangeWorkspace('default')}
            >
              Auto
            </button>
          </div>
        </div>
      </section>

      {sessions.length === 0 ? (
        <div className="empty-state">
          No open screens yet. Select a device in Overview to open its live window.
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
                  <p className="card-subtitle">
                    {sess.transportKind === 'usb' ? 'USB' : 'Wi-Fi'} • Started{' '}
                    {new Date(sess.startedAtIso).toLocaleTimeString()}
                  </p>
                </div>
                <div className="row-wrap">
                  <span className={`badge ${badgeClass}`}>{sess.state === 'running' ? 'Live' : sess.state}</span>
                  {sess.latestFps !== null && sess.state === 'running' && (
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
