import { render } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { AuthProvider } from '../context/AuthContext.jsx';
import { ToastProvider } from '../context/ToastContext.jsx';

/** Builds a fetch mock from a list of [matcher, responder] pairs and records every call. */
export function mockFetch(routes) {
  const calls = [];
  const fn = vi.fn(async (url, init = {}) => {
    const method = init.method ?? 'GET';
    calls.push({ url, method, headers: init.headers ?? {}, body: init.body });
    for (const [matcher, responder] of routes) {
      if (matcher(url, method)) {
        const out = typeof responder === 'function' ? responder({ url, method, init, calls }) : responder;
        if (out instanceof Error) throw out;
        return makeResponse(out);
      }
    }
    return makeResponse({ status: 404, json: { status: 404, message: 'no mock' } });
  });
  globalThis.fetch = fn;
  fn.calls = calls;
  return fn;
}

export function makeResponse({ status = 200, json, raw } = {}) {
  const text = raw ?? (json === undefined ? '' : JSON.stringify(json));
  return new Response(status === 204 ? null : text, { status, headers: { 'Content-Type': 'application/json' } });
}

export const is = (path, verb) => (url, method) => url === path && (!verb || method === verb);

export const USERS = {
  employee: { id: 1, fullName: 'IT Employee', email: 'employee.it@x', role: 'EMPLOYEE', department: { id: 10, name: 'IT' } },
  manager: { id: 2, fullName: 'IT Manager One', email: 'manager1.it@x', role: 'MANAGER', department: { id: 10, name: 'IT' } },
  finance: { id: 3, fullName: 'Finance Officer', email: 'finance@x', role: 'FINANCE', department: { id: 20, name: 'HR' } },
};

export function renderApp(ui, { route = '/' } = {}) {
  return render(
    <MemoryRouter initialEntries={[route]}>
      <ToastProvider>
        <AuthProvider>{ui}</AuthProvider>
      </ToastProvider>
    </MemoryRouter>,
  );
}
