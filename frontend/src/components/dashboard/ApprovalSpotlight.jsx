import { Link } from 'react-router-dom';
import { ArrowRight, CheckCircle2, ClipboardCheck } from 'lucide-react';
import { formatInr } from '../../utils/money.js';
import { waitingLabel } from '../../utils/format.js';

/** The approver's first question: is anything waiting on me? The queue is oldest first. */
export default function ApprovalSpotlight({ count, value, oldestSubmittedAt }) {
  const Icon = count > 0 ? ClipboardCheck : CheckCircle2;
  return (
    <section className={`spotlight${count > 0 ? ' needs-action' : ''}`} aria-label="Approvals waiting for you">
      <span className="spotlight-icon"><Icon size={24} aria-hidden="true" /></span>
      <div className="stat-card">
        <p className="stat-label">Awaiting your approval</p>
        <p className="stat-value">{count}</p>
      </div>
      <div className="stat-card">
        <p className="stat-label">Value awaiting approval</p>
        <p className="stat-value">{formatInr(value)}</p>
      </div>
      <p className="spotlight-note">{count > 0 ? `Oldest ${waitingLabel(oldestSubmittedAt)}` : 'You are up to date.'}</p>
      <Link className="btn btn-primary btn-md" to="/approvals">Review queue <ArrowRight size={16} aria-hidden="true" /></Link>
    </section>
  );
}
