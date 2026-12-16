import { useRef, useState } from 'react';
import { Navigate, useLocation, useNavigate } from 'react-router-dom';
import { Eye, EyeOff, LogIn, ShieldCheck, Wallet, Workflow } from 'lucide-react';
import Logo from '../components/ui/Logo.jsx';
import WorkflowIllustration from '../components/WorkflowIllustration.jsx';
import Field from '../components/ui/Field.jsx';
import Button from '../components/ui/Button.jsx';
import { InlineAlert } from '../components/ui/Feedback.jsx';
import { useAuth } from '../context/AuthContext.jsx';
import { landingPath } from '../utils/navigation.js';

function flowMessage(error) {
  if (error.kind === 'network') return error.message;
  if (error.kind === 'auth') return error.message;
  if (error.kind === 'forbidden') return 'Sign-in was refused. Reload the page and try again.';
  return error.message || 'Sign-in failed. Please try again.';
}

export default function LoginPage() {
  const { status, user: signedIn, notice, login } = useAuth();
  const navigate = useNavigate();
  const location = useLocation();
  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [showPassword, setShowPassword] = useState(false);
  const [errors, setErrors] = useState({});
  const [failure, setFailure] = useState(null);
  const [busy, setBusy] = useState(false);
  const inFlight = useRef(false);

  if (status === 'authenticated') return <Navigate to={landingPath(signedIn, location.state?.from)} replace />;

  async function submit(event) {
    event.preventDefault();
    if (inFlight.current) return;
    const found = {};
    if (!email.trim()) found.email = 'Enter your work email.';
    else if (!email.includes('@')) found.email = 'Enter a valid email address.';
    if (!password) found.password = 'Enter your password.';
    setErrors(found);
    if (Object.keys(found).length) return;

    inFlight.current = true;
    setBusy(true);
    setFailure(null);
    try {
      const user = await login(email.trim(), password);
      navigate(landingPath(user, location.state?.from), { replace: true });
    } catch (error) {
      setFailure(flowMessage(error));
      setBusy(false);
      inFlight.current = false;
    }
  }

  return (
    <div className="login">
      <section className="login-art">
        <Logo />
        <div className="login-copy">
          <p className="eyebrow">Purchase approvals and department budgets</p>
          <p className="login-headline">Smarter procurement.<br /><span>Controlled spending.</span></p>
          <p className="login-sub">Raise requests, route them to the right approver and keep every department within budget.</p>
        </div>
        <WorkflowIllustration />
        <ul className="login-facts">
          <li><Workflow size={17} aria-hidden="true" /> Two-step approval above &#8377;10,000</li>
          <li><Wallet size={17} aria-hidden="true" /> Budget committed only on final approval</li>
          <li><ShieldCheck size={17} aria-hidden="true" /> Every decision recorded in history</li>
        </ul>
      </section>

      <section className="login-panel">
        <div className="login-card">
          <div className="login-mobile-brand"><Logo /><p>Smarter procurement. Controlled spending.</p></div>
          <h1>Sign in</h1>
          <p className="muted">Use your ProcureFlow work account.</p>
          {notice && !failure && <InlineAlert tone="info">{notice}</InlineAlert>}
          {failure && <InlineAlert>{failure}</InlineAlert>}
          <form onSubmit={submit} noValidate>
            <Field label="Email" type="email" name="email" autoComplete="username" value={email} onChange={(e) => setEmail(e.target.value)} error={errors.email} autoFocus />
            <Field
              label="Password"
              type={showPassword ? 'text' : 'password'}
              name="password"
              autoComplete="current-password"
              value={password}
              onChange={(e) => setPassword(e.target.value)}
              error={errors.password}
              right={(
                <button type="button" className="icon-btn field-toggle" aria-label={showPassword ? 'Hide password' : 'Show password'} aria-pressed={showPassword} onClick={() => setShowPassword((v) => !v)}>
                  {showPassword ? <EyeOff size={18} /> : <Eye size={18} />}
                </button>
              )}
            />
            <Button type="submit" busy={busy} icon={LogIn} className="btn-block">{busy ? 'Signing in…' : 'Sign in'}</Button>
          </form>
          <p className="login-help">Accounts and roles are set up by your administrator.</p>
        </div>
      </section>
    </div>
  );
}
