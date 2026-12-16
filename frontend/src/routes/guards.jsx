import { Link, Navigate, useLocation } from 'react-router-dom';
import { Loader2, ShieldAlert, WifiOff } from 'lucide-react';
import { useAuth } from '../context/AuthContext.jsx';
import Button from '../components/ui/Button.jsx';
import { LogoMark } from '../components/ui/Logo.jsx';

function Splash({ children }) {
  return <div className="splash">{children}</div>;
}

/** Everything inside needs a signed-in user. The backend still checks every call. */
export function RequireAuth({ children }) {
  const { status, notice, retry } = useAuth();
  const location = useLocation();
  if (status === 'loading') {
    return <Splash><LogoMark size={56} /><p role="status"><Loader2 className="spin" size={16} aria-hidden="true" /> Restoring your session&hellip;</p></Splash>;
  }
  if (status === 'unreachable') {
    return (
      <Splash>
        <WifiOff size={36} aria-hidden="true" />
        <h1>Cannot reach the server</h1>
        <p>{notice}</p>
        <Button onClick={retry}>Try again</Button>
      </Splash>
    );
  }
  if (status === 'anonymous') return <Navigate to="/login" replace state={{ from: location.pathname }} />;
  return children;
}

/** Hides pages a role has no use for. Only a convenience: the API refuses the data anyway. */
export function RequireRole({ roles, children }) {
  const { user } = useAuth();
  if (!roles.includes(user.role)) {
    return (
      <div className="state-box">
        <span className="state-icon"><ShieldAlert size={26} aria-hidden="true" /></span>
        <h3>You do not have access to this page</h3>
        <p>Your role ({user.role.toLowerCase()}) cannot use this part of ProcureFlow.</p>
        <Link className="btn btn-secondary btn-md" to="/dashboard">Back to overview</Link>
      </div>
    );
  }
  return children;
}
