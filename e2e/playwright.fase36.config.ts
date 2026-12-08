import { defineConfig } from '@playwright/test';

import baseConfig from './playwright.config';

/**
 * FASE 36: the existing system suite, run in REAL Google Chrome instead of Playwright's bundled
 * Chromium.
 *
 * Why a separate config rather than editing the base one: `playwright.config.ts` deliberately
 * pins `devices['Desktop Chrome']`, which is a Chromium build with Chrome's user-agent and
 * viewport - not Chrome. That is the right default for CI, because the bundled browser is
 * version-locked to the Playwright release and cannot drift. Overriding it there would make
 * every future run depend on whatever Chrome the host happens to have installed.
 *
 * `channel: 'chrome'` launches the Chrome actually installed on this machine
 * (C:\Program Files\Google\Chrome\Application\chrome.exe), which is what the brief asks for:
 * the browser employees use, not an engine that resembles it. The difference is not cosmetic for
 * this product - the login is a real OAuth2 Authorization Code + PKCE redirect through Keycloak,
 * and cookie/partitioning behaviour across a third-party redirect is one of the things that does
 * diverge between Chromium and shipped Chrome.
 *
 * The timeout is raised from 90 s to 240 s, and that is measured, not padded: one real question
 * through WAF -> gateway -> backend -> Ollama took 56,7 s on this host after the FASE 36
 * inference tuning (llama3.2:3b, 7,6 tokens/s on CPU, no GPU offload), and the assistant spec
 * asks several. 240 s keeps the suite inside the 220 s WAF budget per request while leaving room
 * for a spec that asks more than one question.
 *
 * Run:  npx playwright test -c playwright.fase36.config.ts
 *       npx playwright test -c playwright.fase36.config.ts --headed
 */
export default defineConfig({
  ...baseConfig,
  timeout: 240_000,
  use: {
    ...baseConfig.use,
    trace: 'retain-on-failure',
    screenshot: 'only-on-failure',
  },
  reporter: [['list'], ['html', { open: 'never', outputFolder: 'playwright-report-fase36' }]],
  projects: [
    {
      name: 'chrome',
      use: { ...baseConfig.use, channel: 'chrome' },
    },
  ],
});
