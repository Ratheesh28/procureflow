import { beforeEach, describe, expect, it, vi } from 'vitest';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { AppRoutes } from '../App.jsx';
import { clearCsrf } from '../api/client.js';
import { USERS, is, mockFetch, renderApp } from './helpers.jsx';

// Chart drawing needs real layout; the figures around the charts are what these tests check.
vi.mock('../components/charts/BudgetCharts.jsx', () => ({ DepartmentBars: () => <div>bars</div>, UtilisationDonut: () => <div>donut</div> }));
vi.mock('../components/charts/StatusDonut.jsx', () => ({ default: () => <div>status donut</div> }));

const csrf = [is('/api/auth/csrf'), { json: { headerName: 'X-CSRF-TOKEN', token: 't' } }];
const anonymous = [is('/api/auth/me'), { status: 401, json: { status: 401, message: 'Login required' } }];
const signedIn = (user) => [is('/api/auth/me'), { json: user }];

const itBudget = { departmentId: 10, departmentName: 'IT', allocatedAmount: 100000, committedAmount: 25000, availableAmount: 75000 };
const hrBudget = { departmentId: 20, departmentName: 'HR', allocatedAmount: 50000, committedAmount: 5000, availableAmount: 45000 };
const dashboardRoutes = [
  [is('/api/requests'), { json: [] }],
  [is('/api/budgets'), { json: [itBudget] }],
  [is('/api/approvals/pending'), { json: [] }],
];

beforeEach(() => clearCsrf());

