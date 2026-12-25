import React from 'react';
import { DependencyCheckResult, ThemeMode } from '../../shared/contracts';

export type NavTab =
  | 'overview'
  | 'sessions'
  | 'transfers'
  | 'productivity'
  | 'settings';

interface SidebarProps {
  activeTab: NavTab;
  onSelectTab: (tab: NavTab) => void;
  deviceCount: number;
  activeSessionCount: number;
  activeTransferCount: number;
  dependencies: DependencyCheckResult;
  themeMode: ThemeMode;
  onChangeTheme: (mode: ThemeMode) => void;
}

export const Sidebar: React.FC<SidebarProps> = ({
  activeTab,
  onSelectTab,
  deviceCount,
  activeSessionCount,
  activeTransferCount,
  dependencies,
  themeMode,
  onChangeTheme,
}) => {
  return (
    <aside className="sidebar" aria-label="TouchBridge Workspace Navigation">
      <div className="brand-box">
        <h1 className="brand-title">TouchBridge</h1>
        <p className="brand-sub">macOS Desktop • 1.0</p>
      </div>

      <nav className="nav-list">
        <button
          type="button"
          className={`nav-btn ${activeTab === 'overview' ? 'active' : ''}`}
          onClick={() => onSelectTab('overview')}
        >
          <span>Overview</span>
          <span className="nav-count">{deviceCount}</span>
        </button>

        <button
          type="button"
          className={`nav-btn ${activeTab === 'sessions' ? 'active' : ''}`}
          onClick={() => onSelectTab('sessions')}
        >
          <span>Live Workspace</span>
          <span className="nav-count">{activeSessionCount}</span>
        </button>

        <button
          type="button"
          className={`nav-btn ${activeTab === 'transfers' ? 'active' : ''}`}
          onClick={() => onSelectTab('transfers')}
        >
          <span>File Transfer</span>
          <span className="nav-count">{activeTransferCount}</span>
        </button>

        <button
          type="button"
          className={`nav-btn ${activeTab === 'productivity' ? 'active' : ''}`}
          onClick={() => onSelectTab('productivity')}
        >
          <span>Shared Tools</span>
        </button>

        <button
          type="button"
          className={`nav-btn ${activeTab === 'settings' ? 'active' : ''}`}
          onClick={() => onSelectTab('settings')}
        >
          <span>Settings</span>
        </button>
      </nav>

      <div className="sidebar-footer">
        <div className="row-wrap" style={{ justifyContent: 'space-between' }}>
          <span className="kv-label">Status</span>
          <span className={`badge ${dependencies.ready ? 'badge-success' : 'badge-error'}`}>
            {dependencies.ready ? 'Ready' : 'Setup Needed'}
          </span>
        </div>
        <div className="field">
          <label htmlFor="theme-select">Appearance</label>
          <select
            id="theme-select"
            className="select"
            value={themeMode}
            onChange={(e) => onChangeTheme(e.target.value as ThemeMode)}
          >
            <option value="dark">Weave Dark</option>
            <option value="light">Weave Light</option>
            <option value="system">System Match</option>
          </select>
        </div>
      </div>
    </aside>
  );
};
