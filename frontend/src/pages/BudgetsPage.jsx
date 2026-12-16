import { useState } from 'react';
import { Link } from 'react-router-dom';
import { History, SlidersHorizontal } from 'lucide-react';
import { listBudgets } from '../api/budgets.js';
import { useAsync } from '../hooks/useAsync.js';
import { useAuth } from '../context/AuthContext.jsx';
import { useToast } from '../context/ToastContext.jsx';
import PageHeader from '../components/ui/PageHeader.jsx';
import Button from '../components/ui/Button.jsx';
import { EmptyState, ErrorState, PageSkeleton } from '../components/ui/Feedback.jsx';
import BudgetCard from '../components/BudgetCard.jsx';
import AllocationDialog from '../components/AllocationDialog.jsx';
import { DepartmentBars } from '../components/charts/BudgetCharts.jsx';
import BudgetHero from '../components/dashboard/BudgetHero.jsx';
import { formatInr } from '../utils/money.js';

export default function BudgetsPage() {
  const { user } = useAuth();
  const toast = useToast();
  const finance = user.role === 'FINANCE';
  const { data, error, loading, reload } = useAsync(listBudgets, `budgets-${user.id}`);
  const [adjusting, setAdjusting] = useState(null);

  function saved(budget) {
    setAdjusting(null);
    toast.success(`${budget.departmentName} allocation is now ${formatInr(budget.allocatedAmount)}.`);
    reload();
  }

  return (
    <>
      <PageHeader
        title={finance ? 'Department budgets' : 'Department budget'}
        subtitle={finance ? 'Allocated, committed and available funds in every department.' : `Funds for the ${user.department?.name} department. Pending requests reserve nothing; budget is committed on final approval.`}
        actions={finance && <Link className="btn btn-secondary btn-md" to="/budget-history"><History size={16} aria-hidden="true" /> Adjustment history</Link>}
      />
      {error ? <ErrorState error={error} onRetry={reload} />
        : loading && !data ? <PageSkeleton rows={2} />
        : data.length === 0 ? <EmptyState title="No budget set up" message="Your department does not have a budget yet. Budgets are created by an administrator." />
        : (
          <>
            {finance && data.length > 1 && <BudgetHero budgets={data} />}
            <div className={`grid-budgets${data.length === 1 ? ' single' : ''}`}>
              {data.map((budget) => (
                <BudgetCard
                  key={budget.departmentId}
                  budget={budget}
                  action={finance && <Button size="sm" variant="secondary" icon={SlidersHorizontal} onClick={() => setAdjusting(budget)} aria-label={`Adjust ${budget.departmentName} allocation`}>Adjust</Button>}
                />
              ))}
            </div>
            {finance && data.length > 1 && (
              <section className="card">
                <header className="card-head"><h2>Comparison</h2><span className="muted">Committed and available, by department</span></header>
                <DepartmentBars budgets={data} />
              </section>
            )}
          </>
        )}
      {adjusting && <AllocationDialog budget={adjusting} onClose={() => setAdjusting(null)} onSaved={saved} />}
    </>
  );
}