describe('protected routes', () => {
  it('sends an anonymous visitor to the login page', async () => {
    mockFetch([anonymous, csrf]);
    renderApp(<AppRoutes />, { route: '/requests' });
    expect(await screen.findByRole('heading', { name: 'Sign in' })).toBeInTheDocument();
  });

  it('shows a connection error with retry when the backend is unreachable', async () => {
    mockFetch([[is('/api/auth/me'), new TypeError('Failed to fetch')]]);
    renderApp(<AppRoutes />, { route: '/dashboard' });
    expect(await screen.findByText('Cannot reach the server')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Try again' })).toBeInTheDocument();
  });

  it('restores the signed-in user after a browser refresh from the backend', async () => {
    mockFetch([signedIn(USERS.employee), ...dashboardRoutes]);
    renderApp(<AppRoutes />, { route: '/dashboard' });
    expect(await screen.findByText(/Welcome back, IT/)).toBeInTheDocument();
    expect(screen.getAllByText('IT Employee').length).toBeGreaterThan(0);
  });

  it('shows a professional 404 for unknown routes', async () => {
    mockFetch([signedIn(USERS.employee)]);
    renderApp(<AppRoutes />, { route: '/nope' });
    expect(await screen.findByText('Page not found')).toBeInTheDocument();
  });
});

describe('login', () => {
  it('validates before calling the server and signs in through the real flow', async () => {
    const user = userEvent.setup();
    let signedInNow = false;
    const fetchMock = mockFetch([
      [is('/api/auth/me'), () => (signedInNow ? { json: USERS.employee } : { status: 401, json: { status: 401, message: 'x' } })],
      csrf,
      [is('/api/auth/login', 'POST'), () => { signedInNow = true; return { status: 200 }; }],
      ...dashboardRoutes,
    ]);
    renderApp(<AppRoutes />, { route: '/login' });
    await user.click(await screen.findByRole('button', { name: 'Sign in' }));
    expect(screen.getByText('Enter your work email.')).toBeInTheDocument();
    expect(fetchMock.calls.some((c) => c.url === '/api/auth/login')).toBe(false);
    await user.type(screen.getByLabelText('Email'), 'employee.it@procureflow.example');
    await user.type(screen.getByLabelText('Password'), 'pw');
    await user.click(screen.getByRole('button', { name: 'Sign in' }));
    expect(await screen.findByText(/Welcome back/)).toBeInTheDocument();
  });

  it('shows a professional error for wrong credentials and keeps the form usable', async () => {
    const user = userEvent.setup();
    mockFetch([anonymous, csrf, [is('/api/auth/login'), { status: 401, json: { status: 401, message: 'Invalid' } }]]);
    renderApp(<AppRoutes />, { route: '/login' });
    await user.type(await screen.findByLabelText('Email'), 'a@b.c');
    await user.type(screen.getByLabelText('Password'), 'wrong');
    await user.click(screen.getByRole('button', { name: 'Sign in' }));
    expect(await screen.findByRole('alert')).toHaveTextContent('The email or password is not correct.');
    expect(screen.getByRole('button', { name: 'Sign in' })).toBeEnabled();
  });

  it('explains a temporary block after too many attempts and does not retry on its own', async () => {
    const user = userEvent.setup();
    const message = 'Too many sign-in attempts. Try again in 15 minutes.';
    const fetchMock = mockFetch([anonymous, csrf, [is('/api/auth/login'), { status: 429, json: { status: 429, message } }]]);
    renderApp(<AppRoutes />, { route: '/login' });
    await user.type(await screen.findByLabelText('Email'), 'a@b.c');
    await user.type(screen.getByLabelText('Password'), 'wrong');
    await user.click(screen.getByRole('button', { name: 'Sign in' }));
    expect(await screen.findByRole('alert')).toHaveTextContent(message);
    expect(screen.getByRole('button', { name: 'Sign in' })).toBeEnabled();
    expect(fetchMock.calls.filter((c) => c.url === '/api/auth/login')).toHaveLength(1);
  });

  it('toggles password visibility', async () => {
    const user = userEvent.setup();
    mockFetch([anonymous]);
    renderApp(<AppRoutes />, { route: '/login' });
    const password = await screen.findByLabelText('Password');
    expect(password).toHaveAttribute('type', 'password');
    await user.click(screen.getByRole('button', { name: 'Show password' }));
    expect(password).toHaveAttribute('type', 'text');
  });
});

describe('post-login landing', () => {
  it('returns to the requested page when the role may use it, otherwise to the overview', async () => {
    const { landingPath } = await import('../utils/navigation.js');
    expect(landingPath(USERS.manager, '/approvals')).toBe('/approvals');
    expect(landingPath(USERS.employee, '/approvals')).toBe('/dashboard');
    expect(landingPath(USERS.employee, '/requests/12')).toBe('/requests/12');
    expect(landingPath(USERS.manager, '/budget-history')).toBe('/dashboard');
    expect(landingPath(USERS.finance, undefined)).toBe('/dashboard');
  });
});

describe('role-based navigation', () => {
  const links = async (user) => {
    mockFetch([signedIn(user), ...dashboardRoutes, [is('/api/budgets'), { json: [itBudget, hrBudget] }]]);
    renderApp(<AppRoutes />, { route: '/dashboard' });
    const nav = await screen.findByRole('navigation', { name: 'Primary' });
    return within(nav).getAllByRole('link').map((a) => a.textContent);
  };

  it('Employee: no approval queue, no history', async () => {
    expect(await links(USERS.employee)).toEqual(['Overview', 'My Requests', 'New Request', 'Department Budget']);
    expect(screen.queryByRole('link', { name: 'Approval Queue' })).not.toBeInTheDocument();
    expect(screen.queryByRole('link', { name: 'Budget Adjustment History' })).not.toBeInTheDocument();
  });

  it('Manager: approval queue but no budget history', async () => {
    await links(USERS.manager);
    expect(screen.getByRole('link', { name: 'Approval Queue' })).toBeInTheDocument();
    expect(screen.queryByRole('link', { name: 'Budget Adjustment History' })).not.toBeInTheDocument();
  });

  it('Finance: finance queue, all budgets and adjustment history', async () => {
    await links(USERS.finance);
    expect(screen.getByRole('link', { name: 'Finance Approval Queue' })).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Department Budgets' })).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Budget Adjustment History' })).toBeInTheDocument();
  });

  it('blocks a typed URL for a page the role does not use', async () => {
    mockFetch([signedIn(USERS.employee), ...dashboardRoutes]);
    renderApp(<AppRoutes />, { route: '/approvals' });
    expect(await screen.findByText('You do not have access to this page')).toBeInTheDocument();
  });
});

describe('session expiry', () => {
  it('clears local state and returns to login when a call answers 401', async () => {
    let expire = false;
    mockFetch([
      signedIn(USERS.employee),
      [is('/api/requests'), () => (expire ? { status: 401, json: { status: 401, message: 'Session ended' } } : { json: [] })],
      [is('/api/budgets'), { json: [itBudget] }],
    ]);
    renderApp(<AppRoutes />, { route: '/dashboard' });
    await screen.findByText(/Welcome back/);
    expire = true;
    const user = userEvent.setup();
    await user.click(screen.getByRole('link', { name: 'My Requests' }));
    expect(await screen.findByRole('heading', { name: 'Sign in' })).toBeInTheDocument();
    expect(screen.getByText('Your session has ended. Please sign in again.')).toBeInTheDocument();
  });

  it('logout posts with the CSRF header and returns to login', async () => {
    const user = userEvent.setup();
    const fetchMock = mockFetch([signedIn(USERS.employee), csrf, [is('/api/auth/logout', 'POST'), { status: 204 }], ...dashboardRoutes]);
    renderApp(<AppRoutes />, { route: '/dashboard' });
    await screen.findByText(/Welcome back/);
    await user.click(screen.getByRole('button', { name: 'Sign out' }));
    await waitFor(() => expect(screen.getByRole('heading', { name: 'Sign in' })).toBeInTheDocument());
    expect(fetchMock.calls.find((c) => c.url === '/api/auth/logout').headers['X-CSRF-TOKEN']).toBe('t');
  });
});

