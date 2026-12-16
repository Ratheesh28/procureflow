import { Link } from 'react-router-dom';
import { waitingLabel } from '../utils/format.js';
import { formatInr } from '../utils/money.js';

export default function QueuePreview({ items, limit = 5 }) {
  return (
    <ul className="recent-list queue-list">
      {items.slice(0, limit).map((r) => (
        <li key={r.id}>
          <Link to={`/requests/${r.id}`}>
            <span className="recent-title"><strong>{r.title}</strong><span className="muted">{r.requester.fullName} &middot; {r.department.name} &middot; {waitingLabel(r.submittedAt)}</span></span>
            <span className="recent-amount">{formatInr(r.totalAmount)}</span>
          </Link>
        </li>
      ))}
    </ul>
  );
}
