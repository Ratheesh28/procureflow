const dateTime = new Intl.DateTimeFormat('en-IN', { day: '2-digit', month: 'short', year: 'numeric', hour: '2-digit', minute: '2-digit' });
const dateOnly = new Intl.DateTimeFormat('en-IN', { day: '2-digit', month: 'short', year: 'numeric' });

export function formatDateTime(iso) {
  return iso ? dateTime.format(new Date(iso)) : '—';
}

export function formatDate(iso) {
  return iso ? dateOnly.format(new Date(iso)) : '—';
}

/** "waiting 3 days" since an ISO timestamp, for queue ageing. */
export function waitingLabel(iso, now = Date.now()) {
  if (!iso) return 'submission date unknown';
  const days = Math.floor((now - new Date(iso).getTime()) / 86_400_000);
  if (days < 1) return 'submitted today';
  return `waiting ${days} ${days === 1 ? 'day' : 'days'}`;
}

export function initials(name) {
  return (name || '?')
    .split(/\s+/)
    .filter(Boolean)
    .slice(0, 2)
    .map((part) => part[0].toUpperCase())
    .join('');
}

export const ROLE_LABELS = { EMPLOYEE: 'Employee', MANAGER: 'Manager', FINANCE: 'Finance' };

/** Makes sure a server message ends in punctuation before more text is appended. */
export function sentence(message) {
  const text = String(message ?? '').trim();
  return /[.!?]$/.test(text) ? text : `${text}.`;
}
