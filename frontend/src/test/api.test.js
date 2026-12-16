import { beforeEach, describe, expect, it, vi } from 'vitest';
import { ApiError, clearCsrf, request, setSessionExpiredHandler } from '../api/client.js';
import { login, logout } from '../api/auth.js';
import { approveRequest, rejectRequest } from '../api/approvals.js';
import { is, mockFetch } from './helpers.jsx';

const csrfBody = (token) => ({ json: { headerName: 'X-CSRF-TOKEN', token } });

beforeEach(() => {
  clearCsrf();
  setSessionExpiredHandler(null);
});

describe('login flow', () => {
  it('fetches a token, posts the form with it, then fetches a FRESH token and reads the user', async () => {
    let tokenNumber = 0;
    const fetchMock = mockFetch([
      [is('/api/auth/csrf', 'GET'), () => csrfBody(`token-${++tokenNumber}`)],
      [is('/api/auth/login', 'POST'), { status: 200 }],
      [is('/api/auth/me', 'GET'), { json: { id: 1, fullName: 'A', role: 'EMPLOYEE' } }],
    ]);
    const user = await login('a@b.c', 'secret');
    expect(user.fullName).toBe('A');
    expect(fetchMock.calls.map((c) => `${c.method} ${c.url}`)).toEqual([
      'GET /api/auth/csrf', 'POST /api/auth/login', 'GET /api/auth/csrf', 'GET /api/auth/me',
    ]);
    const post = fetchMock.calls[1];
    expect(post.headers['X-CSRF-TOKEN']).toBe('token-1');
    expect(post.headers['Content-Type']).toBe('application/x-www-form-urlencoded');
    expect(post.body).toBe('email=a%40b.c&password=secret');
    // After login a new token exists, and it is the one used for the next mutation.
    fetchMock.calls.length = 0;
    mockFetch([[is('/api/requests/5/submit', 'POST'), { json: {} }]]);
    await request('/api/requests/5/submit', { method: 'POST' });
    expect(globalThis.fetch.calls[0].headers['X-CSRF-TOKEN']).toBe('token-2');
  });

  it('reports wrong credentials with one plain message and does not treat it as an expired session', async () => {
    const expired = vi.fn();
    setSessionExpiredHandler(expired);
    mockFetch([
      [is('/api/auth/csrf'), csrfBody('t')],
      [is('/api/auth/login'), { status: 401, json: { status: 401, message: 'Invalid credentials' } }],
    ]);
    await expect(login('a@b.c', 'bad')).rejects.toMatchObject({ kind: 'auth', message: 'The email or password is not correct.' });
    expect(expired).not.toHaveBeenCalled();
  });

  it('never writes credentials or tokens to browser storage', async () => {
    mockFetch([
      [is('/api/auth/csrf'), csrfBody('secret-token-value')],
      [is('/api/auth/login'), { status: 200 }],
      [is('/api/auth/me'), { json: { id: 1 } }],
    ]);
    await login('a@b.c', 'secret-password');
    const stored = JSON.stringify({ ...localStorage }) + JSON.stringify({ ...sessionStorage });
    expect(stored).not.toContain('secret');
  });

  it('logout sends the CSRF header and tolerates the empty 204 answer', async () => {
    const fetchMock = mockFetch([
      [is('/api/auth/csrf'), csrfBody('t1')],
      [is('/api/auth/logout', 'POST'), { status: 204 }],
    ]);
    await expect(logout()).resolves.toBeUndefined();
    expect(fetchMock.calls.find((c) => c.url === '/api/auth/logout').headers['X-CSRF-TOKEN']).toBe('t1');
  });
});

describe('error handling', () => {
  it.each([
    [400, 'validation'], [401, 'auth'], [403, 'forbidden'], [404, 'notFound'], [409, 'conflict'], [500, 'server'],
  ])('maps HTTP %i to kind %s and keeps the server message', async (status, kind) => {
    mockFetch([[is('/api/x'), { status, json: { status, message: `msg ${status}` } }]]);
    await expect(request('/api/x')).rejects.toMatchObject({ kind, status, message: `msg ${status}` });
  });

  it('turns a network failure into a clear offline error', async () => {
    mockFetch([[is('/api/x'), new TypeError('Failed to fetch')]]);
    const error = await request('/api/x').catch((e) => e);
    expect(error).toBeInstanceOf(ApiError);
    expect(error.kind).toBe('network');
  });

  it('calls the session-expired handler on 401 for authenticated calls', async () => {
    const expired = vi.fn();
    setSessionExpiredHandler(expired);
    mockFetch([[is('/api/requests'), { status: 401, json: { status: 401, message: 'Your session has ended' } }]]);
    await expect(request('/api/requests')).rejects.toMatchObject({ kind: 'auth' });
    expect(expired).toHaveBeenCalledTimes(1);
  });

  it('does not retry a failed mutation by itself and forgets the token after a 403', async () => {
    const fetchMock = mockFetch([
      [is('/api/auth/csrf'), csrfBody('t1')],
      [is('/api/requests/9/approve', 'POST'), { status: 403, json: { status: 403, message: 'Forbidden' } }],
    ]);
    await expect(request('/api/requests/9/approve', { method: 'POST', json: {} })).rejects.toMatchObject({ kind: 'forbidden' });
    expect(fetchMock.calls.filter((c) => c.url.includes('approve'))).toHaveLength(1);
    // The next mutation fetches a new token first.
    await request('/api/requests/9/approve', { method: 'POST', json: {} }).catch(() => {});
    expect(fetchMock.calls.filter((c) => c.url === '/api/auth/csrf')).toHaveLength(2);
  });
});

describe('approval payloads', () => {
  it('approve sends expectedStatus and trimmed optional comments', async () => {
    const fetchMock = mockFetch([[is('/api/auth/csrf'), csrfBody('t')], [is('/api/requests/7/approve', 'POST'), { json: { id: 7 } }]]);
    await approveRequest(7, 'PENDING_MANAGER', '  fine  ');
    const call = fetchMock.calls.find((c) => c.url.endsWith('/approve'));
    expect(JSON.parse(call.body)).toEqual({ expectedStatus: 'PENDING_MANAGER', comments: 'fine' });
    expect(call.headers['Content-Type']).toBe('application/json');
    await approveRequest(7, 'PENDING_FINANCE', '   ');
    expect(JSON.parse(fetchMock.calls.filter((c) => c.url.endsWith('/approve')).at(-1).body)).toEqual({ expectedStatus: 'PENDING_FINANCE' });
  });
  it('reject sends expectedStatus and the reason', async () => {
    const fetchMock = mockFetch([[is('/api/auth/csrf'), csrfBody('t')], [is('/api/requests/7/reject', 'POST'), { json: { id: 7 } }]]);
    await rejectRequest(7, 'PENDING_FINANCE', ' Too costly ');
    expect(JSON.parse(fetchMock.calls.find((c) => c.url.endsWith('/reject')).body)).toEqual({ expectedStatus: 'PENDING_FINANCE', reason: 'Too costly' });
  });
});

describe('money precision', () => {
  it('keeps money fields as exact text instead of rounding them through a double', async () => {
    mockFetch([[is('/api/budgets/1'), { raw: '{"allocatedAmount":12345678901234567.89,"committedAmount":0.10,"count":12345678901234567}' }]]);
    const body = await request('/api/budgets/1');
    expect(body.allocatedAmount).toBe('12345678901234567.89');
    expect(body.committedAmount).toBe('0.10');
    expect(typeof body.count).toBe('number'); // other numbers are untouched
  });
});
