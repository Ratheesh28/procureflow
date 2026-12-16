import { useState } from 'react';
import { Link, useParams } from 'react-router-dom';
import { CheckCircle2, Clock, PencilLine, Send, XCircle } from 'lucide-react';
import { getHistory, getRequest, submitRequest } from '../api/requests.js';
import { useAsync } from '../hooks/useAsync.js';
import { useAuth } from '../context/AuthContext.jsx';
import { useToast } from '../context/ToastContext.jsx';
import PageHeader from '../components/ui/PageHeader.jsx';
import Button from '../components/ui/Button.jsx';
import StatusBadge from '../components/ui/StatusBadge.jsx';
import { ErrorState, PageSkeleton } from '../components/ui/Feedback.jsx';
import WorkflowTimeline from '../components/WorkflowTimeline.jsx';
import HistoryList from '../components/HistoryList.jsx';
import ApprovalDialog from '../components/ApprovalDialog.jsx';
import SubmitDialog from '../components/SubmitDialog.jsx';
import { canDecide } from '../utils/permissions.js';
import { formatDateTime } from '../utils/format.js';
import { MANAGER_LIMIT_MINOR, formatInr, toMinor } from '../utils/money.js';

export default function RequestDetailPage() {
  const { id } = useParams();
  const { user } = useAuth();
  const toast = useToast();
  const { data, error, reload } = useAsync(async (signal) => {
    const [request, history] = await Promise.all([getRequest(id, signal), getHistory(id, signal)]);
    return { request, history };
  }, `request-${id}`);
  const [dialog, setDialog] = useState(null); // 'approve' | 'reject' | 'submit'

  if (error) return <ErrorState error={error} onRetry={reload} title={error.kind === 'notFound' ? 'Request not found' : undefined} />;
  if (!data) return <PageSkeleton rows={4} />;
  const { request, history } = data;
  const isOwner = request.requester.id === user.id;

  function decided(_result, mode) {
    setDialog(null);
    toast.success(mode === 'approve' ? 'Approval recorded.' : 'Request rejected.');
    reload();
  }

  async function submit() {
    await submitRequest(request.id);
    setDialog(null);
    toast.success('Request submitted for approval.');
    reload();
  }

  const actions = (
    <>
      {isOwner && request.status === 'DRAFT' && (
        <>
          <Link className="btn btn-secondary btn-md" to={`/requests/${request.id}/edit`}><PencilLine size={16} aria-hidden="true" /> Edit draft</Link>
          <Button icon={Send} onClick={() => setDialog('submit')}>Submit</Button>
        </>
      )}
      {canDecide(user, request) && (
        <>
          <Button variant="danger" icon={XCircle} onClick={() => setDialog('reject')}>Reject</Button>
          <Button variant="success" icon={CheckCircle2} onClick={() => setDialog('approve')}>Approve</Button>
        </>
      )}
    </>
  );

  return (
    <>
      <PageHeader
        title={request.title}
        subtitle={<><StatusBadge status={request.status} /> <span className="muted">Request #{request.id}</span></>}
        actions={actions}
      />
      {canDecide(user, request) && (
        <p className="decision-banner"><Clock size={18} aria-hidden="true" /> This request is waiting for your decision. Check the items and justification first.</p>
      )}
      <div className="grid-two detail-grid">
        <div className="stack">
          <section className="card">
            <header className="card-head"><h2>Request</h2></header>
            <dl className="meta-grid">
              <div><dt>Requester</dt><dd>{request.requester.fullName}</dd></div>
              <div><dt>Department</dt><dd>{request.department.name}</dd></div>
              <div><dt>Created</dt><dd>{formatDateTime(request.createdAt)}</dd></div>
              <div><dt>Submitted</dt><dd>{formatDateTime(request.submittedAt)}</dd></div>
              <div><dt>Approval route</dt><dd>{toMinor(request.totalAmount) > MANAGER_LIMIT_MINOR ? 'Manager, then Finance' : 'Manager only'}</dd></div>
            </dl>
            <h3 className="subhead">Business justification</h3>
            <p className="justification">{request.justification}</p>
          </section>

          <section className="card">
            <header className="card-head"><h2>Items</h2><span className="muted">{request.items.length} {request.items.length === 1 ? 'item' : 'items'}</span></header>
            {request.items.length === 0 ? <p className="muted">This draft has no items yet.</p> : (
              <div className="table-scroll">
                <table className="table compact">
                  <thead><tr><th scope="col">Item</th><th scope="col" className="right">Qty</th><th scope="col" className="right">Unit price</th><th scope="col" className="right">Line total</th></tr></thead>
                  <tbody>
                    {request.items.map((item) => (
                      <tr key={item.id}>
                        <td data-label="Item">{item.itemName}</td>
                        <td data-label="Qty" className="right">{item.quantity}</td>
                        <td data-label="Unit price" className="right">{formatInr(item.unitPrice)}</td>
                        <td data-label="Line total" className="right money">{formatInr(item.lineTotal)}</td>
                      </tr>
                    ))}
                  </tbody>
                  <tfoot><tr><th scope="row" colSpan={3} className="right">Total (calculated by the server)</th><td className="right money total-cell">{formatInr(request.totalAmount)}</td></tr></tfoot>
                </table>
              </div>
            )}
          </section>
        </div>

        <div className="stack">
          <section className="card">
            <header className="card-head"><h2>Approval workflow</h2></header>
            <WorkflowTimeline request={request} history={history} />
          </section>
          <section className="card">
            <header className="card-head"><h2>History</h2></header>
            <HistoryList history={history} />
          </section>
        </div>
      </div>

      {dialog === 'submit' && <SubmitDialog title={request.title} totalAmount={request.totalAmount} onClose={() => setDialog(null)} onConfirm={submit} />}
      {(dialog === 'approve' || dialog === 'reject') && <ApprovalDialog mode={dialog} request={request} onClose={() => setDialog(null)} onDone={decided} />}
    </>
  );
}
