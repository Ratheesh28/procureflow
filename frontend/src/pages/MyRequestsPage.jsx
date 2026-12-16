import { useMemo, useState } from 'react';
import { Link } from 'react-router-dom';
import { Eye, FilePlus2, PencilLine, Search } from 'lucide-react';
import { listMyRequests } from '../api/requests.js';
import { useAsync } from '../hooks/useAsync.js';
import PageHeader from '../components/ui/PageHeader.jsx';
import DataTable from '../components/ui/DataTable.jsx';
import StatusBadge from '../components/ui/StatusBadge.jsx';
import { EmptyState, ErrorState, PageSkeleton } from '../components/ui/Feedback.jsx';
import { formatDate } from '../utils/format.js';
import { formatInr, toMinor } from '../utils/money.js';
import { STATUS_META, STATUS_ORDER } from '../utils/status.js';

const columns = [
  {
    key: 'title', header: 'Request', sortValue: (r) => r.title.toLowerCase(),
    render: (r) => <Link to={`/requests/${r.id}`} className="cell-title"><strong>{r.title}</strong><span className="muted">#{r.id}</span></Link>,
  },
  { key: 'date', header: 'Created / submitted', sortValue: (r) => new Date(r.submittedAt ?? r.createdAt).getTime(), render: (r) => formatDate(r.submittedAt ?? r.createdAt) },
  { key: 'total', header: 'Total', align: 'right', sortValue: (r) => toMinor(r.totalAmount), render: (r) => <span className="money">{formatInr(r.totalAmount)}</span> },
  { key: 'status', header: 'Status', sortValue: (r) => STATUS_ORDER.indexOf(r.status), render: (r) => <StatusBadge status={r.status} /> },
  {
    key: 'actions', header: 'Actions', align: 'right',
    render: (r) => (
      <span className="row-actions">
        <Link className="btn btn-ghost btn-sm" to={`/requests/${r.id}`}><Eye size={15} aria-hidden="true" /> View</Link>
        {r.status === 'DRAFT' && <Link className="btn btn-secondary btn-sm" to={`/requests/${r.id}/edit`}><PencilLine size={15} aria-hidden="true" /> Edit</Link>}
      </span>
    ),
  },
];

export default function MyRequestsPage() {
  const { data, error, loading, reload } = useAsync(listMyRequests, 'my-requests');
  const [query, setQuery] = useState('');
  const [status, setStatus] = useState('ALL');

  const counts = useMemo(() => (data ?? []).reduce((acc, r) => ({ ...acc, [r.status]: (acc[r.status] ?? 0) + 1 }), {}), [data]);

  const rows = useMemo(() => {
    const q = query.trim().toLowerCase();
    return (data ?? []).filter((r) => (status === 'ALL' || r.status === status) && (!q || r.title.toLowerCase().includes(q) || String(r.id) === q.replace('#', '')));
  }, [data, query, status]);

  return (
    <>
      <PageHeader
        title="My requests"
        subtitle="Purchase requests you have created."
        actions={<Link className="btn btn-primary btn-md" to="/requests/new"><FilePlus2 size={16} aria-hidden="true" /> New request</Link>}
      />
      {error ? <ErrorState error={error} onRetry={reload} />
        : loading && !data ? <PageSkeleton rows={4} />
        : data.length === 0 ? <EmptyState title="No purchase requests yet" message="Start with a draft. You can save it and come back before submitting." action={<Link className="btn btn-primary btn-md" to="/requests/new">Create a request</Link>} />
        : (
          <>
            <div className="toolbar">
              <label className="search">
                <Search size={16} aria-hidden="true" />
                <span className="sr-only">Search requests by title or number</span>
                <input type="search" placeholder="Search by title or #number" value={query} onChange={(e) => setQuery(e.target.value)} />
              </label>
              <div className="chips" role="group" aria-label="Filter by status">
                {['ALL', ...STATUS_ORDER].map((s) => (
                  <button key={s} type="button" className={`chip${status === s ? ' active' : ''}`} aria-pressed={status === s} onClick={() => setStatus(s)}>
                    {s === 'ALL' ? 'All' : STATUS_META[s].label}
                    <span className="chip-count" aria-hidden="true">{s === 'ALL' ? data.length : counts[s] ?? 0}</span>
                  </button>
                ))}
              </div>
            </div>
            {rows.length === 0
              ? <EmptyState title="No matching requests" message="Try a different search or status filter." />
              : <DataTable key={`${status}-${query}`} columns={columns} rows={rows} rowKey={(r) => r.id} initialSort={{ key: 'date', dir: 'desc' }} caption="My purchase requests" rowLabel="requests" />}
          </>
        )}
    </>
  );
}
