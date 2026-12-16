import { useState } from 'react';
import { Cell, Pie, PieChart, ResponsiveContainer, Tooltip } from 'recharts';
import { STATUS_META, STATUS_ORDER } from '../../utils/status.js';

const COLORS = { DRAFT: '#94A3B8', PENDING_MANAGER: '#D97706', PENDING_FINANCE: '#6366F1', APPROVED: '#16A34A', REJECTED: '#DC2626' };

/** Requests by status. `counts` is { STATUS: n }. Has a text equivalent for screen readers. */
export default function StatusDonut({ counts }) {
  const data = STATUS_ORDER.map((s) => ({ status: s, name: STATUS_META[s].label, value: counts[s] ?? 0 })).filter((d) => d.value > 0);
  const total = data.reduce((sum, d) => sum + d.value, 0);
  const [focus, setFocus] = useState(null); // status highlighted from the legend
  const dim = (status) => (focus && focus !== status ? 0.25 : 1);
  return (
    <div className="chart-wrap">
      <div className="chart-box" aria-hidden="true">
        <ResponsiveContainer width="100%" height={200}>
          <PieChart>
            <Pie data={data} dataKey="value" nameKey="name" innerRadius={58} outerRadius={84} paddingAngle={2} animationDuration={700} stroke="none">
              {data.map((d) => <Cell key={d.status} fill={COLORS[d.status]} fillOpacity={dim(d.status)} />)}
            </Pie>
            <Tooltip />
          </PieChart>
        </ResponsiveContainer>
        <div className="donut-center"><strong>{total}</strong><span>requests</span></div>
      </div>
      <ul className="legend">
        {data.map((d) => (
          <li key={d.status} onMouseEnter={() => setFocus(d.status)} onMouseLeave={() => setFocus(null)}><span className="legend-dot" style={{ background: COLORS[d.status] }} />{d.name}<strong>{d.value}</strong></li>
        ))}
      </ul>
    </div>
  );
}
