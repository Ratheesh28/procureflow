import { test, expect } from '@playwright/test';
import { findInQueue, RUN, actionsOf, apiAs, budgetOf, cents, dialog, ensureAvailable, expectOk, inr, item, makeRequest, openAs, statusOf } from './helpers.js';

let finance;
test.beforeAll(async () => {
  finance = await apiAs('finance');
  await ensureAvailable(finance, 'IT', 10_000_000);
});
test.afterAll(async () => finance.dispose());

const card = (page, department) => page.locator('.budget-card').filter({ has: page.getByRole('heading', { name: department, exact: true }) });

test.describe('Finance: budgets, allocation and audit history', () => {
  test('Finance sees every department budget with exact figures; others see only their own', async ({ browser }) => {
    const it = await budgetOf(finance, 'IT');
    const hr = await budgetOf(finance, 'HR');
    const { context, page } = await openAs(browser, 'finance');
    await page.getByRole('link', { name: 'Department Budgets' }).click();
    for (const [name, b] of [['IT', it], ['HR', hr]]) {
      await expect(card(page, name).locator('.budget-available')).toHaveText(inr(b.available));
      await expect(card(page, name)).toContainText(inr(b.committed));
      await expect(card(page, name).getByRole('button', { name: `Adjust ${name} allocation` })).toBeVisible();
    }
    await context.close();

    const manager = await openAs(browser, 'manager1.it');
    await manager.page.goto('/budgets');
    await expect(manager.page.locator('.budget-card')).toHaveCount(1);
    await expect(manager.page.getByRole('heading', { name: 'IT', exact: true })).toBeVisible();
    await expect(manager.page.getByRole('button', { name: /Adjust/ })).toHaveCount(0);
    const itManager = await apiAs('manager1.it');
    expect((await itManager.get(`/api/budgets/${hr.id}`)).status).toBe(404); // another department's budget is hidden
    await manager.context.close();
    await itManager.dispose();
  });

  test('allocation change: below committed is refused, a valid change is audited, history shows it', async ({ browser }) => {
    const before = await budgetOf(finance, 'IT');
    expect(before.committed, 'IT needs a committed amount > 0 (earlier approval tests commit some)').toBeGreaterThan(0);
    const { context, page } = await openAs(browser, 'finance');
    await page.goto('/budgets');
    await card(page, 'IT').getByRole('button', { name: 'Adjust IT allocation' }).click();
    const amount = dialog(page).getByLabel('New allocation (INR)');

    // Below committed: the UI explains it and sends nothing.
    const puts = [];
    page.on('request', (r) => r.method() === 'PUT' && puts.push(r));
    await amount.fill(((before.committed - 1) / 100).toFixed(2));
    await dialog(page).getByLabel('Reason', { exact: true }).fill('Attempt below committed');
    await expect(dialog(page)).toContainText('Cannot be below the committed amount');
    await dialog(page).getByRole('button', { name: 'Confirm change' }).click();
    expect(puts).toHaveLength(0);

    // The server refuses it too (the UI is not the authority).
    const direct = await finance.put(`/api/budgets/${before.id}/allocation`, { allocatedAmount: (before.committed - 1) / 100, reason: 'direct attempt' });
    expect(direct.status).toBe(409);
    expect((await budgetOf(finance, 'IT')).allocated).toBe(before.allocated);

    // A valid change: +1.00, preview first, then confirm.
    await amount.fill(((before.allocated + 100) / 100).toFixed(2));
    await expect(dialog(page)).toContainText('+₹1.00');
    await expect(dialog(page)).toContainText(inr(before.available + 100));
    await dialog(page).getByLabel('Reason', { exact: true }).fill(`E2E ${RUN} planned increase`);
    await dialog(page).getByRole('button', { name: 'Confirm change' }).click();
    await expect(page.getByText(/IT allocation is now/)).toBeVisible();
    await expect(card(page, 'IT').locator('.budget-available')).toHaveText(inr(before.available + 100));
    const after = await budgetOf(finance, 'IT');
    expect(after.allocated).toBe(before.allocated + 100);
    expect(after.committed).toBe(before.committed);

    // Audit history (Finance only), newest first, with who, why and when.
    await page.getByRole('link', { name: 'Budget Adjustment History' }).click();
    await page.getByLabel('Department').selectOption({ label: 'IT' });
    const first = page.locator('.table tbody tr').first();
    await expect(first).toContainText(`E2E ${RUN} planned increase`);
    await expect(first).toContainText('Finance Officer');
    await expect(first).toContainText(inr(before.allocated));
    await expect(first).toContainText(inr(before.allocated + 100));
    await expect(first).toContainText('+₹1.00');

    // An unchanged value is refused (409) and a non-Finance user cannot read or change any of it.
    expect((await finance.put(`/api/budgets/${before.id}/allocation`, { allocatedAmount: (before.allocated + 100) / 100, reason: 'same' })).status).toBe(409);
    const employee = await apiAs('employee.it');
    expect((await employee.get(`/api/budgets/${before.id}/history`)).status).toBe(403);
    await employee.dispose();

    // Restore the original allocation (a second audited change).
    await expectOk(finance.put(`/api/budgets/${before.id}/allocation`, { allocatedAmount: before.allocated / 100, reason: `E2E ${RUN} restore` }));
    const history = await expectOk(finance.get(`/api/budgets/${before.id}/history`));
    expect(history[0].reason).toBe(`E2E ${RUN} restore`);
    await context.close();
  });

  test('insufficient budget at final approval keeps the request pending and shows the conflict', async ({ browser }) => {
    const request = await makeRequest(await apiAs('employee.it'), 'budget shrinks', [item('Cluster', 1, 12000.0)]);
    const m1 = await apiAs('manager1.it');
    await expectOk(m1.post(`/api/requests/${request.id}/approve`, { expectedStatus: 'PENDING_MANAGER' }));
    expect(await statusOf(finance, request.id)).toBe('PENDING_FINANCE');

    const before = await budgetOf(finance, 'IT');
    try {
      // Finance lowers the allocation to leave only INR 5,000 available (allowed: not below committed).
      await expectOk(finance.put(`/api/budgets/${before.id}/allocation`, { allocatedAmount: (before.committed + 500000) / 100, reason: `E2E ${RUN} shrink for test` }));

      const { context, page } = await openAs(browser, 'finance');
      await page.goto('/approvals');
      await findInQueue(page, request);
      await page.getByRole('button', { name: `Approve request ${request.id}` }).click();
      await dialog(page).getByRole('button', { name: 'Approve and commit' }).click();
      await expect(dialog(page).getByRole('alert')).toContainText('Insufficient departmental budget');
      await expect(page.getByText('Approval recorded.')).toHaveCount(0);
      expect(await statusOf(finance, request.id)).toBe('PENDING_FINANCE'); // keeps the current pending state
      expect(await actionsOf(finance, request.id)).toEqual(['SUBMIT', 'APPROVE']); // no approval recorded
      expect((await budgetOf(finance, 'IT')).committed).toBe(before.committed);
      await context.close();
    } finally {
      // Restore the allocation, then close the request so the Finance queue is left tidy.
      await finance.put(`/api/budgets/${before.id}/allocation`, { allocatedAmount: before.allocated / 100, reason: `E2E ${RUN} restore after shrink` });
      await finance.post(`/api/requests/${request.id}/reject`, { expectedStatus: 'PENDING_FINANCE', reason: 'E2E cleanup: closing the test request' });
    }
    expect((await budgetOf(finance, 'IT')).allocated).toBe(before.allocated);
    await m1.dispose();
  });

  test('Finance dashboard totals equal the sum of the budgets endpoint', async ({ browser }) => {
    const budgets = await expectOk(finance.get('/api/budgets'));
    const sum = (key) => budgets.reduce((t, b) => t + cents(b[key]), 0);
    const pending = await expectOk(finance.get('/api/approvals/pending'));
    const { context, page } = await openAs(browser, 'finance');
    const stat = (label) => page.locator('.stat-card').filter({ hasText: label }).locator('.stat-value');
    await expect(stat('Total allocated')).toHaveText(inr(sum('allocatedAmount')));
    await expect(stat('Total committed')).toHaveText(inr(sum('committedAmount')));
    await expect(stat('Total available')).toHaveText(inr(sum('availableAmount')));
    await expect(stat('Pending Finance approvals')).toHaveText(String(pending.length));
    await context.close();
  });
});
