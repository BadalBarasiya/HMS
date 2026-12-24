// Pure rules for what the membership UI SHOWS. They only decide which controls are rendered. The backend
// re-checks every request, so none of this is authorization: a wrong answer here can at worst show a button
// that the server then refuses.

// The exact role values the backend uses.
export const ORGANIZATION_ROLES = Object.freeze(['ORGANIZATION_OWNER', 'ORGANIZATION_ADMIN', 'ORGANIZATION_MEMBER'])

// The signed-in user's role in this organization, read from THEIR OWN ACTIVE membership in the loaded list.
// Returns null when the list or the user is not available yet, or when no active membership matches.
export function findOwnRole(members, userId) {
  if (!userId || !Array.isArray(members)) return null
  const own = members.find(member => member?.userId === userId && member.status === 'ACTIVE')
  return ORGANIZATION_ROLES.includes(own?.role) ? own.role : null
}

// Roles the user may offer when inviting: owners any role, admins only plain members, everyone else none.
export function invitableRoles(role) {
  if (role === 'ORGANIZATION_OWNER') return [...ORGANIZATION_ROLES]
  if (role === 'ORGANIZATION_ADMIN') return ['ORGANIZATION_MEMBER']
  return []
}

// Owners and admins manage invitations: they see the invitation list and the invite, resend and cancel actions.
export function canManageInvitations(role) {
  return role === 'ORGANIZATION_OWNER' || role === 'ORGANIZATION_ADMIN'
}

// Resend and cancel make sense only for an invitation that is still waiting for an answer. The backend reports
// the EFFECTIVE status, so a pending invitation that has passed its expiry already arrives as EXPIRED.
export function isPendingInvitation(invitation) {
  return invitation?.status === 'PENDING'
}
