import { CheckCircle2, Send, XCircle } from 'lucide-react';
import { formatDateTime } from '../utils/format.js';
import { sortHistory } from '../utils/history.js';
import { statusLabel } from '../utils/status.js';

const ACTIONS = {
  SUBMIT: { label: 'Submitted', icon: Send, tone: 'indigo' },
  APPROVE: { label: 'Approved', icon: CheckCircle2, tone: 'green' },
  REJECT: { label: 'Rejected', icon: XCircle, tone: 'red' },
};

export default function HistoryList({ history }) {
  if (!history?.length) return <p className="muted">No actions have been recorded yet.</p>;
  return (
    <ol className="history">
      {sortHistory(history).map((entry) => {
        const meta = ACTIONS[entry.action] ?? { label: entry.action, icon: Send, tone: 'slate' };
        const Icon = meta.icon;
        return (
          <li key={entry.id}>
            <span className={`history-icon tone-${meta.tone}`}><Icon size={16} aria-hidden="true" /></span>
            <div>
              <p><strong>{meta.label}</strong> by {entry.actedBy?.fullName}</p>
              <p className="muted">{statusLabel(entry.previousStatus)} &rarr; {statusLabel(entry.resultingStatus)} &middot; {formatDateTime(entry.actedAt)}</p>
              {entry.comments && <p className="history-comment">&ldquo;{entry.comments}&rdquo;</p>}
            </div>
          </li>
        );
      })}
    </ol>
  );
}
