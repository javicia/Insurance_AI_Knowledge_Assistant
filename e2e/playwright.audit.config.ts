import { defineConfig } from '@playwright/test';

import baseConfig from './playwright.config';

/**
 * FASE 33: suite de auditoría, separada de la principal (testDir distinto). Se espera que varios
 * tests fallen hasta que se corrijan los defectos F33-xxx que reproducen.
 * Ejecutar: npx playwright test -c playwright.audit.config.ts
 */
export default defineConfig({
  ...baseConfig,
  testDir: './audit',
  use: { ...baseConfig.use, trace: 'retain-on-failure', screenshot: 'only-on-failure' },
});
