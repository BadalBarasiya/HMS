import DataTable from '../DataTable'
import InvitationStatusBadge from './InvitationStatusBadge'
import { formatDate, formatRole } from './formatters'
import { isPendingInvitation } from './membershipAccess'
import './MembershipUi.css'

// Resend and cancel appear only on invitations that are still PENDING, and only when the parent supplies the
// callbacks (the parent supplies them only to owners and admins). `actionsDisabled` blocks them while a request runs.
export default function InvitationTable({ invitations = [], onResend, onCancel, actionsDisabled = false }) {
  const columns = [
    { key: 'invitedEmail', label: 'Email', render: row => row.invitedEmail || '—' },
    { key: 'role', label: 'Role', render: row => formatRole(row.role) },
    { key: 'status', label: 'Status', render: row => <InvitationStatusBadge status={row.status} /> },
    { key: 'expiresAt', label: 'Expires', render: row => formatDate(row.expiresAt) },
  ]
  if (onResend || onCancel) {
    columns.push({ key: 'actions', label: 'Actions', render: row => !isPendingInvitation(row) ? '—' : <div className="invitation-actions">
      {onResend && <button type="button" disabled={actionsDisabled} aria-label={'Resend invitation' + (row.invitedEmail ? ' for ' + row.invitedEmail : '')} onClick={() => onResend(row)}>Resend</button>}
      {onCancel && <button type="button" disabled={actionsDisabled} aria-label={'Cancel invitation' + (row.invitedEmail ? ' for ' + row.invitedEmail : '')} onClick={() => onCancel(row)}>Cancel</button>}
    </div> })
  }
  return <DataTable columns={columns} rows={Array.isArray(invitations) ? invitations : []} rowKey="id" emptyText="No invitations to display." />
}
