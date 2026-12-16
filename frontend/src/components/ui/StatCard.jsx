export default function StatCard({ icon: Icon, label, value, hint, tone = 'teal' }) {
  return (
    <div className="stat-card">
      <span className={`stat-icon tone-${tone}`}>{Icon && <Icon size={20} aria-hidden="true" />}</span>
      <div>
        <p className="stat-label">{label}</p>
        <p className="stat-value">{value}</p>
        {hint && <p className="stat-hint">{hint}</p>}
      </div>
    </div>
  );
}
