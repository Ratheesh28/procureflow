import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { test, expect } from '@playwright/test';
import { apiAs, budgetOf, dialog, ensureAvailable, expectOk, fillBasics, fillItem, item, openAs } from './helpers.js';

// Captures README/portfolio screenshots of the REAL app (React + Spring Boot + the isolated _test database).
// It creates realistic synthetic requests there first. Output: docs/screenshots/.
const OUT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '../../docs/screenshots');
const DESKTOP = { width: 1440, height: 900 };
const MOBILE = { width: 390, height: 844 };

test.describe.configure({ mode: 'serial' });

let finance;
let employee;
let m1;
let detailId;

test.beforeAll(async () => {
  finance = await apiAs('finance');
  employee = await apiAs('employee.it');
  m1 = await apiAs('manager1.it');
  await ensureAvailable(finance, 'IT', 40_000_000);

  const make = async (name, items, submit = true) => {
    const created = await expectOk(employee.post('/api/requests', { title: name, justification: 'Synthetic demonstration data.', items }), 201);
    if (submit) await expectOk(employee.post(`/api/requests/${created.id}/submit`));
    return created.id;
  };
  // One request through the whole journey (Manager then Finance), one rejected, a few waiting, one draft.
  detailId = await make('Developer laptops for Q3 onboarding', [item('Laptop 14-inch', 3, 18500.0), item('Docking station', 3, 4200.0)]);
  await expectOk(m1.post(`/api/requests/${detailId}/approve`, { expectedStatus: 'PENDING_MANAGER', comments: 'Needed for the August joiners.' }));
  await expectOk(finance.post(`/api/requests/${detailId}/approve`, { expectedStatus: 'PENDING_FINANCE', comments: 'Within the Q3 hardware plan.' }));
  const small = await make('Whiteboards for the design room', [item('Whiteboard', 3, 2300.0)]);
  await expectOk(m1.post(`/api/requests/${small}/approve`, { expectedStatus: 'PENDING_MANAGER' }));
  const rejected = await make('Premium conference sponsorship', [item('Sponsor package', 1, 9000.0)]);
  await expectOk(m1.post(`/api/requests/${rejected}/reject`, { expectedStatus: 'PENDING_MANAGER', reason: 'Not part of this quarter\'s approved plan.' }));
  const forward = await make('Ergonomic chairs for the platform team', [item('Ergonomic chair', 12, 4200.0)]);
  await expectOk(m1.post(`/api/requests/${forward}/approve`, { expectedStatus: 'PENDING_MANAGER' }));
  await make('Monitor arms (8 units)', [item('Monitor arm', 8, 1850.0)]);
  await make('Team workshop catering', [item('Catering, per head', 25, 640.0)]);
  await make('Standing desk converters', [item('Converter', 6, 3900.0)], false);

  // Two audited allocation changes so the history page has content.
  const b = await budgetOf(finance, 'IT');
  await expectOk(finance.put(`/api/budgets/${b.id}/allocation`, { allocatedAmount: b.allocated / 100 + 50000, reason: 'Q3 hardware refresh funding' }));
  await expectOk(finance.put(`/api/budgets/${b.id}/allocation`, { allocatedAmount: b.allocated / 100 + 75000, reason: "Annual plan revision" }));
});

test.afterAll(async () => {
  for (const a of [finance, employee, m1]) await a.dispose();
});

// options.fullPage === false keeps the normal viewport (dialogs, login); otherwise the viewport grows to the
// page height so the fixed-height sidebar fills the picture.
async function shot(page, name, options = {}) {
  await page.waitForLoadState('networkidle');
  const { width, height: original } = page.viewportSize();
  if (options.fullPage !== false) {
    const height = await page.evaluate(() => document.documentElement.scrollHeight);
    await page.setViewportSize({ width, height: Math.max(height, original) });
  }
  await page.waitForTimeout(1300); // chart and bar animations
  await page.screenshot({ path: path.join(OUT, `${name}.png`), animations: 'disabled' });
  await page.setViewportSize({ width, height: original });
}

