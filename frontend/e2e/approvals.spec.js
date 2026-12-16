import { test, expect } from '@playwright/test';
import { findInQueue, expectAbsentFromQueue, actionsOf, historyShapeOf, apiAs, budgetOf, dialog, ensureAvailable, expectOk, inr, item, makeRequest, openAs, statusOf, title } from './helpers.js';

// Every test makes its own requests (unique titles) and compares budgets before and after, so reruns
// and leftover data in the test database never matter. All requests here belong to the IT department.

let finance;
let employee;
test.beforeAll(async () => {
  finance = await apiAs('finance');
  employee = await apiAs('employee.it');
  await ensureAvailable(finance, 'IT', 10_000_000);
});
test.afterAll(async () => {
  await finance.dispose();
  await employee.dispose();
});

const row = (page, id) => page.getByRole('row').filter({ has: page.getByRole('button', { name: `Approve request ${id}` }) });

test.describe('Manager approval, final up to and including INR 10,000', () => {
  for (const [label, price, quantity, cents] of [['below the limit', '2500.00', 2, 500000], ['exactly 10,000.00', '10000.00', 1, 1000000]]) {
    test(`approving ${label} is final and commits the budget exactly once`, async ({ browser }) => {
      const request = await makeRequest(employee, `manager only ${label}`, [item('Item', quantity, Number(price))]);
      const before = await budgetOf(employee, 'IT');
      const { context, page } = await openAs(browser, 'manager1.it');

      await page.getByRole('link', { name: 'Approval Queue' }).click();
      await findInQueue(page, request);
      await expect(row(page, request.id)).toContainText(title(`manager only ${label}`));
      await expect(row(page, request.id)).toContainText('IT Employee');
      await expect(row(page, request.id)).toContainText('Approval is final');
      await expect(row(page, request.id)).toContainText(inr(cents));

      // Open the details first, as a reviewer would, then decide from there.
      await page.getByRole('link', { name: new RegExp(title(`manager only ${label}`)) }).click();
      await expect(page.locator('.wf-step.wf-current')).toContainText('Manager review');
      await page.getByRole('button', { name: 'Approve', exact: true }).click();
      await expect(dialog(page)).toContainText('your approval is final');
      await dialog(page).getByLabel('Comments (optional)').fill('Looks fine');
      await dialog(page).getByRole('button', { name: 'Approve and commit' }).click();
      await expect(page.getByText('Approval recorded.')).toBeVisible();

      // The page refreshed from the server: approved, with the approval in history.
      await expect(page.locator('.page-header .badge')).toHaveText('Approved');
      await expect(page.locator('.history')).toContainText('Approved by IT Manager One');
      await expect(page.locator('.history')).toContainText('Looks fine');

      expect(await statusOf(employee, request.id)).toBe('APPROVED');
      expect(await actionsOf(employee, request.id)).toEqual(['SUBMIT', 'APPROVE']);
      expect(await historyShapeOf(employee, request.id)).toEqual([
        { action: 'SUBMIT', from: 'DRAFT', to: 'PENDING_MANAGER', by: 'IT Employee', comments: null },
        { action: 'APPROVE', from: 'PENDING_MANAGER', to: 'APPROVED', by: 'IT Manager One', comments: 'Looks fine' },
      ]);
      const after = await budgetOf(employee, 'IT');
      expect(after.committed - before.committed).toBe(cents);
      expect(after.available - before.available).toBe(-cents);

      // Deciding again is refused and the budget does not move a second time.
      const again = await apiAs('manager2.it');
      expect((await again.post(`/api/requests/${request.id}/approve`, { expectedStatus: 'PENDING_MANAGER' })).status).toBe(409);
      expect((await budgetOf(employee, 'IT')).committed).toBe(after.committed);
      await again.dispose();
      await context.close();
    });
  }
});

