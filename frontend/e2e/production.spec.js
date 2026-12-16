// Checks that only make sense against the packaged application (one origin, prod profile, HTTPS).
// Run by scripts/run-fullstack-verification.ps1 -Production; skipped for the Vite development server.
import { test, expect } from '@playwright/test';
import { RUN, email, openAs, signIn } from './helpers.js';

test.describe('production packaging', () => {
  test('pages open and refresh directly, under the strict content security policy', async ({ browser }) => {
    const context = await browser.newContext();
    const page = await context.newPage();
    const problems = [];
    page.on('console', (message) => {
      if (/content security policy/i.test(message.text())) problems.push(message.text());
    });
    page.on('pageerror', (error) => problems.push(error.message));

    await signIn(page, 'finance');
    for (const [path, heading] of [['/budgets', /budget/i], ['/budget-history', /history/i], ['/approvals', /approval/i], ['/requests', /requests/i]]) {
      const response = await page.goto(path);
      expect(response.status(), path).toBe(200);
      await expect(page.getByRole('heading', { level: 1, name: heading }), path).toBeVisible();
      await page.reload();
      await expect(page.getByRole('heading', { level: 1, name: heading }), `${path} after refresh`).toBeVisible();
    }
    await page.goto('/dashboard');
    await expect(page.locator('.recharts-surface').first()).toBeVisible(); // charts draw
    const fontLoaded = await page.evaluate(async () => {
      await document.fonts.ready;
      return [...document.fonts].some((f) => f.family.includes('IBM Plex Sans') && f.status === 'loaded');
    });
    expect(fontLoaded, 'the self-hosted font loaded').toBe(true);
    expect(problems).toEqual([]);
    await context.close();
  });

  test('the session cookie is Secure and the security headers are present', async ({ browser }) => {
    const { context, page } = await openAs(browser, 'employee.it');
    const cookie = (await context.cookies()).find((c) => c.name === 'JSESSIONID');
    expect(cookie.secure).toBe(true);
    expect(cookie.httpOnly).toBe(true);
    expect(cookie.sameSite).toBe('Lax');

    const headers = (await page.goto('/dashboard')).headers();
    expect(headers['content-security-policy']).toContain("default-src 'self'");
    expect(headers['content-security-policy']).not.toContain('unsafe-inline');
    expect(headers['strict-transport-security']).toContain('max-age=');
    expect(headers['x-content-type-options']).toBe('nosniff');
    expect(headers['x-frame-options']).toBe('DENY');
    expect(headers['referrer-policy']).toBe('no-referrer');
    expect((await page.request.get('/api/auth/me')).headers()['cache-control']).toContain('no-store');
    await context.close();
  });

  test('health is public, and missing things are not answered with the application', async ({ request }) => {
    const health = await request.get('/actuator/health/readiness');
    expect(health.status()).toBe(200);
    expect(await health.json()).toEqual({ status: 'UP' });

    for (const path of ['/api/no-such-endpoint', '/actuator/env', '/no-such-page']) {
      const response = await request.get(path);
      expect(response.status(), path).toBe(401);
      expect(response.headers()['content-type'], path).toContain('application/json');
    }
    const asset = await request.get('/assets/no-such-file.js');
    expect(asset.status()).toBe(404);
    expect(await asset.text()).not.toContain('<div id="root">');
  });

  // Uses an address that does not exist, so no real account is slowed down.
  test('repeated failed sign-ins are stopped with a clear message', async ({ page }) => {
    await page.goto('/login');
    await page.getByLabel('Email', { exact: true }).fill(email(`nobody.${RUN}`));
    await page.getByLabel('Password', { exact: true }).fill('not-a-real-password');
    const submit = page.getByRole('button', { name: 'Sign in' });
    for (let attempt = 1; attempt <= 6; attempt++) {
      const answered = page.waitForResponse((r) => r.url().endsWith('/api/auth/login'));
      await submit.click();
      const response = await answered;
      expect(response.status(), `attempt ${attempt}`).toBe(attempt <= 5 ? 401 : 429);
      await expect(submit).toBeEnabled();
      if (attempt === 6) expect(Number(response.headers()['retry-after'])).toBeGreaterThan(0);
    }
    await expect(page.getByRole('alert')).toHaveText(/Too many sign-in attempts\. Try again in \d+ minutes?\./);
  });
});
