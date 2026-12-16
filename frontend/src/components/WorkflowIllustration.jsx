import { BadgeCheck, FileText, Landmark, UserCheck } from 'lucide-react';

// A drawing of the approval route, not live data. It is hidden from assistive technology; the same facts
// are stated in text next to it.
const NODES = [
  { x: 72, y: 104, icon: FileText, title: 'Employee', note: 'raises a request' },
  { x: 224, y: 64, icon: UserCheck, title: 'Manager', note: 'reviews it' },
  { x: 376, y: 104, icon: Landmark, title: 'Finance', note: 'above ₹10,000' },
  { x: 528, y: 64, icon: BadgeCheck, title: 'Budget', note: 'committed' },
];

const PATH = 'M72 104 C 140 104, 156 64, 224 64 S 308 104, 376 104 S 460 64, 528 64';

export default function WorkflowIllustration() {
  return (
    <figure className="flow-art">
      <svg viewBox="0 0 600 190" aria-hidden="true" focusable="false">
        <defs>
          <linearGradient id="flow-grad" x1="72" y1="0" x2="528" y2="0" gradientUnits="userSpaceOnUse">
            <stop offset="0" stopColor="#2dd4bf" />
            <stop offset="1" stopColor="#818cf8" />
          </linearGradient>
        </defs>
        <path d={PATH} className="flow-track" />
        <path d={PATH} className="flow-draw" stroke="url(#flow-grad)" pathLength="100" />
        <path d={PATH} className="flow-pulse" pathLength="100" />
        {NODES.map(({ x, y, icon: Icon, title, note }, index) => (
          <g key={title} className="flow-node" style={{ animationDelay: `${300 + index * 280}ms` }}>
            <circle cx={x} cy={y} r="31" className="flow-halo" />
            <circle cx={x} cy={y} r="23" className="flow-disc" />
            <Icon x={x - 11} y={y - 11} width={22} height={22} strokeWidth={1.8} className="flow-icon" />
            <text x={x} y={y + 52} className="flow-title">{title}</text>
            <text x={x} y={y + 68} className="flow-note">{note}</text>
          </g>
        ))}
      </svg>
      <figcaption>Illustration of the approval route</figcaption>
    </figure>
  );
}