test.describe('Sequential Manager then Finance approval above INR 10,000', () => {
  test('manager forwards without committing; Finance gives final approval and commits once', async ({ browser }) => {
    const request = await makeRequest(employee, 'sequential', [item('Server', 1, 10000.01)]);
    const before = await budgetOf(employee, 'IT');
    const manager = await openAs(browser, 'manager1.it');

    await manager.page.goto('/approvals');
    await findInQueue(manager.page, request);
    await expect(row(manager.page, request.id)).toContainText('Forwards to Finance');
    await row(manager.page, request.id).getByRole('button', { name: `Approve request ${request.id}` }).click();
    await expect(dialog(manager.page)).toContainText('forwards this request to Finance');
    await dialog(manager.page).getByRole('button', { name: 'Approve and forward' }).click();
    await expect(manager.page.getByText('Approval recorded.')).toBeVisible();
    await expect(row(manager.page, request.id)).toHaveCount(0); // gone from the manager's queue after refresh

    expect(await statusOf(employee, request.id)).toBe('PENDING_FINANCE');
    expect((await budgetOf(employee, 'IT')).committed).toBe(before.committed); // nothing committed yet

    const fin = await openAs(browser, 'finance');
    await fin.page.getByRole('link', { name: 'Finance Approval Queue' }).click();
    await findInQueue(fin.page, request);
    await expect(row(fin.page, request.id)).toContainText('IT Employee');
    await row(fin.page, request.id).getByRole('button', { name: `Approve request ${request.id}` }).click();
    await expect(dialog(fin.page)).toContainText('Finance approval is final');
    await dialog(fin.page).getByRole('button', { name: 'Approve and commit' }).click();
    await expect(fin.page.getByText('Approval recorded.')).toBeVisible();
    await expect(row(fin.page, request.id)).toHaveCount(0);

    expect(await statusOf(employee, request.id)).toBe('APPROVED');
    expect(await actionsOf(employee, request.id)).toEqual(['SUBMIT', 'APPROVE', 'APPROVE']);
    expect(await historyShapeOf(employee, request.id)).toEqual([
      { action: 'SUBMIT', from: 'DRAFT', to: 'PENDING_MANAGER', by: 'IT Employee', comments: null },
      { action: 'APPROVE', from: 'PENDING_MANAGER', to: 'PENDING_FINANCE', by: 'IT Manager One', comments: null },
      { action: 'APPROVE', from: 'PENDING_FINANCE', to: 'APPROVED', by: 'Finance Officer', comments: null },
    ]);
    const after = await budgetOf(employee, 'IT');
    expect(after.committed - before.committed).toBe(1000001);
    expect(after.available - before.available).toBe(-1000001);

    // The requester sees the complete journey.
    const owner = await openAs(browser, 'employee.it');
    await owner.page.goto(`/requests/${request.id}`);
    await expect(owner.page.locator('.page-header .badge')).toHaveText('Approved');
    await expect(owner.page.locator('.wf-step')).toHaveCount(5); // draft, submitted, manager, finance, decision
    await expect(owner.page.locator('.wf-step.wf-done')).toHaveCount(5);
    await expect(owner.page.locator('.history li')).toHaveCount(3);
    await expect(owner.page.locator('.history')).toContainText('IT Manager One');
    await expect(owner.page.locator('.history')).toContainText('Finance Officer');
    for (const s of [manager, fin, owner]) await s.context.close();
  });
});

