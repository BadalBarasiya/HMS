export default function StatusBadge({ status }) {
  const tone = { 'Checked in': 'green', Confirmed: 'blue', Pending: 'amber', Active: 'green', Inactive: 'gray' }[status] || 'gray'
  return <span className={'status-badge ' + tone}><i />{status}</span>
}
