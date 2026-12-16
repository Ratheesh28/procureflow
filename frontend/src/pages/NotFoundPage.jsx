import { Link } from 'react-router-dom';
import { Compass } from 'lucide-react';

export default function NotFoundPage() {
  return (
    <div className="state-box">
      <span className="state-icon"><Compass size={28} aria-hidden="true" /></span>
      <h3>Page not found</h3>
      <p>The page you are looking for does not exist or has moved.</p>
      <Link className="btn btn-primary btn-md" to="/dashboard">Go to overview</Link>
    </div>
  );
}
