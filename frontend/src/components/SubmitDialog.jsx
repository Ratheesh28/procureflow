import { useRef, useState } from 'react';
import { Send } from 'lucide-react';
import Dialog from './ui/Dialog.jsx';
import Button from './ui/Button.jsx';
import { InlineAlert } from './ui/Feedback.jsx';
import { formatInr, toMinor } from '../utils/money.js';
import { sentence } from '../utils/format.js';
import { needsFinance } from '../utils/requestForm.js';

/** Confirms submission. `onConfirm` does the work and throws on failure; the dialog stays open then. */
export default function SubmitDialog({ title, totalAmount, onClose, onConfirm }) {
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState(null);
  const inFlight = useRef(false);
  const finance = needsFinance(toMinor(totalAmount));

  async function confirm() {
    if (inFlight.current) return;
    inFlight.current = true;
    setBusy(true);
    setError(null);
    try {
      await onConfirm();
    } catch (e) {
      setError(e);
      setBusy(false);
      inFlight.current = false;
    }
  }

  return (
    <Dialog
      title="Submit for approval?"
      description={`${title} · ${formatInr(totalAmount)}`}
      onClose={onClose}
      busy={busy}
      footer={(
        <>
          <Button variant="ghost" onClick={onClose} disabled={busy}>Keep as draft</Button>
          <Button icon={Send} busy={busy} onClick={confirm}>Submit request</Button>
        </>
      )}
    >
      <p className="dialog-note">
        {finance
          ? 'Because the total is above ₹10,000, your department Manager reviews it first, then Finance.'
          : 'Your department Manager will review it. Up to ₹10,000, their approval is final.'}
        {' '}After submitting you can no longer edit the request. The department budget is checked now and again at final approval.
      </p>
      {error && <InlineAlert>{sentence(error.message)} Your draft is kept.</InlineAlert>}
    </Dialog>
  );
}
