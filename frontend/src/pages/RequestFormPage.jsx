import { useRef, useState } from 'react';
import { Link, useNavigate, useParams } from 'react-router-dom';
import { Plus, Save, Send, Trash2 } from 'lucide-react';
import { createRequest, getRequest, submitRequest, updateRequest } from '../api/requests.js';
import { useAsync } from '../hooks/useAsync.js';
import { useAuth } from '../context/AuthContext.jsx';
import { useToast } from '../context/ToastContext.jsx';
import PageHeader from '../components/ui/PageHeader.jsx';
import Field from '../components/ui/Field.jsx';
import Button from '../components/ui/Button.jsx';
import SubmitDialog from '../components/SubmitDialog.jsx';
import { ErrorState, InlineAlert, PageSkeleton } from '../components/ui/Feedback.jsx';
import { LIMITS, formFromRequest, grandTotalMinor, hasErrors, lineTotalMinor, needsFinance, newItem, toPayload, validateForm } from '../utils/requestForm.js';
import { MANAGER_LIMIT_MINOR, formatInr, percentOf } from '../utils/money.js';
import { sentence } from '../utils/format.js';

export default function RequestFormPage() {
  const { id } = useParams();
  const editing = Boolean(id);
  const { user } = useAuth();
  const { data, error, loading, reload } = useAsync((signal) => (editing ? getRequest(id, signal) : Promise.resolve(null)), `form-${id ?? 'new'}`);

  if (editing && error) return <ErrorState error={error} onRetry={reload} />;
  if (editing && (loading || !data)) return <PageSkeleton rows={3} />;
  if (editing && (data.status !== 'DRAFT' || data.requester.id !== user.id)) {
    return (
      <div className="state-box">
        <h3>This request can no longer be edited</h3>
        <p>Only the owner can edit a request, and only while it is a draft.</p>
        <Link className="btn btn-secondary btn-md" to={`/requests/${id}`}>View request</Link>
      </div>
    );
  }
  return <RequestForm key={id ?? 'new'} existing={data} />;
}

/** Where the running total sits against the ₹10,000 Manager limit, and so who has to approve. */
function ThresholdMeter({ total }) {
  const finance = needsFinance(total);
  return (
    <div className={`threshold${finance ? ' over' : ''}`} aria-hidden="true">
      <div className="threshold-track"><span style={{ transform: `scaleX(${percentOf(total, MANAGER_LIMIT_MINOR) / 100})` }} /></div>
      <ol>
        <li className="on">Manager</li>
        <li className={finance ? 'on' : ''}>Finance {finance ? 'required' : 'above ₹10,000'}</li>
      </ol>
    </div>
  );
}

