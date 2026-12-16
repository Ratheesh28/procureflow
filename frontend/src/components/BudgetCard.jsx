import { percentOf, formatInr, toMinor } from '../utils/money.js';
import ProgressBar from './ui/ProgressBar.jsx';

/** One department's budget: allocated, committed, available and utilisation. */
export default function BudgetCard({ budget, action }) {
  const used = percentOf(budget.committedAmount, budget.allocatedAmount);
  const none = toMinor(budget.allocatedAmount) === 0n;
  return (
    <article className="card budget-card">
      <header className="budget-head">
        <h3>{budget.departmentName}</h3>
        {action}
      </header>
      <p className="budget-available">{formatInr(budget.availableAmount)}</p>
      <p className="muted">available of {formatInr(budget.allocatedAmount)}</p>
      <ProgressBar percent={used} label={`${budget.departmentName} budget used`} />
      <dl className="budget-figures">
        <div><dt>Committed</dt><dd>{formatInr(budget.committedAmount)}</dd></div>
        <div><dt>Utilisation</dt><dd>{none ? 'No allocation' : `${used.toFixed(1)}%`}</dd></div>
      </dl>
    </article>
  );
}
