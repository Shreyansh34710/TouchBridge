/// <reference types="vite/client" />

import { DesktopBridgeApi } from '../shared/contracts';

declare global {
  interface Window {
    touchbridgeDesktop: DesktopBridgeApi;
  }
}