test.describe('Rejection', () => {
  test('a manager must give a reason; the rejection keeps the budget and shows the reason to the requester', async ({ browser }) => {
    const request = await makeRequest(employee, 'rejected by manager', [item('Gadget', 1, 800.0)]);
    const before = await budgetOf(employee, 'IT');
    const { context, page } = await openAs(browser, 'manager1.it');
    await page.goto('/approvals');
    await findInQueue(page, request);
    await row(page, request.id).getByRole('button', { name: `Reject request ${request.id}` }).click();

    await dialog(page).getByRole('button', { name: 'Reject request' }).click(); // no reason yet
    await expect(dialog(page)).toContainText('A reason is required');
    expect(await statusOf(employee, request.id)).toBe('PENDING_MANAGER');
    await dialog(page).getByLabel('Reason for rejection').fill('   '); // blank is not a reason
    await dialog(page).getByRole('button', { name: 'Reject request' }).click();
    expect(await statusOf(employee, request.id)).toBe('PENDING_MANAGER');

    await dialog(page).getByLabel('Reason for rejection').fill('Not in this quarter\'s plan');
    await dialog(page).getByRole('button', { name: 'Reject request' }).click();
    await expect(page.getByText('Request rejected.')).toBeVisible();
    await expect(row(page, request.id)).toHaveCount(0);

    expect(await statusOf(employee, request.id)).toBe('REJECTED');
    expect(await actionsOf(employee, request.id)).toEqual(['SUBMIT', 'REJECT']);
    expect(await historyShapeOf(employee, request.id)).toEqual([
      { action: 'SUBMIT', from: 'DRAFT', to: 'PENDING_MANAGER', by: 'IT Employee', comments: null },
      { action: 'REJECT', from: 'PENDING_MANAGER', to: 'REJECTED', by: 'IT Manager One', comments: "Not in this quarter's plan" },
    ]);
    expect((await budgetOf(employee, 'IT')).committed).toBe(before.committed);

    const owner = await openAs(browser, 'employee.it');
    await owner.page.goto(`/requests/${request.id}`);
    await expect(owner.page.locator('.rejection-box')).toContainText('Not in this quarter\'s plan');
    await expect(owner.page.locator('.rejection-box')).toContainText('IT Manager One');
    await expect(owner.page.locator('.wf-step.wf-rejected').first()).toContainText('Manager review');
    await owner.context.close();
    await context.close();
  });

  test('Finance can reject at the finance stage with a reason; no budget is committed', async ({ browser }) => {
    const request = await makeRequest(employee, 'rejected by finance', [item('Rack', 1, 15000.0)]);
    await expectOk((await apiAs('manager1.it')).post(`/api/requests/${request.id}/approve`, { expectedStatus: 'PENDING_MANAGER' }));
    const before = await budgetOf(finance, 'IT');
    const { context, page } = await openAs(browser, 'finance');
    await page.goto('/approvals');
    await findInQueue(page, request);
    await row(page, request.id).getByRole('button', { name: `Reject request ${request.id}` }).click();
    await dialog(page).getByLabel('Reason for rejection').fill('Exceeds the approved capex envelope');
    await dialog(page).getByRole('button', { name: 'Reject request' }).click();
    await expect(page.getByText('Request rejected.')).toBeVisible();
    expect(await statusOf(finance, request.id)).toBe('REJECTED');
    expect(await actionsOf(finance, request.id)).toEqual(['SUBMIT', 'APPROVE', 'REJECT']);
    expect(await historyShapeOf(finance, request.id)).toEqual([
      { action: 'SUBMIT', from: 'DRAFT', to: 'PENDING_MANAGER', by: 'IT Employee', comments: null },
      { action: 'APPROVE', from: 'PENDING_MANAGER', to: 'PENDING_FINANCE', by: 'IT Manager One', comments: null },
      { action: 'REJECT', from: 'PENDING_FINANCE', to: 'REJECTED', by: 'Finance Officer', comments: 'Exceeds the approved capex envelope' },
    ]);
    expect((await budgetOf(finance, 'IT')).committed).toBe(before.committed);
    await context.close();
  });
});

