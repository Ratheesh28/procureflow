import { beforeEach, describe, expect, it, vi } from 'vitest';
import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { AppRoutes } from '../App.jsx';
import { clearCsrf } from '../api/client.js';
import { USERS, is, mockFetch, renderApp } from './helpers.jsx';

vi.mock('../components/charts/BudgetCharts.jsx', () => ({ DepartmentBars: () => null, UtilisationDonut: () => null }));
vi.mock('../components/charts/StatusDonut.jsx', () => ({ default: () => null }));

const csrf = [is('/api/auth/csrf'), { json: { headerName: 'X-CSRF-TOKEN', token: 't' } }];
const me = (u) => [is('/api/auth/me'), { json: u }];
const saved = { id: 31, title: 'Desks', status: 'DRAFT' };

beforeEach(() => clearCsrf());

async function fillBasics(user, unitPrice = '5000') {
  await user.type(screen.getByLabelText('Title'), 'Desks');
  await user.type(screen.getByLabelText('Business justification'), 'New team');
  await user.type(screen.getByLabelText('Item 1 name'), 'Standing desk');
  await user.clear(screen.getByLabelText('Quantity'));
  await user.type(screen.getByLabelText('Quantity'), '3');
  await user.type(screen.getByLabelText('Unit price (INR)'), unitPrice);
}

