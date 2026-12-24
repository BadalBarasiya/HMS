import { useState } from 'react'
import { UserPlus } from 'lucide-react'
import MemberTable from './MemberTable'
import InvitationTable from './InvitationTable'
import './MembershipUi.css'

// Presentation only. The parent supplies data, callbacks and loading/error states.
// - loading/error describe the members; invitationsLoading/invitationsError describe the invitations (they fall
//   back to loading/error when not given).
// - canViewInvitations=false hides the Invitations tab (plain members cannot list invitations).
// - A callback that is not supplied (onInvite, onResend, onCancel) means that action is not shown at all.
export default function OrganizationMembersPanel({
  members = [], invitations = [], loading = false, error = '',
  invitationsLoading, invitationsError, canViewInvitations = true, actionsDisabled = false,
  onInvite, onResend, onCancel, notice, initialTab = 'members',
}) {
  const [tab, setTab] = useState(initialTab)
  const activeTab = canViewInvitations ? tab : 'members'
  const listLoading = activeTab === 'members' ? loading : (invitationsLoading ?? loading)
  const listError = activeTab === 'members' ? error : (invitationsError ?? error)
  const noticeClass = notice?.tone === 'warning' || notice?.tone === 'error' ? notice.tone : 'success'
  return <section className="panel membership-panel">
    <div className="panel-heading"><div><h2>Members and invitations</h2>
      <p>{canViewInvitations ? 'Organization membership and invitation history' : 'People in this organization'}</p></div>
      {onInvite && <button type="button" className="member-primary" onClick={onInvite}><UserPlus size={17} /> Invite member</button>}
    </div>
    <div className="membership-tabs" aria-label="Membership views">
      <button type="button" aria-pressed={activeTab === 'members'} onClick={() => setTab('members')}>Members</button>
      {canViewInvitations && <button type="button" aria-pressed={activeTab === 'invitations'} onClick={() => setTab('invitations')}>Invitations</button>}
    </div>
    {notice?.message && <p className={'membership-notice ' + noticeClass}
      role={noticeClass === 'error' ? 'alert' : 'status'}>{notice.message}</p>}
    {listLoading ? <p className="membership-message" role="status">Loading…</p>
      : listError ? <p className="membership-message member-dialog-error" role="alert">{listError}</p>
        : activeTab === 'members' ? <MemberTable members={members} />
          : <InvitationTable invitations={invitations} onResend={onResend} onCancel={onCancel} actionsDisabled={actionsDisabled} />}
  </section>
}