describe('dashboards use only real data', () => {
  it('Employee with no requests sees an empty state and the real budget', async () => {
    mockFetch([signedIn(USERS.employee), ...dashboardRoutes]);
    renderApp(<AppRoutes />, { route: '/dashboard' });
    expect(await screen.findByText('No requests yet')).toBeInTheDocument();
    expect(screen.getByText('₹75,000.00')).toBeInTheDocument();
    expect(screen.getByText('25.0%')).toBeInTheDocument();
  });

  it('Finance totals are summed from the budgets endpoint', async () => {
    mockFetch([
      signedIn(USERS.finance),
      [is('/api/requests'), { json: [] }],
      [is('/api/budgets'), { json: [itBudget, hrBudget] }],
      [is('/api/approvals/pending'), { json: [{ id: 9, title: 'Big', status: 'PENDING_FINANCE', totalAmount: 30000.5, requester: { id: 1, fullName: 'R' }, department: { id: 10, name: 'IT' }, submittedAt: '2026-01-01T00:00:00Z' }] }],
    ]);
    renderApp(<AppRoutes />, { route: '/dashboard' });
    expect(await screen.findByText('₹1,50,000.00')).toBeInTheDocument(); // allocated
    expect(screen.getByText('₹30,000.00')).toBeInTheDocument(); // committed
    expect(screen.getByText('₹1,20,000.00')).toBeInTheDocument(); // available
    expect(screen.getByText('20.0%')).toBeInTheDocument();
    expect(screen.getAllByText('₹30,000.50').length).toBeGreaterThan(0); // pending value
  });
});

describe('approval queue', () => {
  const item = { id: 12, title: 'Monitors', status: 'PENDING_MANAGER', totalAmount: 12000, requester: { id: 1, fullName: 'IT Employee' }, department: { id: 10, name: 'IT' }, submittedAt: '2026-01-01T00:00:00Z' };

  it('lists queue items with the consequence of approving, and posts the exact payload', async () => {
    const user = userEvent.setup();
    const fetchMock = mockFetch([
      signedIn(USERS.manager), csrf,
      [is('/api/approvals/pending'), { json: [item] }],
      [is('/api/requests/12/approve', 'POST'), { json: { ...item, status: 'PENDING_FINANCE' } }],
    ]);
    renderApp(<AppRoutes />, { route: '/approvals' });
    expect(await screen.findByText('Monitors')).toBeInTheDocument();
    expect(screen.getByText('Forwards to Finance')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Approve request 12' }));
    await user.click(screen.getByRole('button', { name: 'Approve and forward' }));
    await waitFor(() => expect(screen.getByText('Approval recorded.')).toBeInTheDocument());
    const post = fetchMock.calls.find((c) => c.url === '/api/requests/12/approve');
    expect(JSON.parse(post.body)).toEqual({ expectedStatus: 'PENDING_MANAGER' });
  });

  it('keeps the item and shows the conflict when the backend answers 409', async () => {
    const user = userEvent.setup();
    mockFetch([
      signedIn(USERS.manager), csrf,
      [is('/api/approvals/pending'), { json: [item] }],
      [is('/api/requests/12/approve', 'POST'), { status: 409, json: { status: 409, message: 'The request is no longer at the stage you expected' } }],
    ]);
    renderApp(<AppRoutes />, { route: '/approvals' });
    await user.click(await screen.findByRole('button', { name: 'Approve request 12' }));
    await user.click(screen.getByRole('button', { name: 'Approve and forward' }));
    expect(await screen.findByRole('alert')).toHaveTextContent('no longer at the stage');
    expect(screen.queryByText('Approval recorded.')).not.toBeInTheDocument();
  });
});

describe('budgets by role', () => {
  it('Finance sees adjust controls for every department; a Manager sees none', async () => {
    mockFetch([signedIn(USERS.finance), [is('/api/budgets'), { json: [itBudget, hrBudget] }]]);
    const { unmount } = renderApp(<AppRoutes />, { route: '/budgets' });
    expect(await screen.findByRole('button', { name: 'Adjust IT allocation' })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Adjust HR allocation' })).toBeInTheDocument();
    unmount();
    mockFetch([signedIn(USERS.manager), [is('/api/budgets'), { json: [itBudget] }]]);
    renderApp(<AppRoutes />, { route: '/budgets' });
    expect(await screen.findByText('IT')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /Adjust/ })).not.toBeInTheDocument();
  });
});
