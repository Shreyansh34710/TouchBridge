import React from 'react';
import { DependencyCheckResult, DiagnosticLogEntry } from '../../shared/contracts';

interface DiagnosticsPanelProps {
  dependencies: DependencyCheckResult;
  diagnostics: DiagnosticLogEntry[];
  onClearDiagnostics: () => Promise<void>;
  onRefresh: () => Promise<void>;
}

export const DiagnosticsPanel: React.FC<DiagnosticsPanelProps> = ({
  dependencies,
  diagnostics,
  onClearDiagnostics,
  onRefresh,
}) => {
  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: 16 }}>
      <section className="card">
        <div className="card-header">
          <div>
            <h3 className="card-title">Local Engine &amp; Environment</h3>
            <p className="card-subtitle">
              Uses user-installed local binaries without bundling GPL codecs into TouchBridge.
            </p>
          </div>
          <button type="button" className="btn" onClick={() => void onRefresh()}>
            Re-probe Binaries
          </button>
        </div>

        <div className="kv-grid">
          <div className="kv-item">
            <span className="kv-label">ADB Binary</span>
            <span className="kv-value mono">
              {dependencies.adb.found ? dependencies.adb.resolvedPath : 'Not Found'}
            </span>
          </div>
          <div className="kv-item">
            <span className="kv-label">ADB Version</span>
            <span className="kv-value">{dependencies.adb.version ?? dependencies.adb.error ?? '—'}</span>
          </div>
          <div className="kv-item">
            <span className="kv-label">scrcpy Binary</span>
            <span className="kv-value mono">
              {dependencies.scrcpy.found ? dependencies.scrcpy.resolvedPath : 'Not Found'}
            </span>
          </div>
          <div className="kv-item">
            <span className="kv-label">scrcpy Version</span>
            <span className="kv-value">
              {dependencies.scrcpy.version ?? dependencies.scrcpy.error ?? '—'}
            </span>
          </div>
          <div className="kv-item">
            <span className="kv-label">Host Platform</span>
            <span className="kv-value mono">
              {dependencies.platform} / {dependencies.arch}
            </span>
          </div>
          <div className="kv-item">
            <span className="kv-label">Security Boundary</span>
            <span className="kv-value">
              Sandbox ON • Context Isolation ON • Array-arg Spawn Only
            </span>
          </div>
        </div>
      </section>

      <section className="card">
        <div className="card-header">
          <div>
            <h3 className="card-title">Structured Workspace Diagnostics</h3>
            <p className="card-subtitle">
              Privacy-conscious event log (pairing codes are automatically redacted).
            </p>
          </div>
          <button type="button" className="btn" onClick={() => void onClearDiagnostics()}>
            Clear Logs
          </button>
        </div>

        <div className="log-box">
          {diagnostics.length === 0 ? (
            <div className="card-subtitle">No log entries recorded.</div>
          ) : (
            diagnostics
              .slice()
              .reverse()
              .map((entry) => (
                <div
                  key={entry.id}
                  className="log-line"
                  style={{
                    color:
                      entry.level === 'error'
                        ? 'var(--error)'
                        : entry.level === 'warn'
                          ? 'var(--warning)'
                          : 'var(--text)',
                  }}
                >
                  [{entry.timestampIso.slice(11, 19)}] [{entry.category.toUpperCase()}] {entry.message}
                </div>
              ))
          )}
        </div>
      </section>
    </div>
  );
};
