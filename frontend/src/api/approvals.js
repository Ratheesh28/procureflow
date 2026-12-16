import { get, post } from './client.js';

export const listPending = (signal) => get('/api/approvals/pending', signal);

/** expectedStatus is mandatory: it makes a stale click fail with 409 instead of acting on a changed request. */
export const approveRequest = (id, expectedStatus, comments) =>
  post(`/api/requests/${id}/approve`, { expectedStatus, ...(comments?.trim() ? { comments: comments.trim() } : {}) });

export const rejectRequest = (id, expectedStatus, reason) =>
  post(`/api/requests/${id}/reject`, { expectedStatus, reason: reason.trim() });