test.describe('Who may decide', () => {
  test('nobody approves their own request, other departments and employees are refused, queues are scoped', async ({ browser }) => {
    // manager.hr submits a request of their own.
    const hrManager = await apiAs('manager.hr');
    await ensureAvailable(finance, 'HR', 1_000_000);
    const own = await makeRequest(hrManager, 'own request', [item('Plan', 1, 300.0)]);

    // UI: no decision buttons on one's own request, and it is not in one's own queue.
    const mine = await openAs(browser, 'manager.hr');
    await mine.page.goto(`/requests/${own.id}`);
    await expect(mine.page.getByRole('heading', { name: title('own request') })).toBeVisible();
    await expect(mine.page.getByRole('button', { name: 'Approve', exact: true })).toHaveCount(0);
    await mine.page.goto('/approvals');
    await expectAbsentFromQueue(mine.page, own);

    // API: self-approval is 403, whatever the UI shows.
    expect((await hrManager.post(`/api/requests/${own.id}/approve`, { expectedStatus: 'PENDING_MANAGER' })).status).toBe(403);
    expect((await hrManager.post(`/api/requests/${own.id}/reject`, { expectedStatus: 'PENDING_MANAGER', reason: 'x' })).status).toBe(403);

    // The other HR manager sees it in their queue; an IT manager neither sees it nor may decide (hidden: 404).
    const other = await openAs(browser, 'manager2.hr');
    await other.page.goto('/approvals');
    await findInQueue(other.page, own);
    await expect(row(other.page, own.id)).toBeVisible();
    const itManager = await apiAs('manager1.it');
    expect((await itManager.post(`/api/requests/${own.id}/approve`, { expectedStatus: 'PENDING_MANAGER' })).status).toBe(404);
    const queue = await expectOk(itManager.get('/api/approvals/pending'));
    expect(queue.some((q) => q.id === own.id)).toBe(false);

    // Finance cannot skip the Manager stage; an Employee cannot decide at all; a stale stage is a conflict.
    expect((await finance.post(`/api/requests/${own.id}/approve`, { expectedStatus: 'PENDING_MANAGER' })).status).toBe(403);
    const hrEmployee = await apiAs('employee.hr');
    expect((await hrEmployee.post(`/api/requests/${own.id}/approve`, { expectedStatus: 'PENDING_MANAGER' })).status).toBe(403);
    const other2 = await apiAs('manager2.hr');
    expect((await other2.post(`/api/requests/${own.id}/approve`, { expectedStatus: 'PENDING_FINANCE' })).status).toBe(409);
    expect(await statusOf(hrManager, own.id)).toBe('PENDING_MANAGER');

    // Tidy: the right person closes it (final approval commits INR 300 to HR).
    await expectOk(other2.post(`/api/requests/${own.id}/approve`, { expectedStatus: 'PENDING_MANAGER' }));
    for (const s of [mine, other]) await s.context.close();
    for (const a of [hrManager, itManager, hrEmployee, other2]) await a.dispose();
  });

  test('a stale decision (someone else decided first) is a conflict, shown as an error and never as success', async ({ browser }) => {
    const request = await makeRequest(employee, 'stale decision', [item('Item', 1, 400.0)]);
    const first = await openAs(browser, 'manager1.it');
    const second = await openAs(browser, 'manager2.it');
    await first.page.goto('/approvals');
    await second.page.goto('/approvals');
    // Both managers locate the same request independently BEFORE the first one decides.
    await findInQueue(first.page, request);
    await findInQueue(second.page, request); // the second manager's screen is now going stale

    await row(first.page, request.id).getByRole('button', { name: `Approve request ${request.id}` }).click();
    await dialog(first.page).getByRole('button', { name: 'Approve and commit' }).click();
    await expect(first.page.getByText('Approval recorded.')).toBeVisible();

    await row(second.page, request.id).getByRole('button', { name: `Approve request ${request.id}` }).click();
    await dialog(second.page).getByRole('button', { name: 'Approve and commit' }).click();
    await expect(dialog(second.page).getByRole('alert')).toBeVisible();
    await expect(second.page.getByText('Approval recorded.')).toHaveCount(0);
    expect(await actionsOf(employee, request.id)).toEqual(['SUBMIT', 'APPROVE']); // exactly one approval
    await dialog(second.page).getByRole('button', { name: 'Cancel' }).click();
    for (const s of [first, second]) await s.context.close();
  });

  test('queues are scoped: a manager sees own department only and never own requests', async () => {
    const m1 = await apiAs('manager1.it');
    const own = await makeRequest(m1, 'manager own', [item('Pen', 1, 5.0)]);
    const forOther = await makeRequest(employee, 'for queue scope', [item('Pen', 1, 5.0)]);
    const q1 = await expectOk(m1.get('/api/approvals/pending'));
    expect(q1.some((q) => q.id === own.id)).toBe(false);
    expect(q1.some((q) => q.id === forOther.id)).toBe(true);
    expect(q1.every((q) => q.department.name === 'IT')).toBe(true);
    const m2 = await apiAs('manager2.it');
    expect((await expectOk(m2.get('/api/approvals/pending'))).some((q) => q.id === own.id)).toBe(true);
    // tidy
    await expectOk(m2.post(`/api/requests/${own.id}/approve`, { expectedStatus: 'PENDING_MANAGER' }));
    await expectOk(m1.post(`/api/requests/${forOther.id}/approve`, { expectedStatus: 'PENDING_MANAGER' }));
    await m1.dispose();
    await m2.dispose();
  });
});
