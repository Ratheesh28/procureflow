import { useState } from 'react';
import { TrendingDown, TrendingUp } from 'lucide-react';
import { getBudgetHistory, listBudgets } from '../api/budgets.js';
import { useAsync } from '../hooks/useAsync.js';
import PageHeader from '../components/ui/PageHeader.jsx';
import DataTable from '../components/ui/DataTable.jsx';
import { EmptyState, ErrorState, PageSkeleton } from '../components/ui/Feedback.jsx';
import { formatDateTime } from '../utils/format.js';
import { formatInr, toMinor } from '../utils/money.js';

const columns = [
  { key: 'when', header: 'When', sortValue: (r) => new Date(r.adjustedAt).getTime(), render: (r) => formatDateTime(r.adjustedAt) },
  { key: 'previous', header: 'Previous', align: 'right', sortValue: (r) => toMinor(r.previousAllocatedAmount), render: (r) => <span className="money">{formatInr(r.previousAllocatedAmount)}</span> },
  { key: 'next', header: 'New', align: 'right', sortValue: (r) => toMinor(r.newAllocatedAmount), render: (r) => <span className="money">{formatInr(r.newAllocatedAmount)}</span> },
  {
    key: 'difference', header: 'Difference', align: 'right',
    sortValue: (r) => toMinor(r.newAllocatedAmount) - toMinor(r.previousAllocatedAmount),
    render: (r) => {
      const diff = toMinor(r.newAllocatedAmount) - toMinor(r.previousAllocatedAmount);
      const Icon = diff < 0n ? TrendingDown : TrendingUp;
      return <span className={`delta ${diff < 0n ? 'down' : 'up'}`}><Icon size={14} aria-hidden="true" />{diff > 0n ? '+' : ''}{formatInr(diff)}</span>;
    },
  },
  { key: 'user', header: 'Changed by', sortValue: (r) => r.actedBy.fullName.toLowerCase(), render: (r) => r.actedBy.fullName },
  { key: 'reason', header: 'Reason', render: (r) => <span className="reason-cell">{r.reason}</span> },
];

export default function BudgetHistoryPage() {
  const budgets = useAsync(listBudgets, 'history-budgets');
  const [selected, setSelected] = useState(null);
  const departmentId = selected ?? budgets.data?.[0]?.departmentId ?? null;
  const history = useAsync(
    (signal) => (departmentId ? getBudgetHistory(departmentId, signal) : Promise.resolve([])),
    `history-${departmentId}`,
  );

  return (
    <>
      <PageHeader title="Budget adjustment history" subtitle="Every change to a department's allocation, newest first." />
      {budgets.error ? <ErrorState error={budgets.error} onRetry={budgets.reload} />
        : !budgets.data ? <PageSkeleton rows={3} />
        : budgets.data.length === 0 ? <EmptyState title="No budgets" message="There are no department budgets yet." />
        : (
          <>
            <div className="toolbar">
              <label className="select-field">
                <span>Department</span>
                <select value={departmentId ?? ''} onChange={(e) => setSelected(Number(e.target.value))}>
                  {budgets.data.map((b) => <option key={b.departmentId} value={b.departmentId}>{b.departmentName}</option>)}
                </select>
              </label>
            </div>
            {history.error ? <ErrorState error={history.error} onRetry={history.reload} />
              : history.loading || !history.data ? <PageSkeleton rows={3} />
              : history.data.length === 0 ? <EmptyState title="No adjustments yet" message="Changes to this department's allocation will be listed here." />
              : <DataTable key={departmentId} columns={columns} rows={history.data} rowKey={(r) => r.id} initialSort={{ key: 'when', dir: 'desc' }} caption="Budget adjustments" rowLabel="adjustments" pageSize={10} />}
          </>
        )}
    </>
  );
}
