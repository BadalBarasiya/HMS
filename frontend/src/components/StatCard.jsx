export default function StatCard({ label, value, icon: Icon, tone }) {
  return <article className="stat-card">
    <span className={'stat-icon ' + tone}><Icon size={21} strokeWidth={1.9} /></span>
    <div className="stat-value">{value ?? '—'}</div>
    <div className="stat-label">{label}</div>
  </article>
}
