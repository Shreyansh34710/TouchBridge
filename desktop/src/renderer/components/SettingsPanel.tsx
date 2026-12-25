import React, { useState } from 'react';
import {
  DesktopSettings,
  InputControlMode,
  OrientationLock,
  QUALITY_PRESETS,
  QualityPresetId,
} from '../../shared/contracts';

interface SettingsPanelProps {
  settings: DesktopSettings;
  activeSessionCount: number;
  onUpdateSettings: (partial: Partial<DesktopSettings>) => Promise<void>;
}

export const SettingsPanel: React.FC<SettingsPanelProps> = ({
  settings,
  activeSessionCount,
  onUpdateSettings,
}) => {
  const [customAdb, setCustomAdb] = useState(settings.customAdbPath);
  const [customScrcpy, setCustomScrcpy] = useState(settings.customScrcpyPath);

  const selectPreset = (presetId: QualityPresetId) => {
    const preset = QUALITY_PRESETS.find((p) => p.id === presetId);
    if (!preset) {
      void onUpdateSettings({ qualityPreset: 'custom' });
      return;
    }
    void onUpdateSettings({
      qualityPreset: preset.id,
      maxSize: preset.maxSize,
      videoBitRateMbps: preset.videoBitRateMbps,
      maxFps: preset.maxFps,
    });
  };

  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: 16 }}>
      {activeSessionCount > 0 && (
        <div className="notice-banner notice-warning">
          <span>
            Changes to stream quality, input mode, view-only, always-on-top, audio, or orientation
            lock apply to newly launched windows or after clicking <strong>Restart Window</strong>.
            Live window resizing, Split View, and Android hardware rotation adapt dynamically without
            restarting.
          </span>
        </div>
      )}

      <section className="card">
        <div className="card-header">
          <div>
            <h3 className="card-title">Video Quality & Frame Rate Presets</h3>
            <p className="card-subtitle">
              Requires session restart for already-open device windows.
            </p>
          </div>
        </div>

        <div className="row-wrap">
          {QUALITY_PRESETS.map((preset) => (
            <button
              key={preset.id}
              type="button"
              className={`btn ${settings.qualityPreset === preset.id ? 'btn-primary' : ''}`}
              onClick={() => selectPreset(preset.id)}
              title={preset.description}
            >
              {preset.label}
            </button>
          ))}
          <button
            type="button"
            className={`btn ${settings.qualityPreset === 'custom' ? 'btn-primary' : ''}`}
            onClick={() => selectPreset('custom')}
          >
            Custom
          </button>
        </div>

        <div className="field-row">
          <div className="field">
            <label htmlFor="max-size-select">Resolution Cap (--max-size)</label>
            <select
              id="max-size-select"
              className="select"
              value={settings.maxSize}
              onChange={(e) =>
                void onUpdateSettings({
                  qualityPreset: 'custom',
                  maxSize: Number(e.target.value),
                })
              }
            >
              <option value={0}>Native (0 = unscaled)</option>
              <option value={1920}>1920 px</option>
              <option value={1600}>1600 px</option>
              <option value={1280}>1280 px</option>
              <option value={1024}>1024 px</option>
              <option value={800}>800 px</option>
            </select>
          </div>

          <div className="field">
            <label htmlFor="bitrate-input">Video Bitrate ({settings.videoBitRateMbps} Mbps)</label>
            <input
              id="bitrate-input"
              type="range"
              min={2}
              max={24}
              step={2}
              value={settings.videoBitRateMbps}
              onChange={(e) =>
                void onUpdateSettings({
                  qualityPreset: 'custom',
                  videoBitRateMbps: Number(e.target.value),
                })
              }
            />
          </div>

          <div className="field">
            <label htmlFor="fps-select">Max FPS (--max-fps)</label>
            <select
              id="fps-select"
              className="select"
              value={settings.maxFps}
              onChange={(e) =>
                void onUpdateSettings({
                  qualityPreset: 'custom',
                  maxFps: Number(e.target.value),
                })
              }
            >
              <option value={60}>60 fps</option>
              <option value={45}>45 fps</option>
              <option value={30}>30 fps</option>
              <option value={24}>24 fps</option>
              <option value={15}>15 fps</option>
            </select>
          </div>
        </div>
      </section>

      <section className="card">
        <h3 className="card-title">Interaction, Window & Power Flags</h3>

        <div className="toggle-row">
          <div>
            <strong>View-Only Mode (--no-control)</strong>
            <span>Mirror screen without injecting Mac mouse or keyboard events.</span>
          </div>
          <input
            aria-label="View-Only Mode"
            type="checkbox"
            checked={settings.viewOnly}
            onChange={(e) => void onUpdateSettings({ viewOnly: e.target.checked })}
          />
        </div>

        <div className="toggle-row">
          <div>
            <strong>Always on Top (--always-on-top)</strong>
            <span>Keep live Android device windows floating above regular desktop windows.</span>
          </div>
          <input
            aria-label="Always on Top"
            type="checkbox"
            checked={settings.alwaysOnTop}
            onChange={(e) => void onUpdateSettings({ alwaysOnTop: e.target.checked })}
          />
        </div>

        <div className="toggle-row">
          <div>
            <strong>Forward Device Audio</strong>
            <span>Stream live Android audio playback to Mac speakers (uncheck for --no-audio).</span>
          </div>
          <input
            aria-label="Forward Device Audio"
            type="checkbox"
            checked={settings.enableAudio}
            onChange={(e) => void onUpdateSettings({ enableAudio: e.target.checked })}
          />
        </div>

        <div className="toggle-row">
          <div>
            <strong>Stay Awake While Plugged/Mirroring (--stay-awake)</strong>
            <span>Prevent Android from auto-sleeping during active interactive sessions.</span>
          </div>
          <input
            aria-label="Stay Awake"
            type="checkbox"
            checked={settings.stayAwake}
            onChange={(e) => void onUpdateSettings({ stayAwake: e.target.checked })}
          />
        </div>

        <div className="toggle-row">
          <div>
            <strong>Auto-Reconnect Dropped Sessions (Bounded 3x)</strong>
            <span>Retry cleanly up to 3 attempts when ADB connection returns after drop.</span>
          </div>
          <input
            aria-label="Auto-Reconnect"
            type="checkbox"
            checked={settings.autoReconnect}
            onChange={(e) => void onUpdateSettings({ autoReconnect: e.target.checked })}
          />
        </div>

        <div className="field-row">
          <div className="field">
            <label htmlFor="input-mode-select">Mouse &amp; Keyboard Mode</label>
            <select
              id="input-mode-select"
              className="select"
              value={settings.inputMode}
              onChange={(e) =>
                void onUpdateSettings({ inputMode: e.target.value as InputControlMode })
              }
            >
              <option value="sdk">SDK Direct Click &amp; Type (Default)</option>
              <option value="uhid">UHID Virtual HID (Captures Mouse Cursor)</option>
            </select>
          </div>

          <div className="field">
            <label htmlFor="orientation-lock-select">Orientation Lock (--orientation)</label>
            <select
              id="orientation-lock-select"
              className="select"
              value={settings.orientationLock}
              onChange={(e) =>
                void onUpdateSettings({ orientationLock: e.target.value as OrientationLock })
              }
            >
              <option value="auto">Auto (Follow Physical Device)</option>
              <option value="0">Lock 0° (Natural)</option>
              <option value="90">Lock 90°</option>
              <option value="180">Lock 180°</option>
              <option value="270">Lock 270°</option>
            </select>
          </div>
        </div>
      </section>

      <section className="card">
        <h3 className="card-title">Local Binary Path Overrides (Optional)</h3>
        <p className="card-subtitle">
          Leave blank for automatic discovery on macOS Homebrew &amp; Android SDK Platform-Tools.
        </p>
        <div className="field-row">
          <div className="field">
            <label htmlFor="custom-adb-path">Custom ADB Path</label>
            <input
              id="custom-adb-path"
              className="input mono"
              placeholder="Auto-detected"
              value={customAdb}
              onChange={(e) => setCustomAdb(e.target.value)}
            />
          </div>
          <div className="field">
            <label htmlFor="custom-scrcpy-path">Custom scrcpy Path</label>
            <input
              id="custom-scrcpy-path"
              className="input mono"
              placeholder="Auto-detected"
              value={customScrcpy}
              onChange={(e) => setCustomScrcpy(e.target.value)}
            />
          </div>
          <button
            type="button"
            className="btn btn-primary"
            onClick={() =>
              void onUpdateSettings({
                customAdbPath: customAdb.trim(),
                customScrcpyPath: customScrcpy.trim(),
              })
            }
          >
            Save Paths
          </button>
        </div>
      </section>
    </div>
  );
};
