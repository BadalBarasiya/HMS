import { formatStatus } from './formatters'
import './MembershipUi.css'

const tones = {
  Pending: 'pending',
  Invited: 'pending',
  Accepted: 'accepted',
  Declined: 'muted',
  Cancelled: 'muted',
  Canceled: 'muted',
  Expired: 'muted',
}

export default function InvitationStatusBadge({ status }) {
  const label = formatStatus(status)
  const tone = tones[label] || 'muted'
  return <span className={'invitation-badge ' + tone}><i aria-hidden="true" />{label}</span>
}

