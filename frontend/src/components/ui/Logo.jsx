import { useId } from 'react';

export function LogoMark({ size = 36 }) {
  // Unique per instance: a gradient defined inside a hidden logo does not paint the visible ones.
  const gradient = useId();
  return (
    <svg width={size} height={size} viewBox="0 0 64 64" aria-hidden="true" className="logo-mark">
      <defs>
        <linearGradient id={gradient} x1="0" y1="0" x2="1" y2="1">
          <stop offset="0" stopColor="#0D9488" />
          <stop offset="1" stopColor="#6366F1" />
        </linearGradient>
      </defs>
      <rect width="64" height="64" rx="16" fill="#0F172A" />
      <path d="M14 40c8 0 10-16 18-16s10 16 18 16" fill="none" stroke={`url(#${gradient})`} strokeWidth="6" strokeLinecap="round" />
      <circle cx="50" cy="40" r="5" fill="#16A34A" />
      <circle cx="14" cy="40" r="3.5" fill="#F8FAFC" />
    </svg>
  );
}

export default function Logo({ collapsed = false, light = true }) {
  return (
    <span className={`logo${light ? ' logo-light' : ''}`}>
      <LogoMark />
      {!collapsed && <span className="logo-word">Procure<strong>Flow</strong></span>}
    </span>
  );
}
