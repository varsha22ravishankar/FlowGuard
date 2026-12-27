export const env = {
  apiBaseUrl: (import.meta.env.VITE_API_BASE_URL ?? '').replace(/\/+$/, ''),
  appName: import.meta.env.VITE_APP_NAME ?? 'FlowGuard',
  appEnv: import.meta.env.VITE_APP_ENV ?? import.meta.env.MODE,
} as const;
