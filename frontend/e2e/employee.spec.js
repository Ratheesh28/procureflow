import { test, expect } from '@playwright/test';
import { actionsOf, apiAs, budgetOf, cents, dialog, ensureAvailable, expectOk, fillBasics, fillItem, inr, openAs, statusOf, title } from './helpers.js';

test.describe('Employee: create, draft, edit, submit', () => {
  test('full draft-to-submitted journey with exact totals and no budget commitment', async ({ browser }) => {
    const finance = await apiAs('finance');
    await ensureAvailable(finance, 'IT', 2_000_000);
    const employeeApi = await apiAs('employee.it');
    const before = await budgetOf(employeeApi, 'IT');

    const { context, page } = await openAs(browser, 'employee.it');

    // The dashboard shows the real departmental budget.
    await expect(page.locator('.budget-available')).toHaveText(inr(before.available));

    // Build a request with two items. Expected: 2 x 3250.50 + 3 x 199.99 = 7100.97
    await page.getByRole('link', { name: 'New request' }).first().click();
    await fillBasics(page, 'employee journey');
    await fillItem(page, 0, 'Standing desk', 2, '3250.50');
    await page.getByRole('button', { name: 'Add item' }).click();
    await fillItem(page, 1, 'Ergonomic chair', 3, '199.99');
    await expect(page.locator('.grand-total strong')).toHaveText(inr(710097));
    await expect(page.locator('.item-row').nth(0).locator('.line-total strong')).toHaveText(inr(650100));
    await expect(page.locator('.item-row').nth(1).locator('.line-total strong')).toHaveText(inr(59997));

    // Save as draft: the server total must equal the preview.
    await page.getByRole('button', { name: 'Save draft' }).click();
    await expect(page.getByText('Draft saved.')).toBeVisible();
    await expect(page).toHaveURL(/\/requests\/\d+$/);
    const id = Number(page.url().split('/').pop());
    const draft = await expectOk(employeeApi.get(`/api/requests/${id}`));
    expect(cents(draft.totalAmount)).toBe(710097);
    expect(draft.status).toBe('DRAFT');
    await expect(page.getByText('Total (calculated by the server)')).toBeVisible();
    await expect(page.locator('.total-cell')).toHaveText(inr(710097));

    // Edit the draft: chairs 3 -> 4 changes the total to 7300.96.
    await page.getByRole('link', { name: /Edit draft/ }).click();
    await expect(page.getByLabel('Title')).toHaveValue(title('employee journey'));
    await page.locator('.item-row').nth(1).getByLabel('Quantity').fill('4');
    await expect(page.locator('.grand-total strong')).toHaveText(inr(730096));
    await page.getByRole('button', { name: 'Save draft' }).click();
    await expect(page.getByText('Draft saved.')).toBeVisible();
    await expect(page.locator('.total-cell')).toHaveText(inr(730096));

    // Submit through the confirmation dialog.
    await page.getByRole('button', { name: 'Submit', exact: true }).click();
    await expect(dialog(page)).toContainText('Submit for approval?');
    await dialog(page).getByRole('button', { name: 'Submit request' }).click();
    await expect(page.getByText('Request submitted for approval.')).toBeVisible();
    await expect(page.locator('.page-header .badge')).toHaveText('Pending Manager');

    // Timeline and history show the real submission by the real user.
    await expect(page.locator('.wf-step.wf-current')).toContainText('Manager review');
    await expect(page.locator('.history')).toContainText('Submitted by IT Employee');
    expect(await actionsOf(employeeApi, id)).toEqual(['SUBMIT']);
    expect(await statusOf(employeeApi, id)).toBe('PENDING_MANAGER');

    // Pending requests reserve nothing.
    const after = await budgetOf(employeeApi, 'IT');
    expect(after.committed).toBe(before.committed);
    expect(after.allocated).toBe(before.allocated);

    // A submitted request cannot be edited: no link, the edit page refuses, the API says 409.
    await expect(page.getByRole('link', { name: /Edit draft/ })).toHaveCount(0);
    await page.goto(`/requests/${id}/edit`);
    await expect(page.getByText('This request can no longer be edited')).toBeVisible();
    const put = await employeeApi.put(`/api/requests/${id}`, { title: title('tamper'), justification: 'x', items: [] });
    expect(put.status).toBe(409);

    // It appears in My Requests with its status.
    await page.goto('/requests');
    await page.getByPlaceholder('Search by title or #number').fill(title('employee journey'));
    await expect(page.getByRole('row', { name: /Pending Manager/ })).toContainText(inr(730096));

    await context.close();
    await employeeApi.dispose();
    await finance.dispose();
  });

  test('a double click on Submit creates exactly one submission', async ({ browser }) => {
    const employeeApi = await apiAs('employee.it');
    const { context, page } = await openAs(browser, 'employee.it');
    await page.goto('/requests/new');
    await fillBasics(page, 'double click');
    await fillItem(page, 0, 'Notebook', 1, '120.00');
    await page.getByRole('button', { name: 'Submit request' }).click();
    await dialog(page).getByRole('button', { name: 'Submit request' }).dblclick();
    await expect(page.getByText('Request submitted for approval.')).toBeVisible();
    const mine = await expectOk(employeeApi.get('/api/requests'));
    const matches = mine.filter((r) => r.title === title('double click'));
    expect(matches).toHaveLength(1);
    expect(await actionsOf(employeeApi, matches[0].id)).toEqual(['SUBMIT']);
    await context.close();
    await employeeApi.dispose();
  });

  test('invalid form input is explained and nothing is sent', async ({ browser }) => {
    const { context, page } = await openAs(browser, 'employee.it');
    const posts = [];
    page.on('request', (r) => r.method() === 'POST' && new URL(r.url()).pathname === '/api/requests' && posts.push(r));
    await page.goto('/requests/new');
    await page.getByRole('button', { name: 'Save draft' }).click();
    await expect(page.getByText('Enter a title.')).toBeVisible();
    await expect(page.getByText('Explain why this purchase is needed.')).toBeVisible();
    await expect(page.getByText('Name the item.')).toBeVisible();
    await fillBasics(page, 'invalid');
    await fillItem(page, 0, 'Thing', 0, '1.234');
    await page.getByRole('button', { name: 'Save draft' }).click();
    await expect(page.getByText('Whole number, 1 or more.')).toBeVisible();
    await expect(page.getByText(/up to 2 decimals/)).toBeVisible();
    expect(posts).toHaveLength(0);
    await context.close();
  });

  test('insufficient budget at submission keeps the draft and the form, with a clear message', async ({ browser }) => {
    const employeeApi = await apiAs('employee.it');
    const b = await budgetOf(employeeApi, 'IT');
    const tooMuch = ((b.available + 100) / 100).toFixed(2); // exactly INR 1.00 more than available
    const { context, page } = await openAs(browser, 'employee.it');
    await page.goto('/requests/new');
    await fillBasics(page, 'too expensive');
    await fillItem(page, 0, 'Datacentre', 1, tooMuch);
    await page.getByRole('button', { name: 'Submit request' }).click();
    await dialog(page).getByRole('button', { name: 'Submit request' }).click();
    await expect(dialog(page).getByRole('alert')).toContainText('Insufficient departmental budget');
    await expect(page.getByText('Request submitted for approval.')).toHaveCount(0);
    await dialog(page).getByRole('button', { name: 'Keep as draft' }).click();
    await expect(page.getByLabel('Title')).toHaveValue(title('too expensive')); // nothing lost
    const mine = await expectOk(employeeApi.get('/api/requests'));
    const draft = mine.find((r) => r.title === title('too expensive'));
    expect(draft.status).toBe('DRAFT'); // saved, not submitted
    expect(await actionsOf(employeeApi, draft.id)).toEqual([]);
    expect((await budgetOf(employeeApi, 'IT')).committed).toBe(b.committed);
    await context.close();
    await employeeApi.dispose();
  });

  test('unknown requests and an unreachable backend are handled without false success', async ({ browser }) => {
    const { context, page } = await openAs(browser, 'employee.it');
    await page.goto('/requests/999999999');
    await expect(page.getByRole('heading', { name: 'Request not found', exact: true })).toBeVisible();
    await expect(page.getByText('Purchase request not found')).toBeVisible(); // the server's own message, shown under the heading

    await page.route('**/api/requests', (route) => route.abort());
    await page.goto('/requests');
    await expect(page.getByRole('heading', { name: 'Cannot reach the server', exact: true })).toBeVisible();
    await expect(page.getByRole('alert')).toContainText('Check that the backend is running');
    await page.unroute('**/api/requests');
    await page.getByRole('button', { name: 'Try again' }).click();
    await expect(page.getByRole('heading', { name: 'My requests' })).toBeVisible();
    await expect(page.getByRole('heading', { name: 'Cannot reach the server', exact: true })).toHaveCount(0);
    await context.close();
  });
});