function RequestForm({ existing }) {
  const navigate = useNavigate();
  const toast = useToast();
  const [form, setForm] = useState(() => (existing ? formFromRequest(existing) : { title: '', justification: '', items: [newItem()] }));
  const [savedId, setSavedId] = useState(existing?.id ?? null);
  const [errors, setErrors] = useState({ items: {} });
  const [showErrors, setShowErrors] = useState(false);
  const [failure, setFailure] = useState(null);
  const [busy, setBusy] = useState(false);
  const [confirming, setConfirming] = useState(false);
  const inFlight = useRef(false);

  const total = grandTotalMinor(form.items);

  function change(patch) {
    const next = { ...form, ...patch };
    setForm(next);
    if (showErrors) setErrors(validateForm(next));
  }
  const changeItem = (key, patch) => change({ items: form.items.map((i) => (i.key === key ? { ...i, ...patch } : i)) });

  function check(forSubmit) {
    const found = validateForm(form, { forSubmit });
    setErrors(found);
    setShowErrors(true);
    return !hasErrors(found);
  }

  /** Creates the draft the first time, updates it afterwards. Returns the saved request. */
  async function save() {
    const payload = toPayload(form);
    const saved = savedId ? await updateRequest(savedId, payload) : await createRequest(payload);
    setSavedId(saved.id);
    return saved;
  }

  async function saveDraft() {
    if (inFlight.current || !check(false)) return;
    inFlight.current = true;
    setBusy(true);
    setFailure(null);
    try {
      const saved = await save();
      toast.success('Draft saved.');
      navigate(`/requests/${saved.id}`);
    } catch (e) {
      setFailure(e);
      setBusy(false);
      inFlight.current = false;
    }
  }

  function openConfirm() {
    if (inFlight.current || !check(true)) return;
    setFailure(null);
    setConfirming(true);
  }

  // Runs inside SubmitDialog. The draft is saved first so the server totals what will be submitted.
  async function saveAndSubmit() {
    inFlight.current = true;
    try {
      const saved = await save();
      await submitRequest(saved.id);
      toast.success('Request submitted for approval.');
      navigate(`/requests/${saved.id}`);
    } catch (e) {
      inFlight.current = false;
      throw e;
    }
  }

  return (
    <>
      <PageHeader
        title={existing ? `Edit draft #${existing.id}` : 'New purchase request'}
        subtitle="Totals are calculated for you here and confirmed by the server."
      />
      <form className="request-form" noValidate onSubmit={(e) => e.preventDefault()}>
        <section className="card form-section">
          <h2 className="section-title"><span aria-hidden="true">1</span>Details</h2>
          <Field label="Title" value={form.title} maxLength={LIMITS.title} onChange={(e) => change({ title: e.target.value })} error={showErrors ? errors.title : undefined} placeholder="e.g. Laptops for new joiners" />
          <Field
            as="textarea" rows={4} label="Business justification" value={form.justification} maxLength={LIMITS.justification}
            onChange={(e) => change({ justification: e.target.value })} error={showErrors ? errors.justification : undefined}
            hint={`${form.justification.length}/${LIMITS.justification}`}
          />
        </section>

        <section className="card form-section">
          <header className="card-head"><h2 className="section-title"><span aria-hidden="true">2</span>Line items</h2><span className="muted">{form.items.length}/{LIMITS.maxItems}</span></header>
          {form.items.length === 0 && <p className="muted">No items yet. Drafts may be empty, but a request needs at least one item to be submitted.</p>}
          <ul className="items-list">
            {form.items.map((item, index) => {
              const rowErrors = (showErrors && errors.items[item.key]) || {};
              const line = lineTotalMinor(item);
              return (
                <li key={item.key} className="item-row">
                  <Field label={`Item ${index + 1} name`} value={item.itemName} maxLength={LIMITS.itemName} onChange={(e) => changeItem(item.key, { itemName: e.target.value })} error={rowErrors.itemName} />
                  <Field label="Quantity" inputMode="numeric" value={item.quantity} onChange={(e) => changeItem(item.key, { quantity: e.target.value })} error={rowErrors.quantity} />
                  <Field label="Unit price (INR)" inputMode="decimal" value={item.unitPrice} onChange={(e) => changeItem(item.key, { unitPrice: e.target.value })} error={rowErrors.unitPrice} placeholder="0.00" />
                  <div className="line-total"><span className="label">Line total</span><strong>{line === null ? '—' : formatInr(line)}</strong></div>
                  <button type="button" className="icon-btn danger" aria-label={`Remove item ${index + 1}`} onClick={() => change({ items: form.items.filter((i) => i.key !== item.key) })}><Trash2 size={18} /></button>
                </li>
              );
            })}
          </ul>
          <Button variant="secondary" icon={Plus} disabled={form.items.length >= LIMITS.maxItems} onClick={() => change({ items: [...form.items, newItem()] })}>Add item</Button>
          {showErrors && errors.general && <InlineAlert>{errors.general}</InlineAlert>}
        </section>

        <section className="card form-footer">
          <ThresholdMeter total={total} />
          <div className="grand-total" aria-live="polite">
            <span>Grand total</span>
            <strong>{formatInr(total)}</strong>
            <span className="muted">{needsFinance(total) ? 'Needs Manager and Finance approval' : 'Manager approval is final'}</span>
          </div>
          <div className="form-actions">
            <Link className="btn btn-ghost btn-md" to={existing ? `/requests/${existing.id}` : '/requests'}>Cancel</Link>
            <Button variant="secondary" icon={Save} busy={busy} onClick={saveDraft}>Save draft</Button>
            <Button icon={Send} disabled={busy} onClick={openConfirm}>Submit request</Button>
          </div>
        </section>
        {failure && <InlineAlert>{sentence(failure.message)} Your entries are kept.</InlineAlert>}
      </form>
      {confirming && (
        <SubmitDialog title={form.title.trim()} totalAmount={total} onClose={() => setConfirming(false)} onConfirm={saveAndSubmit} />
      )}
    </>
  );
}
