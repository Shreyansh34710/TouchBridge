import fs from 'node:fs';
import path from 'node:path';
import { DEFAULT_DESKTOP_SETTINGS, DesktopSettings } from '../shared/contracts';
import { sanitizeDesktopSettings } from '../shared/validation';

export class SettingsStore {
  private readonly filePath: string;
  private current: DesktopSettings;

  constructor(storageDir: string) {
    this.filePath = path.join(storageDir, 'touchbridge-desktop-settings.json');
    this.current = this.loadFromDisk();
  }

  getSettings(): DesktopSettings {
    return { ...this.current };
  }

  update(partial: Partial<DesktopSettings>): DesktopSettings {
    const merged = sanitizeDesktopSettings({ ...this.current, ...partial }, this.current);
    this.current = merged;
    this.saveToDisk(merged);
    return { ...this.current };
  }

  private loadFromDisk(): DesktopSettings {
    try {
      if (!fs.existsSync(this.filePath)) {
        return { ...DEFAULT_DESKTOP_SETTINGS };
      }
      const raw = fs.readFileSync(this.filePath, 'utf8');
      const parsed: unknown = JSON.parse(raw);
      return sanitizeDesktopSettings(parsed, DEFAULT_DESKTOP_SETTINGS);
    } catch {
      return { ...DEFAULT_DESKTOP_SETTINGS };
    }
  }

  private saveToDisk(settings: DesktopSettings): void {
    try {
      fs.mkdirSync(path.dirname(this.filePath), { recursive: true });
      fs.writeFileSync(this.filePath, `${JSON.stringify(settings, null, 2)}\n`, 'utf8');
    } catch {
      // Fail softly; runtime settings remain active in memory.
    }
  }
}
