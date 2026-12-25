import { DiagnosticLogEntry } from '../shared/contracts';

const MAX_LOG_ENTRIES = 200;

export function redactSensitiveText(message: string): string {
  // Mask 6-digit pairing codes that appear after `adb pair <host>:<port>`
  return message
    .replace(/(\bpair\s+[a-zA-Z0-9.:_-]+\s+)\d{6}\b/g, '$1******')
    .replace(/\b(pairingCode=)[^\s&]+/gi, '$1******');
}

export class DiagnosticsLogger {
  private readonly entries: DiagnosticLogEntry[] = [];
  private seq = 0;

  log(
    level: DiagnosticLogEntry['level'],
    category: DiagnosticLogEntry['category'],
    message: string,
  ): DiagnosticLogEntry {
    this.seq += 1;
    const entry: DiagnosticLogEntry = {
      id: `log-${this.seq}`,
      timestampIso: new Date().toISOString(),
      level,
      category,
      message: redactSensitiveText(message.trim()),
    };
    this.entries.push(entry);
    if (this.entries.length > MAX_LOG_ENTRIES) {
      this.entries.splice(0, this.entries.length - MAX_LOG_ENTRIES);
    }
    return entry;
  }

  info(category: DiagnosticLogEntry['category'], message: string): DiagnosticLogEntry {
    return this.log('info', category, message);
  }

  warn(category: DiagnosticLogEntry['category'], message: string): DiagnosticLogEntry {
    return this.log('warn', category, message);
  }

  error(category: DiagnosticLogEntry['category'], message: string): DiagnosticLogEntry {
    return this.log('error', category, message);
  }

  list(): DiagnosticLogEntry[] {
    return [...this.entries];
  }

  clear(): void {
    this.entries.length = 0;
  }
}
