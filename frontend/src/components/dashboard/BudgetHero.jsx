import ProgressBar from '../ui/ProgressBar.jsx';
import { formatInr, percentOf, sumMinor } from '../../utils/money.js';

/** Organisation-wide position, summed from the budgets the server returned. */
export default function BudgetHero({ budgets }) {
  const allocated = sumMinor(budgets.map((b) => b.allocatedAmount));
  const committed = sumMinor(budgets.map((b) => b.committedAmount));
  const used = percentOf(committed, allocated);
  return (
    <section className="hero" aria-label="Organisation budget position">
      <div className="stat-card hero-main">
        <p className="stat-label">Total available</p>
        <p className="stat-value">{formatInr(allocated - committed)}</p>
        <p className="stat-hint">Across {budgets.length} department {budgets.length === 1 ? 'budget' : 'budgets'}</p>
      </div>
      <div className="hero-split">
        <div className="stat-card">
          <p className="stat-label"><span className="key key-committed" aria-hidden="true" />Total committed</p>
          <p className="stat-value">{formatInr(committed)}</p>
        </div>
        <div className="stat-card">
          <p className="stat-label"><span className="key key-allocated" aria-hidden="true" />Total allocated</p>
          <p className="stat-value">{formatInr(allocated)}</p>
        </div>
      </div>
      <div className="hero-meter">
        <ProgressBar percent={used} label="Organisation budget used" />
        {allocated === 0n ? <p>No allocation yet</p> : <p><strong>{used.toFixed(1)}%</strong> of allocation committed</p>}
      </div>
    </section>
  );
}
