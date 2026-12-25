import React, { useState } from 'react';
import { MdnsDiscoveredEndpoint } from '../../shared/contracts';

interface WirelessConnectPanelProps {
  disabled: boolean;
  mdnsEndpoints: MdnsDiscoveredEndpoint[];
  recentWirelessEndpoints: string[];
  onPair: (host: string, port: number, pairingCode: string) => Promise<void>;
  onConnect: (host: string, port: number) => Promise<void>;
}

type ConnectMode = 'usb' | 'wifi';

export const WirelessConnectPanel: React.FC<WirelessConnectPanelProps> = ({
  disabled,
  mdnsEndpoints,
  recentWirelessEndpoints,
  onPair,
  onConnect,
}) => {
  const [mode, setMode] = useState<ConnectMode>('usb');
  const [connectHost, setConnectHost] = useState('');
  const [connectPort, setConnectPort] = useState('');
  const [pairHost, setPairHost] = useState('');
  const [pairPort, setPairPort] = useState('');
  const [pairCode, setPairCode] = useState('');
  const [showPairing, setShowPairing] = useState(false);
  const [busy, setBusy] = useState(false);

  const prefillConnect = (hostPort: string) => {
    const idx = hostPort.lastIndexOf(':');
    if (idx <= 0) return;
    setConnectHost(hostPort.slice(0, idx));
    setConnectPort(hostPort.slice(idx + 1));
    setMode('wifi');
  };

  const handleConnect = async (e: React.FormEvent) => {
    e.preventDefault();
    if (busy || disabled) return;
    setBusy(true);
    try {
      await onConnect(connectHost.trim(), Number(connectPort.trim()));
    } finally {
      setBusy(false);
    }
  };

  const handlePair = async (e: React.FormEvent) => {
    e.preventDefault();
    if (busy || disabled) return;
    setBusy(true);
    try {
      await onPair(pairHost.trim(), Number(pairPort.trim()), pairCode.trim());
      setPairCode('');
      setShowPairing(false);
    } finally {
      setBusy(false);
    }
  };

  return (
    <section className="card" aria-label="Connect a device">
      <div className="card-header">
        <div>
          <h3 className="card-title">Connect a device</h3>
          <p className="card-subtitle">
            Desktop mirroring requires Android Developer Options and authorized debugging.
            Android-to-Android TouchBridge does not need debugging.
          </p>
        </div>
        <div className="row-wrap" role="tablist" aria-label="Connection method">
          <button
            type="button"
            role="tab"
            aria-selected={mode === 'usb'}
            className={`btn ${mode === 'usb' ? 'btn-primary' : ''}`}
            onClick={() => setMode('usb')}
          >
            USB cable
          </button>
          <button
            type="button"
            role="tab"
            aria-selected={mode === 'wifi'}
            className={`btn ${mode === 'wifi' ? 'btn-primary' : ''}`}
            onClick={() => setMode('wifi')}
          >
            Wireless Wi-Fi
          </button>
        </div>
      </div>

      {mode === 'usb' ? (
        <div className="card-subtitle" style={{ display: 'flex', flexDirection: 'column', gap: 6 }}>
          <div><strong>1.</strong> Connect your phone or tablet with a data-capable USB cable (not charge-only).</div>
          <div><strong>2.</strong> On Android, open <strong>Settings &rarr; Developer options &rarr; USB debugging</strong> and turn it on.</div>
          <div><strong>3.</strong> Unlock the device and tap <strong>Allow</strong> on the <em>Allow USB debugging?</em> prompt.</div>
          <div><strong>4.</strong> Your device will appear below automatically &mdash; click <strong>Open Screen</strong>.</div>
        </div>
      ) : (
        <div style={{ display: 'flex', flexDirection: 'column', gap: 12 }}>
          <div className="row-wrap" style={{ justifyContent: 'space-between', alignItems: 'center' }}>
            <span className="card-subtitle">
              On Android, open <strong>Developer options &rarr; Wireless debugging</strong> on the same Wi-Fi.
            </span>
            <button
              type="button"
              className="btn"
              onClick={() => setShowPairing((prev) => !prev)}
            >
              {showPairing ? 'Hide first-time pairing' : 'First-time pairing (6-digit code)'}
            </button>
          </div>

          {showPairing && (
            <form
              onSubmit={(e) => void handlePair(e)}
              style={{
                display: 'flex',
                flexDirection: 'column',
                gap: 8,
                padding: 12,
                borderRadius: 10,
                background: 'var(--elevated)',
                border: '1px solid var(--border)',
              }}
            >
              <div className="card-subtitle">
                <strong>Step 1 &mdash; First-time pairing:</strong> Tap{' '}
                <em>Pair device with pairing code</em> on Android and enter those values below.
              </div>
              <div className="field-row">
                <div className="field" style={{ flex: 2 }}>
                  <label htmlFor="wifi-pair-host">Pairing IP address</label>
                  <input
                    id="wifi-pair-host"
                    className="input mono"
                    placeholder="e.g. 192.168.1.50"
                    value={pairHost}
                    onChange={(e) => setPairHost(e.target.value)}
                    disabled={disabled || busy}
                  />
                </div>
                <div className="field" style={{ flex: 1 }}>
                  <label htmlFor="wifi-pair-port">Pairing port</label>
                  <input
                    id="wifi-pair-port"
                    className="input mono"
                    placeholder="e.g. 37821"
                    value={pairPort}
                    onChange={(e) => setPairPort(e.target.value)}
                    disabled={disabled || busy}
                  />
                </div>
                <div className="field" style={{ flex: 1 }}>
                  <label htmlFor="wifi-pair-code">6-digit code</label>
                  <input
                    id="wifi-pair-code"
                    className="input mono"
                    placeholder="123456"
                    maxLength={6}
                    value={pairCode}
                    onChange={(e) => setPairCode(e.target.value)}
                    disabled={disabled || busy}
                  />
                </div>
                <button
                  type="submit"
                  className="btn btn-primary"
                  disabled={
                    disabled || busy || !pairHost.trim() || !pairPort.trim() || pairCode.trim().length !== 6
                  }
                >
                  Pair device
                </button>
              </div>
            </form>
          )}

          <form onSubmit={(e) => void handleConnect(e)} className="field-row">
            <div className="field" style={{ flex: 2 }}>
              <label htmlFor="wifi-connect-host">Device IP address</label>
              <input
                id="wifi-connect-host"
                className="input mono"
                placeholder="e.g. 192.168.1.50"
                value={connectHost}
                onChange={(e) => setConnectHost(e.target.value)}
                disabled={disabled || busy}
              />
            </div>
            <div className="field" style={{ flex: 1 }}>
              <label htmlFor="wifi-connect-port">Connection port</label>
              <input
                id="wifi-connect-port"
                className="input mono"
                placeholder="e.g. 44465"
                value={connectPort}
                onChange={(e) => setConnectPort(e.target.value)}
                disabled={disabled || busy}
              />
            </div>
            <button
              type="submit"
              className="btn btn-primary"
              disabled={disabled || busy || !connectHost.trim() || !connectPort.trim()}
            >
              Connect
            </button>
          </form>

          <div className="card-subtitle">
            Note: The <strong>connection port</strong> is different from the pairing port and changes
            when Wireless debugging restarts.
          </div>

          {(recentWirelessEndpoints.length > 0 || mdnsEndpoints.length > 0) && (
            <div className="row-wrap">
              {recentWirelessEndpoints.map((ep) => (
                <button
                  key={ep}
                  type="button"
                  className="btn"
                  onClick={() => prefillConnect(ep)}
                  title="Prefill last connected wireless endpoint"
                >
                  Recent: <span className="mono">{ep}</span>
                </button>
              ))}
              {mdnsEndpoints.map((svc) => (
                <button
                  key={`${svc.serviceName}-${svc.hostPort}`}
                  type="button"
                  className="btn"
                  onClick={() => prefillConnect(svc.hostPort)}
                >
                  Discovered: <span className="mono">{svc.hostPort}</span>
                </button>
              ))}
            </div>
          )}

          {mdnsEndpoints.length === 0 && (
            <div className="card-subtitle">
              Automatic discovery found no wireless devices on this network (common on campus or
              guest Wi-Fi). Enter the IP and connection port shown in Wireless debugging above.
            </div>
          )}
        </div>
      )}
    </section>
  );
};
