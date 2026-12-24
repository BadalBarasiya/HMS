import DataTable from '../DataTable'
import StatusBadge from '../StatusBadge'
import { formatRole, formatStatus } from './formatters'
import './MembershipUi.css'

const columns = [
  { key: 'name', label: 'Member', render: row => <div className="member-identity">
    <strong>{row.name || '—'}</strong>
    {typeof row.email === 'string' && row.email.trim()
      ? <small>{row.email}</small>
      : <small className="member-email-hidden" title="Only organization owners and admins can see email addresses.">Email hidden</small>}
  </div> },
  { key: 'role', label: 'Role', render: row => formatRole(row.role) },
  { key: 'status', label: 'Status', render: row => <StatusBadge status={formatStatus(row.status)} /> },
]

export default function MemberTable({ members = [] }) {
  return <DataTable columns={columns} rows={Array.isArray(members) ? members : []} rowKey="id" emptyText="No members to display." />
}
