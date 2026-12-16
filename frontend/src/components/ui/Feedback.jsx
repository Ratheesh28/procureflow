import { AlertTriangle, Inbox, RotateCw, WifiOff } from 'lucide-react';
import Button from './Button.jsx';

export function Skeleton({ height = 16, width = '100%', radius = 8, className = '' }) {
  return <span className={`skeleton ${className}`} style={{ height, width, borderRadius: radius }} aria-hidden="true" />;
}

export function PageSkeleton({ rows = 5 }) {
  return (
    <div className="skeleton-page" role="status" aria-label="Loading">
      <Skeleton height={28} width="30%" />
      <div className="grid-cards">
        <Skeleton height={104} radius={14} /><Skeleton height={104} radius={14} /><Skeleton height={104} radius={14} /><Skeleton height={104} radius={14} />
      </div>
      {Array.from({ length: rows }, (_, i) => <Skeleton key={i} height={44} />)}
      <span className="sr-only">Loading</span>
    </div>
  );
}

/** A small illustration drawn in SVG, so empty screens are never blank. */
function EmptyArt() {
  return (
    <svg viewBox="0 0 160 120" width="160" height="120" aria-hidden="true" className="empty-art">
      <rect x="22" y="26" width="116" height="78" rx="12" fill="var(--c-slate-100)" />
      <rect x="34" y="16" width="92" height="78" rx="10" fill="#fff" stroke="var(--c-slate-200)" />
      <rect x="46" y="30" width="44" height="7" rx="3.5" fill="var(--c-teal)" opacity=".85" />
      <rect x="46" y="46" width="68" height="6" rx="3" fill="var(--c-slate-200)" />
      <rect x="46" y="58" width="56" height="6" rx="3" fill="var(--c-slate-200)" />
      <circle cx="116" cy="84" r="16" fill="var(--c-indigo)" />
      <path d="M109 84l5 5 9-10" fill="none" stroke="#fff" strokeWidth="3.2" strokeLinecap="round" strokeLinejoin="round" />
    </svg>
  );
}

export function EmptyState({ title, message, action }) {
  return (
    <div className="state-box">
      <EmptyArt />
      <h3>{title}</h3>
      {message && <p>{message}</p>}
      {action}
    </div>
  );
}

export function ErrorState({ error, onRetry, title = 'Something went wrong' }) {
  const offline = error?.kind === 'network';
  const Icon = offline ? WifiOff : error?.kind === 'forbidden' ? AlertTriangle : Inbox;
  return (
    <div className="state-box state-error" role="alert">
      <span className="state-icon"><Icon size={26} aria-hidden="true" /></span>
      <h3>{offline ? 'Cannot reach the server' : title}</h3>
      <p>{error?.message ?? 'Please try again.'}</p>
      {onRetry && <Button variant="secondary" icon={RotateCw} onClick={onRetry}>Try again</Button>}
    </div>
  );
}

export function InlineAlert({ tone = 'error', children }) {
  return <div className={`alert alert-${tone}`} role={tone === 'error' ? 'alert' : 'status'}>{children}</div>;
}
