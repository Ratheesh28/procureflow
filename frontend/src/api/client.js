// The single place that talks to the backend. Native fetch, same-origin relative URLs, session
// cookie managed by the browser (HttpOnly, never read here), CSRF token kept in memory only.

export class ApiError extends Error {
  /**
   * kind: 'network' | 'auth' (401) | 'forbidden' (403) | 'validation' (400) | 'notFound' (404)
   *       | 'conflict' (409) | 'rateLimit' (429) | 'server' (5xx) | 'unknown'
   */
  constructor(status, message, kind) {
    super(message);
    this.name = 'ApiError';
    this.status = status;
    this.kind = kind;
  }
}

function kindOf(status) {
  if (status === 400) return 'validation';
  if (status === 401) return 'auth';
  if (status === 403) return 'forbidden';
  if (status === 404) return 'notFound';
  if (status === 409) return 'conflict';
  if (status === 429) return 'rateLimit';
  if (status >= 500) return 'server';
  return 'unknown';
}

let csrf = null; // { headerName, token } - memory only, never persisted
let csrfInFlight = null;
let sessionExpiredHandler = null;

/** AuthContext registers what should happen when an authenticated call gets 401. */
export function setSessionExpiredHandler(handler) {
  sessionExpiredHandler = handler;
}

export function clearCsrf() {
  csrf = null;
  csrfInFlight = null;
}

// Money fields arrive as JSON numbers. Parsing them as doubles would corrupt amounts beyond ~15 digits,
// so for these fields the exact source text is kept as a string (money.js reads it exactly).
const MONEY_FIELDS = new Set([
  'totalAmount', 'unitPrice', 'lineTotal', 'allocatedAmount', 'committedAmount', 'availableAmount',
  'previousAllocatedAmount', 'newAllocatedAmount',
]);

function parseJson(text) {
  return JSON.parse(text, (key, value, context) =>
    MONEY_FIELDS.has(key) && typeof value === 'number' && typeof context?.source === 'string' ? context.source : value);
}

async function parseBody(response) {
  if (response.status === 204) return null;
  const text = await response.text();
  if (!text) return null;
  try {
    return parseJson(text);
  } catch {
    return null;
  }
}

async function send(path, init) {
  let response;
  try {
    response = await fetch(path, { credentials: 'same-origin', ...init });
  } catch (error) {
    if (error?.name === 'AbortError') throw error;
    throw new ApiError(0, 'Cannot reach the ProcureFlow server. Check that the backend is running.', 'network');
  }
  return response;
}

async function toError(response) {
  const body = await parseBody(response).catch(() => null);
  const fallback = {
    400: 'The request was not valid.',
    401: 'Your session has ended. Please sign in again.',
    403: 'You are not allowed to do that.',
    404: 'That record was not found.',
    409: 'The action conflicts with the current state.',
    429: 'Too many attempts. Wait a few minutes and try again.',
  }[response.status] ?? 'The server could not complete the request.';
  return new ApiError(response.status, body?.message || fallback, kindOf(response.status));
}

/** Fetches a CSRF token. Pass force to replace the cached one (after login, logout or a refusal). */
export async function getCsrf({ force = false } = {}) {
  if (csrf && !force) return csrf;
  if (csrfInFlight && !force) return csrfInFlight;
  csrfInFlight = (async () => {
    const response = await send('/api/auth/csrf', { headers: { Accept: 'application/json' } });
    if (!response.ok) throw await toError(response);
    const body = await parseBody(response);
    csrf = { headerName: body.headerName, token: body.token };
    return csrf;
  })();
  try {
    return await csrfInFlight;
  } finally {
    csrfInFlight = null;
  }
}

/**
 * Calls the API and returns the parsed JSON (or null for 204).
 * Mutations (anything but GET) carry the CSRF header and are never retried automatically: a
 * failed approval or budget change must be a decision made by the person, not by the client.
 */
export async function request(path, { method = 'GET', json, form, signal, auth = true } = {}) {
  const headers = { Accept: 'application/json' };
  let body;
  if (json !== undefined) {
    headers['Content-Type'] = 'application/json';
    body = JSON.stringify(json);
  } else if (form) {
    headers['Content-Type'] = 'application/x-www-form-urlencoded';
    body = new URLSearchParams(form).toString();
  }
  if (method !== 'GET') {
    const token = await getCsrf();
    headers[token.headerName] = token.token;
  }

  const response = await send(path, { method, headers, body, signal });
  if (response.ok) return parseBody(response);

  const error = await toError(response);
  // A refusal may mean the token is stale. Forget it so the next attempt fetches a new one,
  // but do not repeat this request on the person's behalf.
  if (response.status === 403) clearCsrf();
  if (response.status === 401 && auth && sessionExpiredHandler) sessionExpiredHandler(error);
  throw error;
}

export const get = (path, signal) => request(path, { signal });
export const post = (path, json) => request(path, { method: 'POST', json });
export const put = (path, json) => request(path, { method: 'PUT', json });
