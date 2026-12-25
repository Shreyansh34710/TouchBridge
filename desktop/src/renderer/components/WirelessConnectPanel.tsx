import React, { useState } from 'react';
import { MdnsDiscoveredEndpoint } from '../../shared/contracts';

interface WirelessConnectPanelProps {
  disabled: boolean;
  mdnsEndpoints: MdnsDiscoveredEndpoint[];
  recentWirelessEndpoints: string[];
  onPair: (host: string, port: number, pairingCode: string) => Promise<void>;
  onConnect: (host: string, port: number) => Promise<void>;
}

export const WirelessConnectPanel: React.FC<WirelessConnectPanelProps> = ({
  disabled,
  mdnsEndpoints,
  recentWirelessEndpoints,
  onPair,
  onConnect,
}) => {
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
    } finally {
      setBusy(false);
    }
  };

  return (
    <section className="card" aria-label="Authorized Wireless Debugging">
      <div className="card-header">
        <div>
          <h3 className="card-title">Authorized Wireless Debugging</h3>
          <p className="card-subtitle">
            Pair and connect using Android Developer Options &rarr; Wireless Debugging. No legacy{' '}
            <span className="mono">adb tcpip 5555</span> exposure is used.
          </p>
        </div>
        <button
          type="button"
          className="btn"
          onClick={() => setShowPairing((prev) => !prev)}
        >
          {showPairing ? 'Hide First-Time Pairing' : 'First-Time Pair (6-digit Code)'}
        </button>
      </div>

      <form onSubmit={(e) => void handleConnect(e)} className="field-row">
        <div className="field" style={{ flex: 2 }}>
          <label htmlFor="wifi-connect-host">Device Wi-Fi IP Address</label>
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
          <label htmlFor="wifi-connect-port">Wireless Debugging Port</label>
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
          Connect Wireless
        </button>
      </form>

      {(recentWirelessEndpoints.length > 0 || mdnsEndpoints.length > 0) && (
        <div className="row-wrap">
          {recentWirelessEndpoints.map((ep) => (
            <button
              key={ep}
              type="button"
              className="btn"
              onClick={() => prefillConnect(ep)}
              title="Prefill last observed wireless endpoint"
            >
              Last Endpoint: <span className="mono">{ep}</span>
            </button>
          ))}
          {mdnsEndpoints.map((svc) => (
            <button
              key={`${svc.serviceName}-${svc.hostPort}`}
              type="button"
              className="btn"
              onClick={() => prefillConnect(svc.hostPort)}
            >
              mDNS: <span className="mono">{svc.hostPort}</span>
            </button>
          ))}
        </div>
      )}

      {mdnsEndpoints.length === 0 && (
        <div className="card-subtitle">
          If your router or campus Wi-Fi blocks mDNS multicast, enter the IP address and rotating
          port directly from Android&rsquo;s Wireless Debugging screen.
        </div>
      )}

      {showPairing && (
        <form
          onSubmit={(e) => void handlePair(e)}
          className="field-row"
          style={{
            paddingTop: 10,
            borderTop: '1px solid var(--border)',
          }}
        >
          <div className="field" style={{ flex: 2 }}>
            <label htmlFor="wifi-pair-host">Pairing IP Address</label>
            <input
              id="wifi-pair-host"
              className="input mono"
              placeholder="From 'Pair device with pairing code'"
              value={pairHost}
              onChange={(e) => setPairHost(e.target.value)}
              disabled={disabled || busy}
            />
          </div>
          <div className="field" style={{ flex: 1 }}>
            <label htmlFor="wifi-pair-port">Pairing Port</label>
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
            <label htmlFor="wifi-pair-code">6-Digit Code</label>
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
            Authorize Pair
          </button>
        </form>
      )}
    </section>
  );
};
