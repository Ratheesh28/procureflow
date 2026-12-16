import ProgressBar from '../ui/ProgressBar.jsx';
import { formatInr, percentOf, toMinor } from '../../utils/money.js';

/** How much of each department's allocation is committed. */
export default function DepartmentUtilisation({ budgets }) {
  return (
    <ul className="util-list">
      {budgets.map((b) => {
        const used = percentOf(b.committedAmount, b.allocatedAmount);
        return (
          <li key={b.departmentId}>
            <p><strong>{b.departmentName}</strong><span>{toMinor(b.allocatedAmount) === 0n ? 'No allocation' : `${used.toFixed(1)}% used`}</span></p>
            <ProgressBar percent={used} label={`${b.departmentName} allocation committed`} />
            <p className="util-foot">{formatInr(b.availableAmount)} available</p>
          </li>
        );
      })}
    </ul>
  );
}
