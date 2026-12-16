import { defineConfig } from '@playwright/test';

// End-to-end tests drive the real React app and the real Spring Boot API (isolated, _test database).
// Start everything with scripts/run-fullstack-verification.ps1; it sets the variables used here.
// No trace files are kept: a trace records typed text, which would include the demo password.
// Set by the launcher's -Production mode: the packaged application over local HTTPS (self-signed).
const production = process.env.E2E_PRODUCTION === 'true';

export default defineConfig({
  testDir: './e2e',
  timeout: 60_000,
  expect: { timeout: 10_000 },
  fullyParallel: false,
  workers: 1,
  retries: 0,
  // Each run writes to its own folders (the launcher sets E2E_REPORT_DIR / E2E_RESULTS_DIR), so the screenshot run
  // never overwrites the failure evidence of the test run. Playwright empties outputDir at the start of a run.
  outputDir: process.env.E2E_RESULTS_DIR || 'test-results',
  reporter: [['list'], ['html', { open: 'never', outputFolder: process.env.E2E_REPORT_DIR || 'playwright-report' }]],
  globalSetup: './e2e/global-setup.js',
  use: {
    baseURL: process.env.E2E_BASE_URL || 'http://localhost:5173',
    channel: process.env.E2E_BROWSER_CHANNEL || 'msedge', // the Edge/Chrome already installed: no browser download
    trace: 'off',
    ignoreHTTPSErrors: production, // the certificate is created for this one local run
    screenshot: 'only-on-failure',
  },
  projects: [
    { name: 'e2e', testIgnore: production ? /screenshots\.spec\.js/ : /(screenshots|production)\.spec\.js/ },
    { name: 'screenshots', testMatch: /screenshots\.spec\.js/ },
  ],
});
