import { useMemo, useState } from 'react';
import { Link } from 'react-router-dom';
import { CheckCircle2, Eye, Search, XCircle } from 'lucide-react';
import { listPending } from '../api/approvals.js';
import { useAsync } from '../hooks/useAsync.js';
import { useAuth } from '../context/AuthContext.jsx';
import { useToast } from '../context/ToastContext.jsx';
import PageHeader from '../components/ui/PageHeader.jsx';
import Button from '../components/ui/Button.jsx';
import DataTable from '../components/ui/DataTable.jsx';
import StatusBadge from '../components/ui/StatusBadge.jsx';
import { EmptyState, ErrorState, PageSkeleton } from '../components/ui/Feedback.jsx';
import ApprovalDialog from '../components/ApprovalDialog.jsx';
import { formatDate, waitingLabel } from '../utils/format.js';
import { formatInr, sumMinor, toMinor } from '../utils/money.js';
import { describeApproval } from '../utils/workflow.js';

export default function ApprovalQueuePage() {
  const { user } = useAuth();
  const toast = useToast();
  const { data, error, loading, reload } = useAsync(listPending, `pending-${user.id}`);
  const [query, setQuery] = useState('');
  const [active, setActive] = useState(null); // { mode, item }
  const finance = user.role === 'FINANCE';

  const rows = useMemo(() => {
    const q = query.trim().toLowerCase();
    return (data ?? []).filter((r) => !q || r.title.toLowerCase().includes(q) || r.requester.fullName.toLowerCase().includes(q) || r.department.name.toLowerCase().includes(q));
  }, [data, query]);

  const columns = [
    { key: 'title', header: 'Request', sortValue: (r) => r.title.toLowerCase(), render: (r) => <Link to={`/requests/${r.id}`} className="cell-title"><strong>{r.title}</strong><span className="muted">#{r.id}</span></Link> },
    { key: 'requester', header: 'Requester', sortValue: (r) => r.requester.fullName.toLowerCase(), render: (r) => <span className="cell-title"><strong>{r.requester.fullName}</strong><span className="muted">{r.department.name}</span></span> },
    { key: 'submitted', header: 'Submitted', sortValue: (r) => new Date(r.submittedAt).getTime(), render: (r) => formatDate(r.submittedAt) },
    { key: 'total', header: 'Total', align: 'right', sortValue: (r) => toMinor(r.totalAmount), render: (r) => <span className="money">{formatInr(r.totalAmount)}</span> },
    {
      key: 'stage', header: 'Stage',
      render: (r) => (
        <span className="stage-cell">
          <StatusBadge status={r.status} />
          <span className="muted small">{describeApproval(r.status, r.totalAmount).final ? 'Approval is final' : 'Forwards to Finance'}</span>
        </span>
      ),
    },
    {
      key: 'actions', header: 'Actions', align: 'right',
      render: (r) => (
        <span className="row-actions">
          <Link className="icon-btn" to={`/requests/${r.id}`} aria-label={`View request ${r.id}`} title="View details"><Eye size={18} aria-hidden="true" /></Link>
          <Button size="sm" variant="success" icon={CheckCircle2} onClick={() => setActive({ mode: 'approve', item: r })} aria-label={`Approve request ${r.id}`}>Approve</Button>
          <Button size="sm" variant="danger" icon={XCircle} onClick={() => setActive({ mode: 'reject', item: r })} aria-label={`Reject request ${r.id}`}>Reject</Button>
        </span>
      ),
    },
  ];

  function decided(_result, mode) {
    setActive(null);
    toast.success(mode === 'approve' ? 'Approval recorded.' : 'Request rejected.');
    reload();
  }

  return (
    <>
      <PageHeader
        title={finance ? 'Finance approval queue' : 'Approval queue'}
        subtitle={finance ? 'Requests above ₹10,000 that a Manager has approved. Your approval commits the budget.' : `Submitted requests from the ${user.department?.name} department. Your own requests are not listed.`}
      />
      {error ? <ErrorState error={error} onRetry={reload} />
        : loading && !data ? <PageSkeleton rows={4} />
        : data.length === 0 ? <EmptyState title="You are all caught up" message="Nothing is waiting for your decision right now." />
        : (
          <>
            <dl className="queue-summary">
              <div><dt>Waiting</dt><dd>{data.length} {data.length === 1 ? 'request' : 'requests'}</dd></div>
              <div><dt>Combined value</dt><dd>{formatInr(sumMinor(data.map((r) => r.totalAmount)))}</dd></div>
              <div><dt>Longest wait</dt><dd>{waitingLabel(data.map((r) => r.submittedAt).sort()[0]).replace('waiting ', '')}</dd></div>
            </dl>
            <div className="toolbar">
              <label className="search">
                <Search size={16} aria-hidden="true" />
                <span className="sr-only">Search the queue</span>
                <input type="search" placeholder="Search title, requester or department" value={query} onChange={(e) => setQuery(e.target.value)} />
              </label>
            </div>
            {rows.length === 0 ? <EmptyState title="No matches" message="Try a different search." />
              : <DataTable key={query} columns={columns} rows={rows} rowKey={(r) => r.id} initialSort={{ key: 'submitted', dir: 'asc' }} caption="Requests awaiting your decision" rowLabel="requests" />}
          </>
        )}
      {active && <ApprovalDialog mode={active.mode} request={active.item} onClose={() => setActive(null)} onDone={decided} />}
    </>
  );
}
