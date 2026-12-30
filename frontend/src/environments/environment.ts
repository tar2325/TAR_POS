import type { GeminiConfig, ReceiptPaperSize } from './environment.types';

export type { ReceiptPaperSize, GeminiConfig } from './environment.types';

function resolveProductionApiUrl(): string {
  if (typeof window === 'undefined') {
    return '/api/v1';
  }
  const host = window.location.hostname;
  if (
    !host ||
    host === 'localhost' ||
    host === '127.0.0.1' ||
    host === 'tar-pos.onrender.com' ||
    /^(192\.168\.|10\.|172\.(1[6-9]|2\d|3[01])\.)/.test(host)
  ) {
    return '/api/v1';
  }
  return 'https://tar-pos.onrender.com/api/v1';
}

export const environment = {
  production: true,
  apiUrl: resolveProductionApiUrl(),
  receiptPaperSize: 'auto' as ReceiptPaperSize,
  gemini: {
    apiKey: '',
    model: 'gemini-2.5-flash',
    enabled: false,
    googleSearchMode: 'always',
    googleSearchDynamicThreshold: 0.3,
  } satisfies GeminiConfig,
};
