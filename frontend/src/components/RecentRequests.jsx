import { Link } from 'react-router-dom';
import StatusBadge from './ui/StatusBadge.jsx';
import { formatDate } from '../utils/format.js';
import { formatInr } from '../utils/money.js';

/** Compact list of the newest own requests (the API returns them newest first). */
export default function RecentRequests({ requests, limit = 5 }) {
  return (
    <ul className="recent-list">
      {requests.slice(0, limit).map((r) => (
        <li key={r.id}>
          <Link to={`/requests/${r.id}`}>
            <span className="recent-title"><strong>{r.title}</strong><span className="muted">#{r.id} &middot; {formatDate(r.submittedAt ?? r.createdAt)}</span></span>
            <span className="recent-amount">{formatInr(r.totalAmount)}</span>
            <StatusBadge status={r.status} />
          </Link>
        </li>
      ))}
    </ul>
  );
}
