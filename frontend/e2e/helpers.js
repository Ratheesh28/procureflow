import { expect, request as pwRequest } from '@playwright/test';

export const BASE = process.env.E2E_BASE_URL || 'http://localhost:5173';
const PASSWORD = process.env.E2E_DEMO_PASSWORD;
export const email = (who) => `${who}@procureflow.example`;

/** One id per run keeps titles unique, so reruns never confuse old and new requests. */
export const RUN = Date.now().toString(36);
export const title = (name) => `E2E ${RUN} ${name}`;

const rupees = new Intl.NumberFormat('en-IN', { minimumFractionDigits: 2, maximumFractionDigits: 2 });
/** 710097 (paise) -> "₹7,100.97", the way the UI prints it. */
export const inr = (cents) => `${cents < 0 ? '-' : ''}₹${rupees.format(Math.abs(cents) / 100)}`;
export const cents = (amount) => Math.round(Number(amount) * 100);

/** An API session that behaves like the browser: cookie jar, CSRF token fetched before login and again after. */
export async function apiAs(who) {
  const ctx = await pwRequest.newContext({ baseURL: BASE });
  let csrf = await (await ctx.get('/api/auth/csrf')).json();
  const login = await ctx.post('/api/auth/login', { form: { email: email(who), password: PASSWORD }, headers: { [csrf.headerName]: csrf.token } });
  expect(login.status(), `API login as ${who}`).toBe(200);
  csrf = await (await ctx.get('/api/auth/csrf')).json();
  const withToken = () => ({ [csrf.headerName]: csrf.token });
  const call = async (method, path, data) => {
    const response = await ctx.fetch(path, { method, data, headers: method === 'GET' ? {} : withToken() });
    const text = await response.text();
    return { status: response.status(), body: text ? JSON.parse(text) : null };
  };
  return {
    who,
    ctx,
    get: (path) => call('GET', path),
    post: (path, data) => call('POST', path, data),
    put: (path, data) => call('PUT', path, data),
    postWithoutCsrf: async (path, data) => {
      const response = await ctx.fetch(path, { method: 'POST', data });
      return { status: response.status() };
    },
    dispose: () => ctx.dispose(),
  };
}

export async function expectOk(promise, status = 200) {
  const result = await promise;
  expect(result.status, JSON.stringify(result.body)).toBe(status);
  return result.body;
}

export const item = (itemName, quantity, unitPrice) => ({ itemName, quantity, unitPrice });

/** Creates a draft (and optionally submits it) through the API as `api`'s user. Returns the request. */
export async function makeRequest(api, name, items, { submit = true } = {}) {
  const created = await expectOk(api.post('/api/requests', { title: title(name), justification: `Synthetic test data (${name}).`, items }), 201);
  return submit ? expectOk(api.post(`/api/requests/${created.id}/submit`)) : created;
}

export async function budgetOf(api, department) {
  const budgets = await expectOk(api.get('/api/budgets'));
  const b = budgets.find((x) => x.departmentName === department);
  expect(b, `budget of ${department}`).toBeTruthy();
  return { id: b.departmentId, allocated: cents(b.allocatedAmount), committed: cents(b.committedAmount), available: cents(b.availableAmount) };
}

/**
 * A request's approval history, oldest first. GET /api/requests/{id}/history is documented and implemented
 * as oldest first (ORDER BY acted_at ASC); this sorts again (time, then id) so a tie can never reorder it.
 */
export async function historyOf(api, id) {
  const rows = await expectOk(api.get(`/api/requests/${id}/history`));
  return rows.sort((a, b) => new Date(a.actedAt) - new Date(b.actedAt) || a.id - b.id);
}
export const actionsOf = async (api, id) => (await historyOf(api, id)).map((h) => h.action);
/** Each entry as { action, from, to, by, comments }: who did what, and the status before and after. */
export const historyShapeOf = async (api, id) =>
  (await historyOf(api, id)).map((h) => ({ action: h.action, from: h.previousStatus, to: h.resultingStatus, by: h.actedBy.fullName, comments: h.comments ?? null }));

export const statusOf = async (api, id) => (await expectOk(api.get(`/api/requests/${id}`))).status;

/** Finance tops a department's allocation up (an audited change) so tests never depend on leftover funds. */
export async function ensureAvailable(finance, department, minimumCents) {
  const b = await budgetOf(finance, department);
  if (b.available >= minimumCents) return b;
  const target = (b.committed + minimumCents + 5_000_000) / 100; // keep a margin
  await expectOk(finance.put(`/api/budgets/${b.id}/allocation`, { allocatedAmount: target, reason: `E2E ${RUN} top-up so tests have funds` }));
  return budgetOf(finance, department);
}

/** Opens a fresh browser context signed in through the real login form. */
export async function openAs(browser, who, { viewport } = {}) {
  const context = await browser.newContext(viewport ? { viewport } : {});
  const page = await context.newPage();
  await signIn(page, who);
  return { context, page };
}

export async function signIn(page, who) {
  await page.goto('/login');
  await page.getByLabel('Email', { exact: true }).fill(email(who));
  await page.getByLabel('Password', { exact: true }).fill(PASSWORD);
  await page.getByRole('button', { name: 'Sign in' }).click();
  await expect(page.getByText(/^Welcome back/)).toBeVisible();
}

/** Fills one builder row (0-based index). */
export async function fillItem(page, index, name, quantity, unitPrice) {
  const row = page.locator('.item-row').nth(index);
  await row.getByLabel(`Item ${index + 1} name`).fill(name);
  await row.getByLabel('Quantity').fill(String(quantity));
  await row.getByLabel('Unit price (INR)').fill(String(unitPrice));
}

export async function fillBasics(page, name, justification = 'Synthetic end-to-end test data.') {
  await page.getByLabel('Title', { exact: true }).fill(title(name));
  await page.getByLabel('Business justification').fill(justification);
}

export const dialog = (page) => page.getByRole('dialog');

/**
 * Finds one request in an approval queue. The queue pages eight rows at a time, oldest first, and the test
 * database keeps every earlier run's requests, so a new request is often NOT on page 1. The queue's own search
 * (title, requester or department) narrows it to the exact unique title; the row is then checked against the
 * intended id and title. Returns the row locator.
 */
export async function findInQueue(page, request) {
  const search = page.getByRole('searchbox', { name: 'Search the queue' });
  await search.fill(request.title);
  const row = page.getByRole('row').filter({ has: page.getByRole('button', { name: `Approve request ${request.id}` }) });
  await expect(row, `request ${request.id} in the queue`).toHaveCount(1);
  await expect(row).toContainText(request.title);
  await expect(row).toContainText(`#${request.id}`);
  return row;
}

/** Search the queue for a title that must NOT be listed (own requests, other departments): no rows, not "page 1 has none". */
export async function expectAbsentFromQueue(page, request) {
  const search = page.getByRole('searchbox', { name: 'Search the queue' });
  const empty = page.getByRole('heading', { name: 'You are all caught up' });
  await expect(search.or(empty)).toBeVisible(); // the page has loaded: either a queue or an empty queue
  if (await search.isVisible()) {
    await search.fill(request.title);
    await expect(page.getByRole('heading', { name: 'No matches' })).toBeVisible();
  }
  await expect(page.getByRole('button', { name: `Approve request ${request.id}` })).toHaveCount(0);
}
