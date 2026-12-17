import type { CapacitorConfig } from '@capacitor/cli';

const config: CapacitorConfig = {
  appId: 'ai.nemotrade.app',
  appName: 'NEMOTRADE AI',
  webDir: 'dist',
  android: {
    allowMixedContent: false,
  },
};

export default config;
