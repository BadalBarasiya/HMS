import DataTable from '../DataTable'
import { formatDate, formatRole } from './formatters'
import './MembershipUi.css'

const columns = [
  { key: 'organizationName', label: 'Organization', render: row => row.organizationName || '—' },
  { key: 'role', label: 'Role', render: row => formatRole(row.role) },
  { key: 'invitedByName', label: 'Invited by', render: row => row.invitedByName || '—' },
  { key: 'expiresAt', label: 'Expires', render: row => formatDate(row.expiresAt) },
]

export default function ReceivedInvitationsTable({ invitations = [], loading = false, error = '' }) {
  if (loading) return <p className="membership-message" role="status">Loading invitations…</p>
  if (error) return <p className="membership-message member-dialog-error" role="alert">{error}</p>
  return <DataTable columns={columns} rows={Array.isArray(invitations) ? invitations : []}
    rowKey="id" emptyText="No received invitations to display." />
}
