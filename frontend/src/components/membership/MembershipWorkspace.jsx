import OrganizationMembersPanel from './OrganizationMembersPanel'
import InviteMemberDialog from './InviteMemberDialog'
import { canManageInvitations, findOwnRole, invitableRoles } from './membershipAccess'

// The membership view for ONE organization, driven entirely by props (no requests, no store), so it can be
// rendered and tested for any combination of role and state.
//
// The viewer's role comes from their own ACTIVE membership in `members`. It only decides which controls are
// shown: owners and admins get the invitation list and the invite, resend and cancel actions (admins may invite
// plain members only); everyone else gets a read-only member list. The backend still checks every request.
export default function MembershipWorkspace({
  currentUserId, members = [], membersLoading = false, membersError = '',
  invitations = [], invitationsLoading = false, invitationsError = '',
  notice = null, inviteOpen = false, inviteBusy = false, inviteError = '', actionBusy = false,
  onOpenInvite, onCloseInvite, onSubmitInvite, onResend, onCancel, initialTab,
}) {
  const role = findOwnRole(members, currentUserId)
  const canManage = canManageInvitations(role)
  return <>
    <OrganizationMembersPanel
      members={members} loading={membersLoading} error={membersError}
      invitations={canManage ? invitations : []}
      invitationsLoading={invitationsLoading} invitationsError={invitationsError}
      canViewInvitations={canManage} actionsDisabled={actionBusy} notice={notice} initialTab={initialTab}
      onInvite={canManage ? onOpenInvite : undefined}
      onResend={canManage ? onResend : undefined}
      onCancel={canManage ? onCancel : undefined} />
    {canManage && inviteOpen && <InviteMemberDialog roles={invitableRoles(role)} busy={inviteBusy}
      error={inviteError} onClose={onCloseInvite} onSubmit={onSubmitInvite} />}
  </>
}
