import { Suspense, useEffect, useLayoutEffect, useRef, useState } from 'react';
import { Link, NavLink, Outlet, useLocation } from 'react-router-dom';
import { ChevronRight, LoaderCircle, LogOut, Menu, PanelLeftClose, PanelLeftOpen, X } from 'lucide-react';
import Logo from '../components/ui/Logo.jsx';
import { PageSkeleton } from '../components/ui/Feedback.jsx';
import Avatar from '../components/ui/Avatar.jsx';
import { useAuth } from '../context/AuthContext.jsx';
import { useToast } from '../context/ToastContext.jsx';
import { breadcrumbsFor, navigationFor } from '../utils/navigation.js';
import { ROLE_LABELS } from '../utils/format.js';

const COLLAPSE_KEY = 'procureflow.sidebar.collapsed'; // a display preference only

export default function AppLayout() {
  const { user, logout } = useAuth();
  const toast = useToast();
  const location = useLocation();
  const [collapsed, setCollapsed] = useState(() => localStorage.getItem(COLLAPSE_KEY) === '1');
  const [drawerOpen, setDrawerOpen] = useState(false);
  const [signingOut, setSigningOut] = useState(false);
  const items = navigationFor(user.role);
  const crumbs = breadcrumbsFor(location.pathname);
  const navRef = useRef(null);
  const [marker, setMarker] = useState(null);

  // One highlight that slides to the current page. Purely decorative: aria-current marks the link.
  useLayoutEffect(() => {
    const active = navRef.current?.querySelector('.nav-link.active');
    setMarker(active ? { top: active.offsetTop, height: active.offsetHeight } : null);
  }, [location.pathname, collapsed]);

  useEffect(() => {
    localStorage.setItem(COLLAPSE_KEY, collapsed ? '1' : '0');
  }, [collapsed]);

  useEffect(() => {
    const onKey = (e) => e.key === 'Escape' && setDrawerOpen(false);
    document.addEventListener('keydown', onKey);
    return () => document.removeEventListener('keydown', onKey);
  }, []);

  async function signOut() {
    if (signingOut) return;
    setSigningOut(true);
    try {
      await logout();
    } catch (error) {
      toast.error(error.message);
    }
  }

  return (
    <div className={`shell${collapsed ? ' is-collapsed' : ''}`}>
      <a className="skip-link" href="#main">Skip to content</a>
      {drawerOpen && <div className="scrim" onClick={() => setDrawerOpen(false)} aria-hidden="true" />}
      <aside className={`sidebar${drawerOpen ? ' open' : ''}`} aria-label="Sidebar">
        <div className="sidebar-top">
          <Link to="/dashboard" aria-label="ProcureFlow home" onClick={() => setDrawerOpen(false)}><Logo collapsed={collapsed} /></Link>
          <button type="button" className="icon-btn on-dark mobile-only" aria-label="Close menu" onClick={() => setDrawerOpen(false)}><X size={20} /></button>
        </div>
        <nav aria-label="Primary" ref={navRef}>
          {marker && <span className="nav-marker" aria-hidden="true" style={{ transform: `translateY(${marker.top}px)`, height: marker.height }} />}
          <ul>
            {items.map(({ to, label, group, icon: Icon, end }, index) => (
              <li key={to}>
                {group !== items[index - 1]?.group && <p className="nav-group">{group}</p>}
                <NavLink to={to} end={end} className="nav-link" title={collapsed ? label : undefined} onClick={() => setDrawerOpen(false)}>
                  <Icon size={19} aria-hidden="true" />
                  <span className="nav-label">{label}</span>
                </NavLink>
              </li>
            ))}
          </ul>
        </nav>
        <div className="sidebar-bottom">
          <button type="button" className="nav-link collapse-btn" onClick={() => setCollapsed((c) => !c)} aria-label={collapsed ? 'Expand sidebar' : 'Collapse sidebar'}>
            {collapsed ? <PanelLeftOpen size={19} /> : <PanelLeftClose size={19} />}
            <span className="nav-label">Collapse</span>
          </button>
          <p className="tagline nav-label">Smarter procurement. Controlled spending.</p>
        </div>
      </aside>

      <div className="main-col">
        <header className="topbar">
          <button type="button" className="icon-btn mobile-only" aria-label="Open menu" onClick={() => setDrawerOpen(true)}><Menu size={22} /></button>
          <nav aria-label="Breadcrumb" className="breadcrumbs">
            <ol>
              {crumbs.map((crumb, index) => (
                <li key={crumb.label}>
                  {index > 0 && <ChevronRight size={14} aria-hidden="true" />}
                  {crumb.to ? <Link to={crumb.to}>{crumb.label}</Link> : <span aria-current="page">{crumb.label}</span>}
                </li>
              ))}
            </ol>
          </nav>
          <div className="topbar-user">
            <div className={`user-chip role-${user.role.toLowerCase()}`}>
              <Avatar name={user.fullName} size={32} />
              <div className="user-text">
                <strong>{user.fullName}</strong>
                <span>{ROLE_LABELS[user.role]} &middot; {user.department?.name}</span>
              </div>
            </div>
            <button type="button" className="icon-btn" onClick={signOut} disabled={signingOut} aria-label="Sign out" title={signingOut ? 'Signing out…' : 'Sign out'}>
              {signingOut ? <LoaderCircle size={19} className="spin" aria-hidden="true" /> : <LogOut size={19} aria-hidden="true" />}
            </button>
          </div>
        </header>
        <main id="main" className="content" tabIndex={-1}>
          <div key={location.pathname} className="page-enter"><Suspense fallback={<PageSkeleton rows={3} />}><Outlet /></Suspense></div>
        </main>
      </div>
    </div>
  );
}
