import { request } from '../api'

// API layer for organization memberships and invitations. Every function is a thin wrapper around the shared
// request() helper, so the Authorization header, 401 handling and ApiError (message, status, code, retryAfter)
// all come from api.js: nothing about authentication is repeated here, and errors are not caught or rewrapped.
//
// Request rules, taken from the backend controllers:
// - The organization comes ONLY from the URL and the acting user ONLY from the token. No organization id,
//   actor id or role-of-the-viewer is ever sent in a body.
// - The only body in this module is the one for creating an invitation: { email, role }.
// - Responses to these endpoints are never cached by the server (Cache-Control: no-store).
//
// Response shapes (JSON):
//   Membership         { id, userId, organizationId, name, email|null, role, status, createdAt, updatedAt }
//                      email is null unless the viewer is an organization owner or admin.
//   Invitation         { id, organizationId, organizationName, invitedUserId, invitedEmail, role,
//                        status, invitedBy: {id, name}|null, createdAt, lastSentAt, sendCount, expiresAt,
//                        closedAt|null, cancelledBy: {id, name}|null, cancelledBySystem }
//                      status is the EFFECTIVE status: PENDING, ACCEPTED, DECLINED, CANCELLED or EXPIRED.
//   InvitationOutcome  { invitation: Invitation, notificationSent: boolean }  (create and resend)
//   ReceivedInvitation { id, organizationId, organizationName, role, invitedByName, createdAt, expiresAt }
//
// Errors worth knowing (all reject with ApiError): 403 EMAIL_NOT_VERIFIED, 404 (not a member, or not found),
// 409 INVITATION_ALREADY_PENDING / ALREADY_MEMBER / INVITATION_LIMIT_REACHED / INVITATION_NOT_PENDING,
// 410 INVITATION_EXPIRED, 429 RATE_LIMITED (with retryAfter seconds).

export const INVITATION_STATUSES = Object.freeze(['PENDING', 'ACCEPTED', 'DECLINED', 'CANCELLED', 'EXPIRED'])

// Ids go into the URL path. Refuse an empty or non-string id (for example `undefined` while a page is still
// loading) instead of requesting /api/organizations/undefined/..., and encode whatever is left.
function segment(value, label) {
  if (typeof value !== 'string' || !value.trim()) {
    throw new TypeError(`${label} is required`)
  }
  return encodeURIComponent(value.trim())
}

function organizationPath(organizationId) {
  return `/api/organizations/${segment(organizationId, 'organizationId')}`
}

function invitationPath(organizationId, invitationId) {
  return `${organizationPath(organizationId)}/invitations/${segment(invitationId, 'invitationId')}`
}

// GET /api/organizations/{organizationId}/memberships -> Membership[] (any active member may call it)
export function listMemberships(organizationId) {
  return request(`${organizationPath(organizationId)}/memberships`)
}

// GET /api/organizations/{organizationId}/invitations[?status=PENDING] -> Invitation[] (owners and admins)
// `status` is optional and filters by effective status.
export function listInvitations(organizationId, { status } = {}) {
  let query = ''
  if (status !== undefined && status !== null && status !== '') {
    if (!INVITATION_STATUSES.includes(status)) throw new TypeError(`Unknown invitation status: ${String(status)}`)
    query = `?status=${encodeURIComponent(status)}`
  }
  return request(`${organizationPath(organizationId)}/invitations${query}`)
}

// GET /api/organizations/{organizationId}/invitations/{invitationId} -> Invitation
export function getInvitation(organizationId, invitationId) {
  return request(invitationPath(organizationId, invitationId))
}

// POST /api/organizations/{organizationId}/invitations  body { email, role } -> 201 InvitationOutcome
// `role` is an organization role such as ORGANIZATION_MEMBER. Nothing else is sent.
export function createInvitation(organizationId, { email, role }) {
  return request(`${organizationPath(organizationId)}/invitations`, {
    method: 'POST',
    body: { email: typeof email === 'string' ? email.trim() : email, role },
  })
}

// POST /api/organizations/{organizationId}/invitations/{invitationId}/resend (no body) -> InvitationOutcome
export function resendInvitation(organizationId, invitationId) {
  return request(`${invitationPath(organizationId, invitationId)}/resend`, { method: 'POST' })
}

// POST /api/organizations/{organizationId}/invitations/{invitationId}/cancel (no body) -> Invitation
export function cancelInvitation(organizationId, invitationId) {
  return request(`${invitationPath(organizationId, invitationId)}/cancel`, { method: 'POST' })
}

// GET /api/invitations -> ReceivedInvitation[] : the signed-in user's own invitations that can still be
// accepted. It takes no user id, so it cannot be pointed at another user.
export function listReceivedInvitations() {
  return request('/api/invitations')
}
