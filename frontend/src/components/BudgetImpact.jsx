import { useEffect, useState } from 'react';
import { listBudgets } from '../api/budgets.js';
import { formatInr, toMinor } from '../utils/money.js';

/**
 * What a final approval would do to the department's budget, from the budget the server reports now.
 * Informational only: it renders nothing if the budget cannot be read, and the server decides.
 */
export default function BudgetImpact({ departmentId, totalAmount }) {
  const [budget, setBudget] = useState(null);

  useEffect(() => {
    const controller = new AbortController();
    Promise.resolve()
      .then(() => listBudgets(controller.signal))
      .then((list) => setBudget(list?.find((b) => b.departmentId === departmentId) ?? null))
      .catch(() => {});
    return () => controller.abort();
  }, [departmentId]);

  if (!budget) return null;
  const after = toMinor(budget.availableAmount) - toMinor(totalAmount);
  return (
    <div className="impact">
      <p className="subhead">{budget.departmentName} budget</p>
      <dl className="summary-grid">
        <div><dt>Available now</dt><dd>{formatInr(budget.availableAmount)}</dd></div>
        <div><dt>Available after approval</dt><dd className={after < 0n ? 'neg' : ''}>{formatInr(after)}</dd></div>
      </dl>
      {after < 0n && <p className="impact-warning">This is more than the department has available, so the server will refuse the approval.</p>}
    </div>
  );
}
