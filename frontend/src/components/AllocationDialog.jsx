import { useRef, useState } from 'react';
import { Save } from 'lucide-react';
import Dialog from './ui/Dialog.jsx';
import Button from './ui/Button.jsx';
import Field from './ui/Field.jsx';
import { InlineAlert } from './ui/Feedback.jsx';
import { updateAllocation } from '../api/budgets.js';
import { formatInr, minorToApiNumber, minorToPlain, parseMoneyInput, toMinor } from '../utils/money.js';

/** Finance-only. Shows the effect of the new figure before sending it; the server still validates. */
export default function AllocationDialog({ budget, onClose, onSaved }) {
  const [amount, setAmount] = useState(minorToPlain(toMinor(budget.allocatedAmount)));
  const [reason, setReason] = useState('');
  const [touched, setTouched] = useState(false);
  const [error, setError] = useState(null);
  const [busy, setBusy] = useState(false);
  const inFlight = useRef(false);

  const current = toMinor(budget.allocatedAmount);
  const committed = toMinor(budget.committedAmount);
  const proposed = parseMoneyInput(amount);
  const difference = proposed === null ? null : proposed - current;
  const projectedAvailable = proposed === null ? null : proposed - committed;

  let amountError;
  if (proposed === null) amountError = 'Enter an amount with up to 2 decimals (at most 13 digits before the point).';
  else if (proposed < committed) amountError = `Cannot be below the committed amount of ${formatInr(committed)}.`;
  else if (proposed === current) amountError = 'This is the current allocation. Enter a different amount.';
  const reasonError = reason.trim() === '' ? 'Give a reason for this change.' : reason.length > 500 ? 'At most 500 characters.' : undefined;

  async function save() {
    if (inFlight.current) return;
    setTouched(true);
    if (amountError || reasonError) return;
    inFlight.current = true;
    setBusy(true);
    setError(null);
    try {
      const saved = await updateAllocation(budget.departmentId, minorToApiNumber(proposed), reason);
      onSaved(saved);
    } catch (e) {
      setError(e);
      setBusy(false);
      inFlight.current = false;
    }
  }

  const sign = difference > 0n ? '+' : '';
  return (
    <Dialog
      title={`Adjust ${budget.departmentName} allocation`}
      description="The change is recorded in the adjustment history."
      onClose={onClose}
      busy={busy}
      footer={(
        <>
          <Button variant="ghost" onClick={onClose} disabled={busy}>Cancel</Button>
          <Button icon={Save} busy={busy} onClick={save}>Confirm change</Button>
        </>
      )}
    >
      <dl className="summary-grid">
        <div><dt>Current allocation</dt><dd>{formatInr(current)}</dd></div>
        <div><dt>Committed</dt><dd>{formatInr(committed)}</dd></div>
        <div><dt>Available now</dt><dd>{formatInr(budget.availableAmount)}</dd></div>
      </dl>
      <Field label="New allocation (INR)" inputMode="decimal" value={amount} onChange={(e) => setAmount(e.target.value)} error={touched || (proposed !== null && proposed < committed) ? amountError : undefined} data-autofocus />
      {proposed !== null && (
        <dl className="summary-grid preview" aria-live="polite">
          <div><dt>Difference</dt><dd className={difference < 0n ? 'neg' : difference > 0n ? 'pos' : ''}>{sign}{formatInr(difference)}</dd></div>
          <div><dt>Projected available</dt><dd className={projectedAvailable < 0n ? 'neg' : ''}>{formatInr(projectedAvailable)}</dd></div>
        </dl>
      )}
      <Field as="textarea" rows={3} label="Reason" value={reason} maxLength={500} onChange={(e) => setReason(e.target.value)} error={touched ? reasonError : undefined} />
      {error && <InlineAlert>{error.message}</InlineAlert>}
    </Dialog>
  );
}
