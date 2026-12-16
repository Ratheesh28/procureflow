import { request } from '@playwright/test';

// Refuses to run unless the launcher proved it started an isolated backend. These tests create
// requests and change budgets, so they must never reach the main application or database.
export default async function globalSetup(config) {
  const proof = process.env.PROCUREFLOW_ISOLATED_TEST_APP || '';
  const match = /^(\d+):(\d+)$/.exec(proof);
  if (!match) {
    throw new Error('Refusing to run: PROCUREFLOW_ISOLATED_TEST_APP is not set. Use scripts/run-fullstack-verification.ps1.');
  }
  if (Number(match[1]) === 8080) throw new Error('Refusing to run against port 8080 (the main application).');
  if (!process.env.E2E_DEMO_PASSWORD) throw new Error('E2E_DEMO_PASSWORD is not set. Use scripts/run-fullstack-verification.ps1.');

  const baseURL = config.projects[0].use.baseURL;
  const host = new URL(baseURL).hostname;
  if (!['localhost', '127.0.0.1'].includes(host)) throw new Error(`Refusing to run against ${host}: only localhost is allowed.`);
  const api = await request.newContext({ baseURL, ignoreHTTPSErrors: process.env.E2E_PRODUCTION === 'true' });
  try {
    const response = await api.get('/api/auth/csrf').catch(() => null);
    if (!response?.ok()) throw new Error(`Cannot reach the app at ${baseURL} (or its /api proxy).`);
    if (process.env.E2E_PRODUCTION === 'true') {
      // The prod profile never creates demo users, so check once instead of failing test after test.
      const csrf = await response.json();
      const login = await api.post('/api/auth/login', {
        form: { email: 'finance2@procureflow.example', password: process.env.E2E_DEMO_PASSWORD },
        headers: { [csrf.headerName]: csrf.token },
      });
      if (!login.ok()) {
        throw new Error('The demo users cannot sign in. Run the launcher once without -Production (that creates them in the '
          + 'test database), and enter the same demo password.');
      }
    }
  } finally {
    await api.dispose();
  }
}
