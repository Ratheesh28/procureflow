import { Check, Circle, Clock, X } from 'lucide-react';
import { buildWorkflow } from '../utils/workflow.js';
import { formatDateTime } from '../utils/format.js';

const STATE_TEXT = { done: 'Completed', current: 'In progress', upcoming: 'Upcoming', rejected: 'Rejected here', skipped: 'Not reached' };
const FINAL_TEXT = { done: 'Request approved', rejected: 'Request rejected', upcoming: 'Awaiting decision' };

/** Draft -> Submitted -> Manager review -> (Finance review) -> Decision, from the request and its real history. */
export default function WorkflowTimeline({ request, history }) {
  const { steps, financeRequired, rejection } = buildWorkflow(request, history ?? []);
  return (
    <section className="workflow" aria-label="Approval workflow">
      <ol className="workflow-steps">
        {steps.map((step) => {
          const Icon = step.state === 'done' ? Check : step.state === 'rejected' ? X : step.state === 'current' ? Clock : Circle;
          return (
            <li key={step.id} className={`wf-step wf-${step.state}`} aria-current={step.state === 'current' ? 'step' : undefined}>
              <span className="wf-dot"><Icon size={14} aria-hidden="true" /></span>
              <div className="wf-text">
                <strong>{step.label}</strong>
                <span className="wf-state">{step.id === 'decision' ? FINAL_TEXT[step.state] : STATE_TEXT[step.state]}</span>
                {step.entry && step.state !== 'upcoming' && step.state !== 'skipped' && (
                  <span className="wf-meta">{step.entry.actedBy?.fullName} &middot; {formatDateTime(step.entry.actedAt)}</span>
                )}
              </div>
            </li>
          );
        })}
      </ol>
      <p className="workflow-note">
        {financeRequired
          ? 'Above ₹10,000: Manager approval is followed by Finance approval.'
          : 'Up to ₹10,000: Manager approval is the final approval.'}
      </p>
      {rejection && (
        <div className="rejection-box">
          <strong>Rejected by {rejection.actedBy?.fullName}</strong>
          <p>{rejection.comments}</p>
        </div>
      )}
    </section>
  );
}
