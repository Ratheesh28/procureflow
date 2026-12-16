import { sortHistory } from './history.js';
import { MANAGER_LIMIT_MINOR, toMinor } from './money.js';

/**
 * Describes the approval journey of a request for the timeline component, using only the request
 * and its recorded history. Nothing is invented: a step has a time/person only if history has it.
 *
 * Steps: Draft -> Submitted -> Manager review -> (Finance review, only when needed) -> Decision.
 */
export function buildWorkflow(request, history = []) {
  const total = toMinor(request.totalAmount);
  const financeSeen = history.some((h) => h.previousStatus === 'PENDING_FINANCE' || h.resultingStatus === 'PENDING_FINANCE');
  const financeRequired = total > MANAGER_LIMIT_MINOR || financeSeen;
  const entries = sortHistory(history);
  const find = (predicate) => entries.find(predicate);

  const submit = find((h) => h.action === 'SUBMIT');
  const managerDecision = find((h) => h.previousStatus === 'PENDING_MANAGER' && h.action !== 'SUBMIT');
  const financeDecision = find((h) => h.previousStatus === 'PENDING_FINANCE' && h.action !== 'SUBMIT');
  const status = request.status;
  const rejected = status === 'REJECTED';
  const rejectionEntry = find((h) => h.action === 'REJECT');

  const steps = [
    { id: 'draft', label: 'Draft', state: 'done', detail: null },
    {
      id: 'submitted',
      label: 'Submitted',
      state: status === 'DRAFT' ? 'current' : 'done',
      entry: submit,
    },
    {
      id: 'manager',
      label: 'Manager review',
      entry: managerDecision,
      state: statusToState(status, 'PENDING_MANAGER', managerDecision, rejectionEntry, 'PENDING_MANAGER'),
    },
  ];
  if (financeRequired) {
    steps.push({
      id: 'finance',
      label: 'Finance review',
      entry: financeDecision,
      state: statusToState(status, 'PENDING_FINANCE', financeDecision, rejectionEntry, 'PENDING_FINANCE'),
    });
  }
  steps.push({
    id: 'decision',
    label: status === 'REJECTED' ? 'Rejected' : 'Approved',
    entry: status === 'APPROVED' || rejected ? entries[entries.length - 1] : undefined,
    state: status === 'APPROVED' ? 'done' : rejected ? 'rejected' : 'upcoming',
  });
  return { steps, financeRequired, rejection: rejected ? rejectionEntry : null };
}

function statusToState(status, stage, decision, rejection, stageStatus) {
  if (status === 'DRAFT') return 'upcoming';
  if (status === stageStatus) return 'current';
  if (status === 'REJECTED' && rejection?.previousStatus === stage) return 'rejected';
  if (decision && decision.action === 'APPROVE') return 'done';
  if (status === 'REJECTED') return 'skipped';
  if (status === 'APPROVED') return 'done';
  if (status === 'PENDING_FINANCE' && stage === 'PENDING_MANAGER') return 'done';
  return 'upcoming';
}

/** What approving would do: used for the explanation in the approval dialog. */
export function describeApproval(status, totalAmount) {
  const total = toMinor(totalAmount);
  if (status === 'PENDING_MANAGER') {
    return total > MANAGER_LIMIT_MINOR
      ? { final: false, text: 'The total is above ₹10,000, so approving forwards this request to Finance. No budget is committed yet.' }
      : { final: true, text: 'The total is ₹10,000 or less, so your approval is final. The amount is committed to the department budget.' };
  }
  return { final: true, text: 'Finance approval is final. The amount is committed to the department budget now.' };
}
