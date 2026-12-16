import { get, post, put } from './client.js';

export const listMyRequests = (signal) => get('/api/requests', signal);
export const getRequest = (id, signal) => get(`/api/requests/${id}`, signal);
export const getHistory = (id, signal) => get(`/api/requests/${id}/history`, signal);
export const createRequest = (payload) => post('/api/requests', payload);
export const updateRequest = (id, payload) => put(`/api/requests/${id}`, payload);
export const submitRequest = (id) => post(`/api/requests/${id}/submit`);
