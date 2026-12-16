import { Link } from 'react-router-dom';
import { ArrowRight, CheckCircle2, ClipboardCheck, FilePlus2, FileText, Hourglass, PencilLine } from 'lucide-react';
import { useAuth } from '../context/AuthContext.jsx';
import { useAsync } from '../hooks/useAsync.js';
import { listMyRequests } from '../api/requests.js';
import { listPending } from '../api/approvals.js';
import { listBudgets } from '../api/budgets.js';
import PageHeader from '../components/ui/PageHeader.jsx';
import StatCard from '../components/ui/StatCard.jsx';
import { EmptyState, ErrorState, PageSkeleton } from '../components/ui/Feedback.jsx';
import BudgetCard from '../components/BudgetCard.jsx';
import RecentRequests from '../components/RecentRequests.jsx';
import QueuePreview from '../components/QueuePreview.jsx';
import StatusDonut from '../components/charts/StatusDonut.jsx';
import { DepartmentBars } from '../components/charts/BudgetCharts.jsx';
import BudgetHero from '../components/dashboard/BudgetHero.jsx';
import DepartmentUtilisation from '../components/dashboard/DepartmentUtilisation.jsx';
import ApprovalSpotlight from '../components/dashboard/ApprovalSpotlight.jsx';
import { formatInr, sumMinor } from '../utils/money.js';
import { ROLE_LABELS } from '../utils/format.js';

function countByStatus(requests) {
  return requests.reduce((acc, r) => ({ ...acc, [r.status]: (acc[r.status] ?? 0) + 1 }), {});
}

/** Loads exactly what this role's overview needs. Every figure comes from an authorised endpoint. */
function loadOverview(role) {
  return async (signal) => {
    const [requests, budgets, pending] = await Promise.all([
      listMyRequests(signal),
      listBudgets(signal),
      role === 'EMPLOYEE' ? Promise.resolve([]) : listPending(signal),
    ]);
    return { requests, budgets, pending };
  };
}

function NewRequestButton() {
  return <Link className="btn btn-primary btn-md" to="/requests/new"><FilePlus2 size={16} aria-hidden="true" /> New request</Link>;
}

export default function DashboardPage() {
  const { user } = useAuth();
  const { data, error, loading, reload } = useAsync(loadOverview(user.role), `overview-${user.role}-${user.id}`);

  return (
    <>
      <PageHeader
        eyebrow={`${ROLE_LABELS[user.role]} workspace`}
        title={`Welcome back, ${user.fullName}`}
        subtitle={`${user.department?.name} department`}
        actions={<NewRequestButton />}
      />
      {error ? <ErrorState error={error} onRetry={reload} />
        : loading || !data ? <PageSkeleton rows={3} />
        : user.role === 'FINANCE' ? <FinanceOverview data={data} />
        : user.role === 'MANAGER' ? <ManagerOverview data={data} />
        : <EmployeeOverview data={data} />}
    </>
  );
}

function MyRequestsPanel({ requests }) {
  return (
    <section className="card">
      <header className="card-head"><h2>Recent requests</h2><Link to="/requests">View all</Link></header>
      {requests.length === 0
        ? <EmptyState title="No requests yet" message="Create your first purchase request to see it here." action={<NewRequestButton />} />
        : <RecentRequests requests={requests} />}
    </section>
  );
}

function EmployeeOverview({ data }) {
  const { requests, budgets } = data;
  const counts = countByStatus(requests);
  const pending = (counts.PENDING_MANAGER ?? 0) + (counts.PENDING_FINANCE ?? 0);
  const budget = budgets[0];
  return (
    <>
      <div className="grid-cards">
        <StatCard icon={FileText} label="My requests" value={requests.length} tone="teal" />
        <StatCard icon={PencilLine} label="Drafts" value={counts.DRAFT ?? 0} tone="slate" hint="Not yet submitted" />
        <StatCard icon={Hourglass} label="Pending" value={pending} tone="amber" hint={`${counts.PENDING_MANAGER ?? 0} with Manager, ${counts.PENDING_FINANCE ?? 0} with Finance`} />
        <StatCard icon={CheckCircle2} label="Approved" value={counts.APPROVED ?? 0} tone="green" hint={`${counts.REJECTED ?? 0} rejected`} />
      </div>
      <div className="grid-two">
        <MyRequestsPanel requests={requests} />
        <div className="stack">
          {budget ? <BudgetCard budget={budget} /> : <section className="card"><p className="muted">Your department has no budget set up yet.</p></section>}
          {requests.length > 0 && (
            <section className="card">
              <header className="card-head"><h2>Requests by status</h2></header>
              <StatusDonut counts={counts} />
            </section>
          )}
        </div>
      </div>
    </>
  );
}

function ManagerOverview({ data }) {
  const { requests, budgets, pending } = data;
  const budget = budgets[0];
  return (
    <>
      <ApprovalSpotlight count={pending.length} value={sumMinor(pending.map((p) => p.totalAmount))} oldestSubmittedAt={pending[0]?.submittedAt} />
      <div className="grid-two">
        <section className="card">
          <header className="card-head"><h2>Next to review</h2><Link to="/approvals">Open queue</Link></header>
          {pending.length === 0
            ? <EmptyState title="Nothing to approve" message="Requests from your department will appear here once they are submitted." />
            : <QueuePreview items={pending} limit={6} />}
        </section>
        <div className="stack">
          {budget && <BudgetCard budget={budget} />}
          <MyRequestsPanel requests={requests} />
        </div>
      </div>
    </>
  );
}

function FinanceOverview({ data }) {
  const { requests, budgets, pending } = data;
  const pendingValue = sumMinor(pending.map((p) => p.totalAmount));
  return (
    <>
      <div className="bento">
        <BudgetHero budgets={budgets} />
        <div className="bento-side">
          <StatCard icon={ClipboardCheck} label="Pending Finance approvals" value={pending.length} tone="indigo" />
          <StatCard icon={Hourglass} label="Value pending Finance" value={formatInr(pendingValue)} tone="amber" />
          <Link className="bento-link" to="/approvals">Review Finance queue <ArrowRight size={16} aria-hidden="true" /></Link>
        </div>
      </div>
      <div className="grid-two">
        <section className="card">
          <header className="card-head"><h2>Budget by department</h2><Link to="/budgets">Manage</Link></header>
          {budgets.length === 0 ? <EmptyState title="No budgets" message="No department budgets exist yet." /> : <DepartmentBars budgets={budgets} />}
        </section>
        <section className="card">
          <header className="card-head"><h2>Utilisation by department</h2></header>
          <DepartmentUtilisation budgets={budgets} />
        </section>
      </div>
      <div className="grid-two">
        <section className="card">
          <header className="card-head"><h2>Waiting for Finance</h2><Link to="/approvals">Open queue</Link></header>
          {pending.length === 0
            ? <EmptyState title="Nothing waiting for Finance" message="Requests above ₹10,000 appear here after Manager approval." />
            : <QueuePreview items={pending} />}
        </section>
        <MyRequestsPanel requests={requests} />
      </div>
    </>
  );
}
