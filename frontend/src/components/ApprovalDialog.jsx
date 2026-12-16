import { useRef, useState } from 'react';
import { CheckCircle2, XCircle } from 'lucide-react';
import Dialog from './ui/Dialog.jsx';
import Button from './ui/Button.jsx';
import Field from './ui/Field.jsx';
import BudgetImpact from './BudgetImpact.jsx';
import { InlineAlert } from './ui/Feedback.jsx';
import { approveRequest, rejectRequest } from '../api/approvals.js';
import { describeApproval } from '../utils/workflow.js';
import { formatInr } from '../utils/money.js';
import { statusLabel } from '../utils/status.js';

/**
 * Confirms an approval (optional comments) or a rejection (reason required). The dialog reports
 * success only after the backend answers 200; any error stays on screen and nothing is retried.
 * `request` needs: id, title, status (the stage the person saw), totalAmount.
 */
export default function ApprovalDialog({ mode, request, onClose, onDone }) {
  const approving = mode === 'approve';
  const [text, setText] = useState('');
  const [error, setError] = useState(null);
  const [busy, setBusy] = useState(false);
  const [touched, setTouched] = useState(false);
  const inFlight = useRef(false);
  const outcome = describeApproval(request.status, request.totalAmount);
  const reasonMissing = !approving && text.trim() === '';

  async function confirm() {
    if (inFlight.current) return;
    setTouched(true);
    if (reasonMissing) return;
    inFlight.current = true;
    setBusy(true);
    setError(null);
    try {
      const result = approving
        ? await approveRequest(request.id, request.status, text)
        : await rejectRequest(request.id, request.status, text);
      onDone(result, mode);
    } catch (e) {
      setError(e);
      setBusy(false);
      inFlight.current = false;
    }
  }

  return (
    <Dialog
      title={approving ? 'Approve request' : 'Reject request'}
      description={`${request.title} · ${formatInr(request.totalAmount)}`}
      onClose={onClose}
      busy={busy}
      footer={(
        <>
          <Button variant="ghost" onClick={onClose} disabled={busy}>Cancel</Button>
          <Button variant={approving ? 'success' : 'danger'} icon={approving ? CheckCircle2 : XCircle} busy={busy} onClick={confirm}>
            {approving ? (outcome.final ? 'Approve and commit' : 'Approve and forward') : 'Reject request'}
          </Button>
        </>
      )}
    >
      <p className="dialog-note">
        Stage: <strong>{statusLabel(request.status)}</strong>.{' '}
        {approving ? outcome.text : 'Rejecting ends this request. No budget is committed, and the requester sees your reason.'}
      </p>
      {approving && outcome.final && request.department?.id != null && (
        <BudgetImpact departmentId={request.department.id} totalAmount={request.totalAmount} />
      )}
      <Field
        as="textarea"
        rows={4}
        label={approving ? 'Comments (optional)' : 'Reason for rejection'}
        value={text}
        maxLength={1000}
        onChange={(e) => setText(e.target.value)}
        error={touched && reasonMissing ? 'A reason is required to reject a request.' : undefined}
        data-autofocus
      />
      {error && <InlineAlert>{error.message}</InlineAlert>}
    </Dialog>
  );
}
