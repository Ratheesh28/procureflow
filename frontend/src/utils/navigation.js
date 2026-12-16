import { ClipboardCheck, FilePlus2, FileText, History, LayoutDashboard, Wallet } from 'lucide-react';

const ALL = ['EMPLOYEE', 'MANAGER', 'FINANCE'];

/** Navigation by role. This only decides what is shown: the backend enforces every permission. */
export function navigationFor(role) {
  const items = [
    { to: '/dashboard', group: 'Workspace', label: 'Overview', icon: LayoutDashboard, roles: ALL },
    { to: '/requests', group: 'Workspace', label: 'My Requests', icon: FileText, roles: ALL, end: true },
    { to: '/requests/new', group: 'Workspace', label: 'New Request', icon: FilePlus2, roles: ALL },
    { to: '/approvals', group: 'Control', label: role === 'FINANCE' ? 'Finance Approval Queue' : 'Approval Queue', icon: ClipboardCheck, roles: ['MANAGER', 'FINANCE'] },
    { to: '/budgets', group: 'Control', label: role === 'FINANCE' ? 'Department Budgets' : 'Department Budget', icon: Wallet, roles: ALL },
    { to: '/budget-history', group: 'Control', label: 'Budget Adjustment History', icon: History, roles: ['FINANCE'] },
  ];
  return items.filter((item) => item.roles.includes(role));
}

export function breadcrumbsFor(pathname) {
  const home = { label: 'Overview', to: '/dashboard' };
  if (pathname === '/dashboard') return [{ label: 'Overview' }];
  if (pathname === '/requests') return [home, { label: 'My Requests' }];
  if (pathname === '/requests/new') return [home, { label: 'My Requests', to: '/requests' }, { label: 'New Request' }];
  const edit = pathname.match(/^\/requests\/(\d+)\/edit$/);
  if (edit) return [home, { label: 'My Requests', to: '/requests' }, { label: `Request #${edit[1]}`, to: `/requests/${edit[1]}` }, { label: 'Edit' }];
  const detail = pathname.match(/^\/requests\/(\d+)$/);
  if (detail) return [home, { label: 'Requests', to: '/requests' }, { label: `Request #${detail[1]}` }];
  if (pathname === '/approvals') return [home, { label: 'Approvals' }];
  if (pathname === '/budgets') return [home, { label: 'Budgets' }];
  if (pathname === '/budget-history') return [home, { label: 'Budgets', to: '/budgets' }, { label: 'Adjustment History' }];
  return [home, { label: 'Not found' }];
}

/** Where to go after sign-in: the page the person asked for, but only if their role has it. */
export function landingPath(user, from) {
  if (!from || from === '/login') return '/dashboard';
  const allowed = navigationFor(user.role).some((item) => from === item.to || from.startsWith(`${item.to}/`));
  return allowed ? from : '/dashboard';
}