describe('purchase request builder', () => {
  it('calculates line and grand totals as you type and shows which approval applies', async () => {
    const user = userEvent.setup();
    mockFetch([me(USERS.employee)]);
    renderApp(<AppRoutes />, { route: '/requests/new' });
    await screen.findByLabelText('Title');
    await fillBasics(user, '3500.50');
    expect(screen.getAllByText('₹10,501.50').length).toBe(2); // line total and grand total
    expect(screen.getByText('Needs Manager and Finance approval')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Add item' }));
    expect(screen.getByLabelText('Item 2 name')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Remove item 2' }));
    expect(screen.queryByLabelText('Item 2 name')).not.toBeInTheDocument();
  });

  it('validates before any request is sent', async () => {
    const user = userEvent.setup();
    const fetchMock = mockFetch([me(USERS.employee)]);
    renderApp(<AppRoutes />, { route: '/requests/new' });
    await screen.findByLabelText('Title');
    await user.click(screen.getByRole('button', { name: 'Save draft' }));
    expect(screen.getByText('Enter a title.')).toBeInTheDocument();
    expect(screen.getByText('Name the item.')).toBeInTheDocument();
    expect(fetchMock.calls.some((c) => c.method !== 'GET')).toBe(false);
  });

  it('saves a draft with only title, justification and items', async () => {
    const user = userEvent.setup();
    const fetchMock = mockFetch([me(USERS.employee), csrf, [is('/api/requests', 'POST'), { status: 201, json: saved }], [is('/api/requests/31'), { json: { ...saved, justification: 'x', items: [], requester: { id: 1, fullName: 'IT Employee' }, department: { id: 10, name: 'IT' }, totalAmount: 0 } }], [is('/api/requests/31/history'), { json: [] }]]);
    renderApp(<AppRoutes />, { route: '/requests/new' });
    await screen.findByLabelText('Title');
    await fillBasics(user);
    await user.click(screen.getByRole('button', { name: 'Save draft' }));
    await screen.findByText('Draft saved.');
    const post = fetchMock.calls.find((c) => c.url === '/api/requests' && c.method === 'POST');
    expect(JSON.parse(post.body)).toEqual({ title: 'Desks', justification: 'New team', items: [{ itemName: 'Standing desk', quantity: 3, unitPrice: 5000 }] });
  });

  it('keeps the draft and the form when submission fails for budget, and does not create it twice', async () => {
    const user = userEvent.setup();
    const fetchMock = mockFetch([
      me(USERS.employee), csrf,
      [is('/api/requests', 'POST'), { status: 201, json: saved }],
      [is('/api/requests/31', 'PUT'), { json: saved }],
      [is('/api/requests/31/submit', 'POST'), { status: 409, json: { status: 409, message: 'Insufficient departmental budget' } }],
    ]);
    renderApp(<AppRoutes />, { route: '/requests/new' });
    await screen.findByLabelText('Title');
    await fillBasics(user);
    await user.click(screen.getByRole('button', { name: 'Submit request' }));
    expect(screen.getByText('Submit for approval?')).toBeInTheDocument();
    await user.click(screen.getAllByRole('button', { name: 'Submit request' }).at(-1));
    expect(await screen.findByRole('alert')).toHaveTextContent('Insufficient departmental budget');
    expect(screen.queryByText('Request submitted for approval.')).not.toBeInTheDocument();
    expect(screen.getByLabelText('Title')).toHaveValue('Desks'); // nothing lost
    // Trying again updates the saved draft instead of creating another one.
    await user.click(screen.getAllByRole('button', { name: 'Submit request' }).at(-1));
    await waitFor(() => expect(fetchMock.calls.filter((c) => c.url === '/api/requests/31/submit')).toHaveLength(2));
    expect(fetchMock.calls.filter((c) => c.url === '/api/requests' && c.method === 'POST')).toHaveLength(1);
    expect(fetchMock.calls.filter((c) => c.url === '/api/requests/31' && c.method === 'PUT')).toHaveLength(1);
  });

  it('a double click on the confirmation sends one submission', async () => {
    const user = userEvent.setup();
    const fetchMock = mockFetch([
      me(USERS.employee), csrf,
      // The create call never answers, so the dialog stays busy while the second click arrives.
      [is('/api/requests', 'POST'), () => new Promise(() => {})],
    ]);
    const answer = globalThis.fetch.getMockImplementation();
    globalThis.fetch.mockImplementation((url, init) => (url === '/api/requests' && init?.method === 'POST' ? new Promise(() => {}) : answer(url, init)));
    renderApp(<AppRoutes />, { route: '/requests/new' });
    await screen.findByLabelText('Title');
    await fillBasics(user);
    await user.click(screen.getByRole('button', { name: 'Submit request' }));
    await user.dblClick(screen.getAllByRole('button', { name: 'Submit request' }).at(-1));
    expect(fetchMock.mock.calls.filter(([u, i]) => u === '/api/requests' && i?.method === 'POST')).toHaveLength(1);
  });
});

describe('request details: actions by role', () => {
  const request = (over) => ({
    id: 40, title: 'Monitors', justification: 'Need', status: 'PENDING_MANAGER', totalAmount: 12000,
    requester: { id: 1, fullName: 'IT Employee' }, department: { id: 10, name: 'IT' },
    createdAt: '2026-01-01T00:00:00Z', updatedAt: '2026-01-01T00:00:00Z', submittedAt: '2026-01-01T00:00:00Z',
    items: [{ id: 1, itemName: 'Monitor', quantity: 2, unitPrice: 6000, lineTotal: 12000 }], ...over,
  });
  const show = (user, req) => {
    mockFetch([me(user), [is('/api/requests/40'), { json: req }], [is('/api/requests/40/history'), { json: [] }]]);
    renderApp(<AppRoutes />, { route: '/requests/40' });
    return screen.findByRole('heading', { name: 'Monitors' });
  };

  it('the same-department manager can approve or reject at the manager stage', async () => {
    await show(USERS.manager, request());
    expect(screen.getByRole('button', { name: 'Approve' })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Reject' })).toBeInTheDocument();
  });
  it('nobody gets decision buttons on their own request', async () => {
    await show(USERS.manager, request({ requester: { id: USERS.manager.id, fullName: 'IT Manager One' } }));
    expect(screen.queryByRole('button', { name: 'Approve' })).not.toBeInTheDocument();
  });
  it('a manager of another department and Finance at the manager stage get no buttons', async () => {
    await show({ ...USERS.manager, department: { id: 99, name: 'Ops' } }, request());
    expect(screen.queryByRole('button', { name: 'Approve' })).not.toBeInTheDocument();
  });
  it('Finance can decide only at the finance stage', async () => {
    await show(USERS.finance, request({ status: 'PENDING_FINANCE' }));
    expect(screen.getByRole('button', { name: 'Approve' })).toBeInTheDocument();
  });
  it('Finance sees nothing to do at the manager stage', async () => {
    await show(USERS.finance, request());
    expect(screen.queryByRole('button', { name: 'Approve' })).not.toBeInTheDocument();
  });
  it('an employee sees no decision buttons, and the owner can edit only drafts', async () => {
    await show(USERS.employee, request());
    expect(screen.queryByRole('button', { name: 'Approve' })).not.toBeInTheDocument();
    expect(screen.queryByRole('link', { name: /Edit draft/ })).not.toBeInTheDocument();
  });
  it('the owner of a draft can edit and submit it', async () => {
    await show(USERS.employee, request({ status: 'DRAFT', submittedAt: null }));
    expect(screen.getByRole('link', { name: /Edit draft/ })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Submit' })).toBeInTheDocument();
  });
  it('shows the server-calculated total', async () => {
    await show(USERS.employee, request());
    expect(screen.getByText('Total (calculated by the server)')).toBeInTheDocument();
    expect(screen.getAllByText('₹12,000.00').length).toBeGreaterThan(0);
  });
});
