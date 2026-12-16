import { get, put } from './client.js';

export const listBudgets = (signal) => get('/api/budgets', signal);
export const getBudget = (departmentId, signal) => get(`/api/budgets/${departmentId}`, signal);
export const getBudgetHistory = (departmentId, signal) => get(`/api/budgets/${departmentId}/history`, signal);
export const updateAllocation = (departmentId, allocatedAmount, reason) =>
  put(`/api/budgets/${departmentId}/allocation`, { allocatedAmount, reason: reason.trim() });
