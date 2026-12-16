import { STATUS_META } from '../../utils/status.js';

export default function StatusBadge({ status }) {
  const meta = STATUS_META[status] ?? { label: status, tone: 'slate' };
  return (
    <span className={`badge badge-${meta.tone}`}>
      <span className="badge-dot" aria-hidden="true" />
      {meta.label}
    </span>
  );
}
