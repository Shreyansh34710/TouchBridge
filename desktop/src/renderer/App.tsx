import React, { useEffect, useMemo, useState } from 'react';
import {
  DesktopSettings,
  ThemeMode,
  TransportKind,
  WorkspaceLayoutMode,
  WorkspaceSnapshot,
} from '../shared/contracts';
import { ActiveSessionsPanel } from './components/ActiveSessionsPanel';
import { DependencyBanner } from './components/DependencyBanner';
import { DeviceCard } from './components/DeviceCard';
import { DiagnosticsPanel } from './components/DiagnosticsPanel';
import { FileTransferPanel } from './components/FileTransferPanel';
import { SettingsPanel } from './components/SettingsPanel';
import { NavTab, Sidebar } from './components/Sidebar';
import { WirelessConnectPanel } from './components/WirelessConnectPanel';
import { WorkspaceProductivityPanel } from './components/WorkspaceProductivityPanel';

interface BannerMessage {
  tone: 'success' | 'error' | 'warning';
  text: string;
}

function resolveEffectiveTheme(mode: ThemeMode): 'dark' | 'light' {
  if (mode === 'dark' || mode === 'light') return mode;
  return window.matchMedia('(prefers-color-scheme: dark)').matches ? 'dark' : 'light';
}

export const App: React.FC = () => {
  const [snapshot, setSnapshot] = useState<WorkspaceSnapshot | null>(null);
  const [activeTab, setActiveTab] = useState<NavTab>('overview');
  const [banner, setBanner] = useState<BannerMessage | null>(null);
  const [refreshing, setRefreshing] = useState(false);

  useEffect(() => {
    let mounted = true;
    void window.touchbridgeDesktop.getSnapshot().then((initial) => {
      if (mounted) {
        setSnapshot(initial);
      }
    });
    const unsubscribe = window.touchbridgeDesktop.onSnapshotChanged((next) => {
      if (mounted) {
        setSnapshot(next);
      }
    });
    return () => {
      mounted = false;
      unsubscribe();
    };
  }, []);

  const themeMode = snapshot?.settings.themeMode ?? 'dark';
  useEffect(() => {
    const apply = () => {
      document.documentElement.setAttribute('data-theme', resolveEffectiveTheme(themeMode));
    };
    apply();
    if (themeMode === 'system') {
      const mq = window.matchMedia('(prefers-color-scheme: dark)');
      mq.addEventListener('change', apply);
      return () => mq.removeEventListener('change', apply);
    }
    return undefined;
  }, [themeMode]);

  const activeSessionCount = useMemo(() => {
    if (!snapshot) return 0;
    return snapshot.sessions.filter(
      (s) =>
        s.state === 'starting' ||
        s.state === 'running' ||
        s.state === 'restarting' ||
        s.state === 'reconnecting',
    ).length;
  }, [snapshot]);

  const activeTransferCount = useMemo(() => {
    if (!snapshot) return 0;
    return snapshot.transfers.filter(
      (t) =>
        t.state === 'queued' ||
        t.state === 'conflict_pending' ||
        t.state === 'transferring' ||
        t.state === 'verifying',
    ).length;
  }, [snapshot]);

  const recentWirelessEndpoints = useMemo(() => {
    if (!snapshot) return [];
    const eps = new Set<string>();
    for (const dev of snapshot.devices) {
      if (dev.lastWirelessEndpoint) {
        eps.add(dev.lastWirelessEndpoint);
      }
    }
    return Array.from(eps);
  }, [snapshot]);

  const reportOp = (res: { ok: boolean; message: string }, successText?: string) => {
    if (res.ok) {
      if (successText) {
        setBanner({ tone: 'success', text: successText });
      }
    } else {
      setBanner({ tone: 'error', text: res.message });
    }
  };

  const handleRefresh = async () => {
    if (refreshing) return;
    setRefreshing(true);
    try {
      const res = await window.touchbridgeDesktop.refreshDevices();
      if (res.ok && res.data) {
        setSnapshot(res.data);
      } else {
        reportOp(res);
      }
    } finally {
      setRefreshing(false);
    }
  };

  const handleUpdateSettings = async (partial: Partial<DesktopSettings>) => {
    const res = await window.touchbridgeDesktop.updateSettings(partial);
    reportOp(res);
  };

  const handleArrange = async (layout: WorkspaceLayoutMode) => {
    const res = await window.touchbridgeDesktop.arrangeWorkspaces({ layout });
    reportOp(res, typeof res.data === 'string' ? res.data : undefined);
  };

  if (!snapshot) {
    return (
      <div className="app-shell" style={{ alignItems: 'center', justifyContent: 'center' }}>
        <div className="card">Loading TouchBridge macOS Live Workspace...</div>
      </div>
    );
  }

  return (
    <div className="app-shell">
      <Sidebar
        activeTab={activeTab}
        onSelectTab={setActiveTab}
        deviceCount={snapshot.devices.length}
        activeSessionCount={activeSessionCount}
        activeTransferCount={activeTransferCount}
        dependencies={snapshot.dependencies}
        themeMode={snapshot.settings.themeMode}
        onChangeTheme={(mode) => void handleUpdateSettings({ themeMode: mode })}
      />

      <main className="main-area">
        <header className="topbar">
          <div className="topbar-title">
            <h2>
              {activeTab === 'overview'
                ? 'Your devices. Within reach.'
                : activeTab === 'sessions'
                  ? 'Live Workspace'
                  : activeTab === 'transfers'
                    ? 'File Transfer'
                    : activeTab === 'productivity'
                      ? 'Shared Tools'
                      : 'Settings & Troubleshooting'}
            </h2>
            <p>
              {activeTab === 'overview'
                ? 'Connect your Android phone or tablet over USB or Wi-Fi to view and control it.'
                : activeTab === 'sessions'
                  ? 'Manage open device screens and arrange them side by side.'
                  : activeTab === 'transfers'
                    ? 'Send and receive files with automatic integrity verification.'
                    : activeTab === 'productivity'
                      ? 'Share clipboard text, send quick keys, and switch workspace presets.'
                      : 'Choose appearance, video quality defaults, and inspect connection diagnostics.'}
            </p>
          </div>

          <div className="topbar-actions">
            <button
              type="button"
              className={`btn ${snapshot.settings.viewOnly ? 'btn-primary' : ''}`}
              onClick={() => void handleUpdateSettings({ viewOnly: !snapshot.settings.viewOnly })}
              title="Toggle View-Only (--no-control) for new/restarted windows"
            >
              {snapshot.settings.viewOnly ? 'View-Only: ON' : 'View-Only: OFF'}
            </button>

            <button
              type="button"
              className={`btn ${snapshot.settings.alwaysOnTop ? 'btn-primary' : ''}`}
              onClick={() =>
                void handleUpdateSettings({ alwaysOnTop: !snapshot.settings.alwaysOnTop })
              }
              title="Toggle Always-on-Top for new/restarted windows"
            >
              {snapshot.settings.alwaysOnTop ? 'On Top: ON' : 'On Top: OFF'}
            </button>

            {activeSessionCount > 0 && (
              <button
                type="button"
                className="btn"
                onClick={() => void handleArrange(snapshot.settings.workspaceLayout)}
              >
                Arrange Windows
              </button>
            )}

            <button
              type="button"
              className="btn btn-primary"
              disabled={refreshing}
              onClick={() => void handleRefresh()}
            >
              {refreshing ? 'Refreshing...' : 'Refresh'}
            </button>
          </div>
        </header>

        <div className="scroll-content">
          <DependencyBanner
            dependencies={snapshot.dependencies}
            onOpenDiagnostics={() => setActiveTab('settings')}
          />

          {banner && (
            <div className={`notice-banner notice-${banner.tone}`} role="status">
              <span>{banner.text}</span>
              <button type="button" className="btn" onClick={() => setBanner(null)}>
                Dismiss
              </button>
            </div>
          )}

          {activeTab === 'overview' && (
            <>
              <section className="card" aria-label="Quick Connection Guide">
                <div className="card-header">
                  <div>
                    <h3 className="card-title">How to connect a device</h3>
                    <p className="card-subtitle">
                      <strong>USB:</strong> Plug in your phone or tablet, enable USB Debugging, and tap Allow on the device.{' '}
                      <strong>Wi-Fi:</strong> Turn on Wireless Debugging on Android and enter its address below.
                    </p>
                  </div>
                </div>
              </section>

              <WirelessConnectPanel
                disabled={!snapshot.dependencies.adb.found}
                mdnsEndpoints={snapshot.mdnsEndpoints}
                recentWirelessEndpoints={recentWirelessEndpoints}
                onPair={async (host, port, pairingCode) => {
                  const res = await window.touchbridgeDesktop.pairWireless({
                    host,
                    port,
                    pairingCode,
                  });
                  reportOp(res, res.data);
                }}
                onConnect={async (host, port) => {
                  const res = await window.touchbridgeDesktop.connectWireless({ host, port });
                  reportOp(res, res.data);
                }}
              />

              <section aria-label="Detected Physical Devices">
                <div className="card-header" style={{ marginBottom: 10 }}>
                  <div>
                    <h3 className="card-title">Connected Android Devices</h3>
                    <p className="card-subtitle">
                      Automatic USB discovery &amp; deduplicated USB + Wi-Fi endpoints per device.
                    </p>
                  </div>
                </div>

                {snapshot.devices.length === 0 ? (
                  <div className="empty-state">
                    No Android devices currently detected via ADB. Connect via USB (with USB
                    Debugging enabled) or connect via Wireless Debugging above.
                  </div>
                ) : (
                  <div className="grid-devices">
                    {snapshot.devices.map((device) => {
                      const session = snapshot.sessions.find(
                        (s) => s.deviceKey === device.deviceKey,
                      );
                      return (
                        <DeviceCard
                          key={device.deviceKey}
                          device={device}
                          session={session}
                          settings={snapshot.settings}
                          dependenciesReady={snapshot.dependencies.ready}
                          onLaunch={async (deviceKey, preferredTransport: TransportKind) => {
                            const res = await window.touchbridgeDesktop.startSession({
                              deviceKey,
                              preferredTransport,
                            });
                            reportOp(res, `Opened live workspace for ${device.displayName}.`);
                          }}
                          onRestart={async (deviceKey, preferredTransport: TransportKind) => {
                            const res = await window.touchbridgeDesktop.restartSession({
                              deviceKey,
                              preferredTransport,
                            });
                            reportOp(res, `Restarted live workspace for ${device.displayName}.`);
                          }}
                          onStop={async (deviceKey) => {
                            const res = await window.touchbridgeDesktop.stopSession({ deviceKey });
                            reportOp(res, `Closed live window for ${device.displayName}.`);
                          }}
                          onDisconnectWifi={async (endpoint) => {
                            const res = await window.touchbridgeDesktop.disconnectWireless({
                              endpoint,
                            });
                            reportOp(res, res.data);
                          }}
                        />
                      );
                    })}
                  </div>
                )}
              </section>
            </>
          )}

          {activeTab === 'sessions' && (
            <ActiveSessionsPanel
              sessions={snapshot.sessions}
              currentLayout={snapshot.settings.workspaceLayout}
              onStopSession={async (deviceKey) => {
                const res = await window.touchbridgeDesktop.stopSession({ deviceKey });
                reportOp(res);
              }}
              onRestartSession={async (deviceKey) => {
                const res = await window.touchbridgeDesktop.restartSession({ deviceKey });
                reportOp(res);
              }}
              onArrangeWorkspace={handleArrange}
            />
          )}

          {activeTab === 'transfers' && (
            <FileTransferPanel
              devices={snapshot.devices}
              transfers={snapshot.transfers}
              defaultDownloadDir={snapshot.defaultDownloadDir}
              adbReady={snapshot.dependencies.adb.found}
              onReportMessage={(tone, text) => setBanner({ tone, text })}
            />
          )}

          {activeTab === 'productivity' && (
            <WorkspaceProductivityPanel
              devices={snapshot.devices}
              clipboardSync={snapshot.clipboardSync}
              currentLayout={snapshot.settings.workspaceLayout}
              adbReady={snapshot.dependencies.adb.found}
              onReportMessage={(tone, text) => setBanner({ tone, text })}
              onArrangeWorkspace={handleArrange}
            />
          )}

          {activeTab === 'settings' && (
            <>
              <SettingsPanel
                settings={snapshot.settings}
                activeSessionCount={activeSessionCount}
                onUpdateSettings={handleUpdateSettings}
              />
              <DiagnosticsPanel
                dependencies={snapshot.dependencies}
                diagnostics={snapshot.diagnostics}
                onClearDiagnostics={async () => {
                  const res = await window.touchbridgeDesktop.clearDiagnostics();
                  reportOp(res);
                }}
                onRefresh={handleRefresh}
              />
            </>
          )}
        </div>
      </main>
    </div>
  );
};

export default App;
