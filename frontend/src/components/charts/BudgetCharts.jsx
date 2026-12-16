import { Bar, BarChart, CartesianGrid, Legend, ResponsiveContainer, Tooltip, XAxis, YAxis } from 'recharts';
import { formatInr, formatInrCompact, percentOf, toMinor } from '../../utils/money.js';

const TEAL = '#0D9488';
const INDIGO = '#6366F1';

/** Exact server figures for the hovered department (the chart itself uses rounded numbers). */
function BudgetTooltip({ active, payload }) {
  const budget = active && payload?.[0]?.payload.budget;
  if (!budget) return null;
  return (
    <div className="chart-tip">
      <strong>{budget.departmentName}</strong>
      <dl>
        <div><dt><span className="key key-committed" />Committed</dt><dd>{formatInr(budget.committedAmount)}</dd></div>
        <div><dt><span className="key key-available" />Available</dt><dd>{formatInr(budget.availableAmount)}</dd></div>
        <div><dt><span className="key key-allocated" />Allocated</dt><dd>{formatInr(budget.allocatedAmount)}</dd></div>
        <div><dt>Utilisation</dt><dd>{percentOf(budget.committedAmount, budget.allocatedAmount).toFixed(1)}%</dd></div>
      </dl>
    </div>
  );
}

/** Horizontal bars per department: committed and still available (stacked, so the bar is the allocation). */
export function DepartmentBars({ budgets }) {
  const data = budgets.map((b) => ({
    name: b.departmentName,
    budget: b,
    Committed: Number(toMinor(b.committedAmount)) / 100,
    Available: Number(toMinor(b.availableAmount)) / 100,
  }));
  return (
    <div>
      <div aria-hidden="true">
        <ResponsiveContainer width="100%" height={Math.max(190, data.length * 70 + 60)}>
          <BarChart data={data} layout="vertical" margin={{ left: 8, right: 16, top: 4, bottom: 4 }}>
            <CartesianGrid horizontal={false} stroke="#E2E8F0" />
            <XAxis type="number" tickFormatter={formatInrCompact} stroke="#94A3B8" fontSize={12} />
            <YAxis type="category" dataKey="name" width={86} stroke="#475569" fontSize={13} />
            <Tooltip content={<BudgetTooltip />} cursor={{ fill: 'rgba(99,102,241,.06)' }} />
            <Legend iconType="circle" iconSize={9} itemSorter={null} formatter={(name) => <span className="legend-text">{name}</span>} />
            <Bar dataKey="Committed" stackId="a" fill={INDIGO} animationDuration={700} barSize={26} radius={[5, 0, 0, 5]} />
            <Bar dataKey="Available" stackId="a" fill={TEAL} animationDuration={700} barSize={26} radius={[0, 5, 5, 0]} />
          </BarChart>
        </ResponsiveContainer>
      </div>
      <table className="sr-only">
        <caption>Budget by department</caption>
        <thead><tr><th>Department</th><th>Committed</th><th>Available</th></tr></thead>
        <tbody>
          {budgets.map((b) => (
            <tr key={b.departmentId}><td>{b.departmentName}</td><td>{formatInr(b.committedAmount)}</td><td>{formatInr(b.availableAmount)}</td></tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}