test('login page', async ({ browser }) => {
  const context = await browser.newContext({ viewport: DESKTOP });
  const page = await context.newPage();
  await page.goto('/login');
  await expect(page.getByRole('heading', { name: 'Sign in' })).toBeVisible();
  await shot(page, '01-login', { fullPage: false });
  await context.close();
});

test('employee: dashboard, requests, builder, details', async ({ browser }) => {
  const { context, page } = await openAs(browser, 'employee.it', { viewport: DESKTOP });
  await expect(page.locator('.recent-list li').first()).toBeVisible();
  await shot(page, '02-employee-dashboard');

  await page.goto('/requests');
  await expect(page.locator('.table tbody tr').first()).toBeVisible();
  await shot(page, '03-my-requests');

  await page.goto('/requests/new');
  await fillBasics(page, 'x');
  await page.getByLabel('Title', { exact: true }).fill('Annual security training licences');
  await page.getByLabel('Business justification', { exact: true }).fill('Mandatory compliance training for all engineering staff, renewed yearly.');
  await fillItem(page, 0, 'Training licence (annual)', 40, '1850.00');
  await page.getByRole('button', { name: 'Add item' }).click();
  await fillItem(page, 1, 'Phishing simulation add-on', 1, '12500.50');
  await expect(page.locator('.grand-total strong')).toBeVisible();
  await shot(page, '04-request-builder');

  await page.goto(`/requests/${detailId}`);
  await expect(page.locator('.wf-step.wf-done')).toHaveCount(5);
  await shot(page, '05-request-details-timeline');
  await context.close();
});

test('manager: approval queue and confirmation dialog', async ({ browser }) => {
  const { context, page } = await openAs(browser, 'manager1.it', { viewport: DESKTOP });
  await expect(page.locator('.recent-list li').first()).toBeVisible();
  await shot(page, '15-manager-dashboard');
  await page.goto('/approvals');
  await expect(page.locator('.table tbody tr').first()).toBeVisible();
  await shot(page, '06-manager-approval-queue');
  await page.getByRole('button', { name: /^Approve request/ }).first().click();
  await expect(dialog(page)).toBeVisible();
  await shot(page, '07-approval-dialog', { fullPage: false });
  await context.close();
});

test('finance: dashboard, budgets, allocation dialog, history', async ({ browser }) => {
  const { context, page } = await openAs(browser, 'finance', { viewport: DESKTOP });
  await expect(page.locator('.stat-card').first()).toBeVisible();
  await shot(page, '08-finance-dashboard');

  await page.goto('/budgets');
  await expect(page.locator('.budget-card').first()).toBeVisible();
  await shot(page, '09-department-budgets');

  const b = await budgetOf(finance, 'IT');
  await page.getByRole('button', { name: 'Adjust IT allocation' }).click();
  await dialog(page).getByLabel('New allocation (INR)').fill(((b.allocated + 5_000_000) / 100).toFixed(2));
  await dialog(page).getByLabel('Reason', { exact: true }).fill('Q4 infrastructure expansion');
  await expect(dialog(page)).toContainText('Projected available');
  await shot(page, '10-budget-allocation-dialog', { fullPage: false });
  await dialog(page).getByRole('button', { name: 'Cancel' }).click();

  await page.goto('/budget-history');
  await page.getByLabel('Department').selectOption({ label: 'IT' });
  await expect(page.locator('.table tbody tr').first()).toBeVisible();
  await shot(page, '11-budget-adjustment-history');
  await context.close();
});

test('mobile views', async ({ browser }) => {
  const { context, page } = await openAs(browser, 'employee.it', { viewport: MOBILE });
  await expect(page.locator('.recent-list li').first()).toBeVisible();
  await shot(page, '12-mobile-dashboard');
  await page.getByRole('button', { name: 'Open menu' }).click();
  await shot(page, '13-mobile-navigation', { fullPage: false });
  await page.keyboard.press('Escape');
  await page.goto(`/requests/${detailId}`);
  await expect(page.locator('.wf-step.wf-done')).toHaveCount(5);
  await shot(page, '14-mobile-request-details');
  await context.close();
});
