import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { describe, expect, it } from 'vitest';
import { DiagnosticsLogger, redactSensitiveText } from '../src/main/diagnosticsLogger';
import { SettingsStore } from '../src/main/settingsStore';
import { computeWindowBoundsForSlot } from '../src/main/workspaceArrangement';
import { DEFAULT_DESKTOP_SETTINGS } from '../src/shared/contracts';
import {
  sanitizeDesktopSettings,
  sessionSettingsRequireRestart,
  validateAdbSerial,
  validateConnectWirelessRequest,
  validatePairWirelessRequest,
} from '../src/shared/validation';

describe('Security validation, settings sanitization & redaction', () => {
  it('rejects shell metacharacters, flag injection, and invalid network params', () => {
    expect(() => validateAdbSerial('-H evil')).toThrow();
    expect(() => validateAdbSerial('ABC;rm -rf /')).toThrow();
    expect(() => validateAdbSerial('192.0.2.56$(id)')).toThrow();
    expect(validateAdbSerial('192.0.2.56:39411')).toBe('192.0.2.56:39411');

    expect(() =>
      validateConnectWirelessRequest({ host: '999.0.0.1', port: 4444 }),
    ).toThrow();
    expect(() =>
      validateConnectWirelessRequest({ host: '192.0.2.190', port: 70000 }),
    ).toThrow();
    expect(() =>
      validatePairWirelessRequest({ host: '192.0.2.190', port: 37821, pairingCode: '12ab' }),
    ).toThrow();

    expect(
      validatePairWirelessRequest({ host: '192.0.2.190', port: 37821, pairingCode: '482910' }),
    ).toEqual({
      host: '192.0.2.190',
      port: 37821,
      pairingCode: '482910',
    });
  });

  it('redacts 6-digit pairing codes in structured diagnostics logs', () => {
    const logger = new DiagnosticsLogger();
    const entry = logger.info('adb', 'Running adb pair 192.0.2.190:37821 482910');
    expect(entry.message).not.toContain('482910');
    expect(entry.message).toContain('******');
    expect(redactSensitiveText('pairingCode=991122&host=10.0.0.1')).toBe(
      'pairingCode=******&host=10.0.0.1',
    );
  });

  it('clamps settings cleanly, recovers from corrupt storage, and classifies restart requirements', () => {
    const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'tb-settings-'));
    try {
      const file = path.join(dir, 'touchbridge-desktop-settings.json');
      fs.writeFileSync(file, '{corrupt json', 'utf8');
      const store = new SettingsStore(dir);
      expect(store.getSettings()).toEqual(DEFAULT_DESKTOP_SETTINGS);

      const updated = store.update({
        qualityPreset: 'custom',
        maxSize: 99999,
        videoBitRateMbps: 100,
        maxFps: 5,
        themeMode: 'light',
      });
      expect(updated.maxSize).toBe(2560);
      expect(updated.videoBitRateMbps).toBe(24);
      expect(updated.maxFps).toBe(15);
      expect(updated.themeMode).toBe('light');

      expect(
        sessionSettingsRequireRestart(DEFAULT_DESKTOP_SETTINGS, {
          ...DEFAULT_DESKTOP_SETTINGS,
          themeMode: 'light',
        }),
      ).toBe(false);
      expect(
        sessionSettingsRequireRestart(DEFAULT_DESKTOP_SETTINGS, {
          ...DEFAULT_DESKTOP_SETTINGS,
          viewOnly: true,
        }),
      ).toBe(true);
      expect(() =>
        sanitizeDesktopSettings({ customAdbPath: 'bad\0path' }, DEFAULT_DESKTOP_SETTINGS),
      ).toThrow(/control characters/);
    } finally {
      fs.rmSync(dir, { recursive: true, force: true });
    }
  });

  it('computes non-overlapping side-by-side workspace slots inside macOS workArea', () => {
    const workArea = { x: 0, y: 25, width: 1512, height: 920 };
    const left = computeWindowBoundsForSlot(workArea, 0, 2, 'side_by_side', '720x1600');
    const right = computeWindowBoundsForSlot(workArea, 1, 2, 'side_by_side', '1200x1920');
    expect(left).toBeDefined();
    expect(right).toBeDefined();
    expect(left!.x + left!.width).toBeLessThanOrEqual(right!.x);
    expect(right!.x + right!.width).toBeLessThanOrEqual(workArea.width);
  });
});
