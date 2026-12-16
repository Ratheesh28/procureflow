import { test, expect, request as pwRequest } from '@playwright/test';
import { BASE, apiAs, email, expectOk, fillBasics, fillItem, openAs, signIn, title } from './helpers.js';

const navLinks = (page) => page.getByRole('navigation', { name: 'Primary' }).getByRole('link').allTextContents().then((t) => t.map((s) => s.trim()));

test.describe('authentication against Spring Security', () => {
  test('wrong credentials give one clear error and no session', async ({ page }) => {
    await page.goto('/login');
    await page.getByLabel('Email', { exact: true }).fill(email('employee.it'));
    await page.getByLabel('Password', { exact: true }).fill('definitely-not-the-password');
    await page.getByRole('button', { name: 'Sign in' }).click();
    await expect(page.getByRole('alert')).toHaveText('The email or password is not correct.');
    await expect(page).toHaveURL(/\/login$/);
    expect((await page.request.get('/api/auth/me')).status()).toBe(401);
  });

  test('login form validates before calling the server', async ({ page }) => {
    await page.goto('/login');
    const logins = [];
    page.on('request', (r) => r.url().endsWith('/api/auth/login') && logins.push(r));
    await page.getByRole('button', { name: 'Sign in' }).click();
    await expect(page.getByText('Enter your work email.')).toBeVisible();
    await expect(page.getByText('Enter your password.')).toBeVisible();
    expect(logins).toHaveLength(0);
  });

  // Spring Security masks the CSRF token: every GET /api/auth/csrf returns a DIFFERENT string for the same
  // underlying token, and all of them are accepted. So the tests below never use "different string" as proof of
  // anything; they check which token a request carried and whether the server accepted it. Tokens are compared
  // with booleans only, so a failing assertion cannot print one.
  function recordCsrf(page) {
    const log = []; // in order: { type: 'issued', token } and { type: 'request', method, path, sent }
    let headerName = 'x-csrf-token';
    page.on('response', async (r) => {
      if (new URL(r.url()).pathname !== '/api/auth/csrf') return;
      const entry = { type: 'issued', token: undefined };
      log.push(entry); // logged when the response arrives, so it always precedes the request that depends on it
      const body = await r.json();
      headerName = body.headerName.toLowerCase();
      entry.token = body.token;
    });
    page.on('request', (r) => {
      const path = new URL(r.url()).pathname;
      if (path.startsWith('/api/')) log.push({ type: 'request', method: r.method(), path, sent: r.headers()[headerName] });
    });
    return {
      issued: () => log.filter((e) => e.type === 'issued'),
      requests: (method, path) => log.filter((e) => e.type === 'request' && e.method === method && e.path === path),
      /** The token most recently issued before the given request entry. */
      issuedBefore: (entry) => log.slice(0, log.indexOf(entry)).filter((e) => e.type === 'issued').at(-1),
      indexOfIssued: (n) => log.indexOf(log.filter((e) => e.type === 'issued')[n]),
      indexOf: (entry) => log.indexOf(entry),
    };
  }

  test('login uses the pre-login token, then fetches a fresh one before /me; in-app mutations reuse it', async ({ page }) => {
    const csrf = recordCsrf(page);
    await signIn(page, 'employee.it');
    await expect.poll(() => csrf.issued().length).toBe(2);

    const [login] = csrf.requests('POST', '/api/auth/login');
    const [me] = csrf.requests('GET', '/api/auth/me').slice(-1);
    expect(csrf.indexOfIssued(0) < csrf.indexOf(login), 'token fetched before the login POST').toBe(true);
    expect(csrf.indexOf(login) < csrf.indexOfIssued(1), 'fresh token fetched after the login POST').toBe(true);
    expect(csrf.indexOfIssued(1) < csrf.indexOf(me), 'fresh token fetched before /me').toBe(true);
    expect(login.sent === csrf.issued()[0].token, 'login POST carried the pre-login token').toBe(true);

    // Client-side navigation (no page reload): the in-memory token from the end of login is still the one in use.
    await page.getByRole('link', { name: 'New Request' }).first().click();
    await fillBasics(page, 'csrf in-app');
    await fillItem(page, 0, 'Probe item', 1, '10.00');
    await page.getByRole('button', { name: 'Save draft' }).click();
    await expect(page.getByText('Draft saved.')).toBeVisible();
    const [create] = csrf.requests('POST', '/api/requests');
    expect(create.sent === csrf.issued()[1].token, 'mutation carried the post-login token').toBe(true);
    expect(csrf.issued().length, 'no extra token fetch was needed').toBe(2);
  });

  test('after a page reload the in-memory token is gone: the next mutation fetches a new one and is accepted', async ({ page }) => {
    const csrf = recordCsrf(page);
    await signIn(page, 'employee.it');
    await page.goto('/requests/new'); // full reload: a new JavaScript context, so the token held in memory is gone
    await expect(page.getByRole('heading', { name: 'New purchase request' })).toBeVisible();
    const before = csrf.issued().length;
    await fillBasics(page, 'csrf after reload');
    await fillItem(page, 0, 'Probe item', 1, '10.00');
    await page.getByRole('button', { name: 'Save draft' }).click();
    await expect(page.getByText('Draft saved.')).toBeVisible(); // the server accepted the mutation

    const [create] = csrf.requests('POST', '/api/requests');
    expect(csrf.issued().length, 'one new token was fetched for the first mutation').toBe(before + 1);
    expect(create.sent === csrf.issuedBefore(create).token, 'mutation carried the token fetched just before it').toBe(true);
  });

  test('the server rejects missing, garbage, unrelated-session and pre-login tokens, and changes nothing', async () => {
    const mine = await pwRequest.newContext({ baseURL: BASE });
    const other = await pwRequest.newContext({ baseURL: BASE });
    try {
      const get = async (ctx) => (await ctx.get('/api/auth/csrf')).json();
      const preLogin = await get(mine);
      const login = await mine.post('/api/auth/login', { form: { email: email('employee.it'), password: process.env.E2E_DEMO_PASSWORD }, headers: { [preLogin.headerName]: preLogin.token } });
      expect(login.status(), 'login with the pre-login token').toBe(200);
      const fresh = await get(mine);
      const stranger = await get(other); // a token that belongs to a different, anonymous session

      const draft = (name) => ({ title: title(name), justification: 'Synthetic CSRF test.', items: [{ itemName: 'Probe', quantity: 1, unitPrice: 1 }] });
      const attempts = [
        ['no token', {}],
        ['garbage token', { [fresh.headerName]: 'not-a-real-token' }],
        ['token of another session', { [fresh.headerName]: stranger.token }],
        ['token issued before login (session changed since)', { [fresh.headerName]: preLogin.token }],
      ];
      for (const [label, headers] of attempts) {
        const response = await mine.post('/api/requests', { data: draft(label), headers });
        expect(response.status(), `POST with ${label}`).toBe(403);
      }
      let titles = (await (await mine.get('/api/requests')).json()).map((r) => r.title);
      for (const [label] of attempts) expect(titles.includes(title(label)), `nothing was created for: ${label}`).toBe(false);

      // Positive control, and masking: two different strings from the same session are both valid.
      const second = await get(mine);
      for (const [label, token] of [['fresh token', fresh.token], ['second fresh token', second.token]]) {
        const response = await mine.post('/api/requests', { data: draft(label), headers: { [fresh.headerName]: token } });
        expect(response.status(), `POST with ${label}`).toBe(201);
      }
    } finally {
      await mine.dispose();
      await other.dispose();
    }
  });

  test('session cookie is HttpOnly, nothing secret reaches browser storage, refresh restores the user', async ({ browser }) => {
    const { context, page } = await openAs(browser, 'manager1.it');
    const cookie = (await context.cookies()).find((c) => c.name === 'JSESSIONID');
    expect(cookie.httpOnly).toBe(true);
    expect(cookie.sameSite).toBe('Lax');
    expect(await page.evaluate(() => document.cookie)).not.toContain('JSESSIONID');
    const storage = await page.evaluate(() => JSON.stringify({ ...localStorage }) + JSON.stringify({ ...sessionStorage }));
    expect(/csrf|token|password|JSESSIONID/i.test(storage), 'nothing token-like in localStorage or sessionStorage').toBe(false);

    await page.reload();
    await expect(page.getByText(/^Welcome back/)).toBeVisible();
    await expect(page.locator('.topbar-user')).toContainText('IT Manager One');
    await context.close();
  });

  test('logout ends the session; protected pages and the API then refuse', async ({ browser }) => {
    const { context, page } = await openAs(browser, 'employee.it');
    await page.getByRole('button', { name: 'Sign out' }).click();
    await expect(page.getByRole('heading', { name: 'Sign in' })).toBeVisible();
    await page.goto('/requests');
    await expect(page.getByRole('heading', { name: 'Sign in' })).toBeVisible();
    expect((await page.request.get('/api/requests')).status()).toBe(401);
    await context.close();
  });

  test('an expired session returns to login with a notice and no false success', async ({ browser }) => {
    const { context, page } = await openAs(browser, 'employee.it');
    await context.clearCookies(); // what the browser holds after the server session expired
    await page.getByRole('link', { name: 'My Requests' }).click();
    await expect(page.getByRole('heading', { name: 'Sign in' })).toBeVisible();
    await expect(page.getByText('Your session has ended. Please sign in again.')).toBeVisible();
    await context.close();
  });

  test('unauthenticated visitors cannot open any page', async ({ browser }) => {
    const context = await browser.newContext();
    const page = await context.newPage();
    for (const path of ['/dashboard', '/requests', '/requests/new', '/approvals', '/budgets', '/budget-history']) {
      await page.goto(path);
      await expect(page.getByRole('heading', { name: 'Sign in' }), path).toBeVisible();
    }
    await context.close();
  });

  test('navigation matches the role, and typed URLs for other roles\' pages are refused', async ({ browser }) => {
    const employee = await openAs(browser, 'employee.it');
    expect(await navLinks(employee.page)).toEqual(['Overview', 'My Requests', 'New Request', 'Department Budget']);
    for (const path of ['/approvals', '/budget-history']) {
      await employee.page.goto(path);
      await expect(employee.page.getByText('You do not have access to this page')).toBeVisible();
    }
    await employee.context.close();

    const manager = await openAs(browser, 'manager1.it');
    expect(await navLinks(manager.page)).toEqual(['Overview', 'My Requests', 'New Request', 'Approval Queue', 'Department Budget']);
    await manager.page.goto('/budget-history');
    await expect(manager.page.getByText('You do not have access to this page')).toBeVisible();
    await manager.context.close();

    const finance = await openAs(browser, 'finance');
    expect(await navLinks(finance.page)).toEqual(['Overview', 'My Requests', 'New Request', 'Finance Approval Queue', 'Department Budgets', 'Budget Adjustment History']);
    await finance.context.close();
  });

  test('the API itself refuses what the UI hides (the backend is the authority)', async () => {
    const employee = await apiAs('employee.it');
    expect((await employee.get('/api/approvals/pending')).status).toBe(403);
    const budget = await expectOk(employee.get('/api/budgets'));
    expect((await employee.put(`/api/budgets/${budget[0].departmentId}/allocation`, { allocatedAmount: 1, reason: 'x' })).status).toBe(403);
    expect((await employee.get(`/api/budgets/${budget[0].departmentId}/history`)).status).toBe(403);
    // A POST without the CSRF header is refused even with a valid session.
    expect((await employee.postWithoutCsrf('/api/requests', { title: title('no csrf'), justification: 'x', items: [] })).status).toBe(403);
    // Bad input: 400 with the field named. Unknown request: 404.
    const bad = await employee.post('/api/requests', { title: '  ', justification: 'x', items: [] });
    expect(bad.status).toBe(400);
    expect(bad.body.message).toContain('title');
    expect((await employee.get('/api/requests/999999999')).status).toBe(404);
    await employee.dispose();
  });
});
