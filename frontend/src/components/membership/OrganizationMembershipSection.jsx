import { useRef, useState } from 'react'
import { useSelector } from 'react-redux'
import { selectCurrentUser } from '../../store/authSlice'
import { cancelInvitation, createInvitation, listInvitations, listMemberships, resendInvitation } from '../../membership/membershipApi'
import MembershipWorkspace from './MembershipWorkspace'
import useOrganizationList from './useOrganizationList'
import { canManageInvitations, findOwnRole } from './membershipAccess'
import { cancelNotice, deliveryNotice, describeApiError, failureNotice, shouldRefreshAfterFailure } from './membershipMessages'

// Loads and manages memberships and invitations for the organization it is given. The parent renders it with
// key={organizationId}, so switching organizations starts from a clean slate: no data, notice, dialog or
// in-flight result of the previous organization can reach the new one.
export default function OrganizationMembershipSection({ organizationId }) {
  const currentUser = useSelector(selectCurrentUser)
  const members = useOrganizationList(organizationId, listMemberships)
  // Invitations are listed only for owners and admins (the server refuses everyone else), so a plain member
  // never makes that request. Role detection waits for the member list.
  const canManage = canManageInvitations(findOwnRole(members.data, currentUser?.id))
  const invitations = useOrganizationList(organizationId, listInvitations, canManage)

  const [inviteOpen, setInviteOpen] = useState(false)
  const [inviteBusy, setInviteBusy] = useState(false)
  const [inviteError, setInviteError] = useState('')
  const [notice, setNotice] = useState(null)
  const [actionBusy, setActionBusy] = useState(false)
  const running = useRef(false) // one write at a time: blocks double clicks before React re-renders

  async function submitInvite({ email, role }) {
    if (running.current) return
    running.current = true
    setInviteBusy(true)
    setInviteError('')
    try {
      const outcome = await createInvitation(organizationId, { email, role })
      // Saved. A failed email (notificationSent false) is a warning, not a failed creation.
      setNotice(deliveryNotice('created', outcome, email))
      setInviteOpen(false)
      invitations.reload()
    } catch (error) {
      setInviteError(describeApiError(error)) // the dialog stays open with what the user typed
    } finally {
      running.current = false
      setInviteBusy(false)
    }
  }

  async function runInvitationAction(call, onSuccess) {
    if (running.current) return
    running.current = true
    setActionBusy(true)
    setNotice(null)
    try {
      setNotice(onSuccess(await call()))
      invitations.reload()
    } catch (error) {
      setNotice(failureNotice(error))
      if (shouldRefreshAfterFailure(error)) invitations.reload()
    } finally {
      running.current = false
      setActionBusy(false)
    }
  }

  const resend = invitation => runInvitationAction(
    () => resendInvitation(organizationId, invitation.id),
    outcome => deliveryNotice('resent', outcome, invitation.invitedEmail))
  const cancel = invitation => runInvitationAction(
    () => cancelInvitation(organizationId, invitation.id),
    cancelled => cancelNotice(cancelled, invitation.invitedEmail))

  return <MembershipWorkspace
    currentUserId={currentUser?.id}
    members={members.data} membersLoading={members.loading} membersError={members.error ? describeApiError(members.error) : ''}
    invitations={invitations.data} invitationsLoading={invitations.loading}
    invitationsError={invitations.error ? describeApiError(invitations.error) : ''}
    notice={notice} inviteOpen={inviteOpen} inviteBusy={inviteBusy} inviteError={inviteError} actionBusy={actionBusy}
    onOpenInvite={() => { setInviteError(''); setNotice(null); setInviteOpen(true) }}
    onCloseInvite={() => { if (!inviteBusy) setInviteOpen(false) }}
    onSubmitInvite={submitInvite} onResend={resend} onCancel={cancel} />
}
