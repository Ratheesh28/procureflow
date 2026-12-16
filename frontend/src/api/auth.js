import { ApiError, clearCsrf, get, getCsrf, request } from './client.js';

/**
 * The exact backend login flow:
 * 1. fetch a CSRF token (this also creates the anonymous session cookie),
 * 2. POST email/password as a form with that token,
 * 3. the session id changes on login, so the old token is dead: fetch a fresh one,
 * 4. read the signed-in user.
 */
export async function login(email, password) {
  await getCsrf({ force: true });
  try {
    await request('/api/auth/login', { method: 'POST', form: { email, password }, auth: false });
  } catch (error) {
    if (error instanceof ApiError && error.kind === 'auth') {
      throw new ApiError(401, 'The email or password is not correct.', 'auth');
    }
    throw error;
  }
  await getCsrf({ force: true });
  return get('/api/auth/me');
}

/** Returns the signed-in user, or null when there is no valid session. */
export async function currentUser(signal) {
  try {
    return await request('/api/auth/me', { signal, auth: false });
  } catch (error) {
    if (error instanceof ApiError && error.kind === 'auth') return null;
    throw error;
  }
}

export async function logout() {
  try {
    await request('/api/auth/logout', { method: 'POST' });
  } finally {
    clearCsrf();
  }
}
