import React from 'react';
import { DependencyCheckResult } from '../../shared/contracts';

interface DependencyBannerProps {
  dependencies: DependencyCheckResult;
  onOpenDiagnostics: () => void;
}

export const DependencyBanner: React.FC<DependencyBannerProps> = ({
  dependencies,
  onOpenDiagnostics,
}) => {
  if (dependencies.ready) return null;

  const missing: string[] = [];
  if (!dependencies.adb.found) {
    missing.push(`ADB: ${dependencies.adb.error ?? 'not found'}`);
  }
  if (!dependencies.scrcpy.found) {
    missing.push(`scrcpy: ${dependencies.scrcpy.error ?? 'not found'}`);
  }

  return (
    <div className="notice-banner notice-error" role="alert">
      <div>
        <strong>Local macOS Dependencies Missing</strong>
        <div className="card-subtitle" style={{ color: 'var(--text)' }}>
          {missing.join(' | ')}
        </div>
      </div>
      <button type="button" className="btn" onClick={onOpenDiagnostics}>
        Inspect Dependencies
      </button>
    </div>
  );
};
