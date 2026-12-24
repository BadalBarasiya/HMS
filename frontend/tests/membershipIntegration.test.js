import { after, before, test } from 'node:test'
import assert from 'node:assert/strict'
import { createElement } from 'react'
import { renderToStaticMarkup } from 'react-dom/server'
import { createServer } from 'vite'
import react from '@vitejs/plugin-react'
import { canManageInvitations, findOwnRole, invitableRoles, isPendingInvitation, ORGANIZATION_ROLES } from '../src/components/membership/membershipAccess.js'
import { cancelNotice, deliveryNotice, describeApiError, failureNotice, formatWait, shouldRefreshAfterFailure } from '../src/components/membership/membershipMessages.js'
import { currentResult, startLoad } from '../src/components/membership/organizationLoader.js'

let server
let Workspace
let MemberTable

before(async () => {
  server = await createServer({
    configFile: false,
    plugins: [react()],
    appType: 'custom',
    server: { middlewareMode: true, hmr: false, watch: null },
  })
  Workspace = (await server.ssrLoadModule('/src/components/membership/MembershipWorkspace.jsx')).default
  MemberTable = (await server.ssrLoadModule('/src/components/membership/MemberTable.jsx')).default
})

after(async () => { await server?.close() })

const render = (component, props) => renderToStaticMarkup(createElement(component, props))

const member = (userId, role, status = 'ACTIVE', extra = {}) => ({
  id: 'm-' + userId, userId, organizationId: 'org-1', name: 'Name ' + userId, email: userId + '@example.com', role, status, ...extra,
})
const invitation = (id, status) => ({ id, invitedEmail: id + '@example.com', role: 'ORGANIZATION_MEMBER', status, expiresAt: '2030-01-01T12:00:00Z' })
const INVITATIONS = [invitation('open', 'PENDING'), invitation('done', 'ACCEPTED'), invitation('gone', 'CANCELLED'), invitation('late', 'EXPIRED'), invitation('no', 'DECLINED')]

function props(role, extra = {}) {
  const members = [member('me', role), member('other', 'ORGANIZATION_OWNER'), member('off', 'ORGANIZATION_MEMBER', 'INACTIVE'),
    member('frozen', 'ORGANIZATION_MEMBER', 'SUSPENDED'), member('wait', 'ORGANIZATION_MEMBER', 'INVITED')]
  return { currentUserId: 'me', members, invitations: INVITATIONS, onOpenInvite() {}, onResend() {}, onCancel() {}, ...extra }
}

// ---- role detection ---------------------------------------------------------------------------------------

test('the role comes from the user\'s own ACTIVE membership, matched by userId', () => {
  const list = [member('a', 'ORGANIZATION_OWNER'), member('me', 'ORGANIZATION_ADMIN')]
  assert.equal(findOwnRole(list, 'me'), 'ORGANIZATION_ADMIN')
  assert.equal(findOwnRole(list, 'a'), 'ORGANIZATION_OWNER')
  assert.equal(findOwnRole(list, 'nobody'), null)
  assert.equal(findOwnRole(list, undefined), null)
  assert.equal(findOwnRole(null, 'me'), null)
  // An inactive, suspended or invited membership grants nothing, and an unknown role value is ignored.
  for (const status of ['INACTIVE', 'SUSPENDED', 'INVITED']) {
    assert.equal(findOwnRole([member('me', 'ORGANIZATION_OWNER', status)], 'me'), null)
  }
  assert.equal(findOwnRole([member('me', 'SUPERUSER')], 'me'), null)
})

test('invitable roles and management rights follow the approved rules and use the backend role values', () => {
  assert.deepEqual(ORGANIZATION_ROLES, ['ORGANIZATION_OWNER', 'ORGANIZATION_ADMIN', 'ORGANIZATION_MEMBER'])
  assert.deepEqual(invitableRoles('ORGANIZATION_OWNER'), ['ORGANIZATION_OWNER', 'ORGANIZATION_ADMIN', 'ORGANIZATION_MEMBER'])
  assert.deepEqual(invitableRoles('ORGANIZATION_ADMIN'), ['ORGANIZATION_MEMBER'])
  assert.deepEqual(invitableRoles('ORGANIZATION_MEMBER'), [])
  assert.deepEqual(invitableRoles(null), [])
  assert.equal(canManageInvitations('ORGANIZATION_OWNER'), true)
  assert.equal(canManageInvitations('ORGANIZATION_ADMIN'), true)
  assert.equal(canManageInvitations('ORGANIZATION_MEMBER'), false)
  assert.equal(canManageInvitations(null), false)
  assert.equal(isPendingInvitation({ status: 'PENDING' }), true)
  for (const status of ['ACCEPTED', 'DECLINED', 'CANCELLED', 'EXPIRED', undefined]) {
    assert.equal(isPendingInvitation({ status }), false)
  }
})

// ---- role-based UI ----------------------------------------------------------------------------------------

test('an owner can invite, sees invitations, and may offer every role', () => {
  const html = render(Workspace, props('ORGANIZATION_OWNER', { initialTab: 'invitations', inviteOpen: true }))
  assert.match(html, /Invite member/)
  assert.match(html, />Invitations</)
  assert.match(html, /Resend invitation for open@example.com/)
  assert.match(html, /Cancel invitation for open@example.com/)
  for (const role of ORGANIZATION_ROLES) assert.match(html, new RegExp('value="' + role + '"'))
  assert.doesNotMatch(html, /value="MEMBER"/)
})

test('an admin can invite plain members only', () => {
  const html = render(Workspace, props('ORGANIZATION_ADMIN', { initialTab: 'invitations', inviteOpen: true }))
  assert.match(html, /Invite member/)
  assert.match(html, /Resend invitation for open@example.com/)
  assert.match(html, /value="ORGANIZATION_MEMBER"/)
  assert.doesNotMatch(html, /value="ORGANIZATION_OWNER"/)
  assert.doesNotMatch(html, /value="ORGANIZATION_ADMIN"/)
})

test('a plain member is read-only: no invite, no invitations tab, no resend or cancel, no dialog', () => {
  const html = render(Workspace, props('ORGANIZATION_MEMBER', { initialTab: 'invitations', inviteOpen: true }))
  assert.doesNotMatch(html, /Invite member/)
  assert.doesNotMatch(html, />Invitations</)
  assert.doesNotMatch(html, /Resend|Cancel/)
  assert.doesNotMatch(html, /<dialog/)
  assert.doesNotMatch(html, /open@example.com/, 'invitation data must not be rendered for a member')
  assert.match(html, /Name other/, 'the member list is still shown')
})

test('before the role is known the view is read-only too', () => {
  for (const extra of [{ currentUserId: undefined }, { members: [] }, { membersLoading: true, members: [] }]) {
    const html = render(Workspace, props('ORGANIZATION_OWNER', { initialTab: 'invitations', inviteOpen: true, ...extra }))
    assert.doesNotMatch(html, /Invite member|Resend|<dialog/)
  }
})

test('resend and cancel appear only on PENDING invitations, and can be disabled while a request runs', () => {
  const html = render(Workspace, props('ORGANIZATION_OWNER', { initialTab: 'invitations' }))
  assert.equal(html.match(/Resend invitation for/g).length, 1)
  assert.equal(html.match(/Cancel invitation for/g).length, 1)
  assert.match(html, /Accepted/)
  assert.match(html, /Expired/)
  const busy = render(Workspace, props('ORGANIZATION_OWNER', { initialTab: 'invitations', actionBusy: true }))
  assert.match(busy, /<button type="button" disabled="" aria-label="Resend invitation for open@example.com"/)
})

test('every membership status is listed', () => {
  const html = render(Workspace, props('ORGANIZATION_OWNER'))
  for (const label of ['Active', 'Inactive', 'Suspended', 'Invited']) assert.match(html, new RegExp(label))
})

// ---- email placeholder ------------------------------------------------------------------------------------

test('a hidden email shows a placeholder and never the words null or undefined', () => {
  for (const email of [null, undefined, '', '   ']) {
    const html = render(MemberTable, { members: [{ id: 'x', name: 'Pat', email, role: 'ORGANIZATION_MEMBER', status: 'ACTIVE' }] })
    assert.match(html, /Email hidden/)
    assert.doesNotMatch(html, /null|undefined/)
  }
  const shown = render(MemberTable, { members: [{ id: 'x', name: 'Pat', email: 'pat@example.com', role: 'ORGANIZATION_MEMBER', status: 'ACTIVE' }] })
  assert.match(shown, /pat@example.com/)
  assert.doesNotMatch(shown, /Email hidden/)
})

// ---- loading, empty and error states ---------------------------------------------------------------------

test('members: loading, error and empty states', () => {
  assert.match(render(Workspace, props('ORGANIZATION_OWNER', { membersLoading: true })), /Loading…/)
  assert.match(render(Workspace, { currentUserId: 'me', members: [], membersError: 'Organization not found' }), /Organization not found/)
  assert.match(render(Workspace, { currentUserId: 'me', members: [] }), /No members to display/)
})

test('invitations: loading, error and empty states stay on the invitations tab', () => {
  const owner = { initialTab: 'invitations' }
  assert.match(render(Workspace, props('ORGANIZATION_OWNER', { ...owner, invitationsLoading: true })), /Loading…/)
  const failed = render(Workspace, props('ORGANIZATION_OWNER', { ...owner, invitationsError: 'Could not load invitations' }))
  assert.match(failed, /Could not load invitations/)
  assert.match(failed, /Members/, 'the tabs are still there')
  assert.match(render(Workspace, props('ORGANIZATION_OWNER', { ...owner, invitations: [] })), /No invitations to display/)
  // An invitations problem does not hide the members tab.
  assert.match(render(Workspace, props('ORGANIZATION_OWNER', { invitationsError: 'Could not load invitations' })), /Name other/)
})

// ---- notices and invitation outcomes ---------------------------------------------------------------------

test('a created invitation: delivered is a success, not delivered is a warning that says it was saved', () => {
  const sent = deliveryNotice('created', { invitation: { invitedEmail: 'a@example.com' }, notificationSent: true })
  assert.deepEqual(sent, { tone: 'success', message: 'Invitation sent to a@example.com.' })
  const unsent = deliveryNotice('created', { invitation: { invitedEmail: 'a@example.com' }, notificationSent: false })
  assert.equal(unsent.tone, 'warning')
  assert.match(unsent.message, /saved/)
  assert.match(unsent.message, /could not be delivered/)
  assert.notEqual(unsent.tone, 'error')
  assert.equal(deliveryNotice('created', { notificationSent: undefined }, 'b@example.com').tone, 'warning')
  assert.match(deliveryNotice('created', {}, undefined).message, /the invitee/)
})

test('a resent invitation and a cancelled one', () => {
  assert.equal(deliveryNotice('resent', { invitation: { invitedEmail: 'a@example.com' }, notificationSent: true }).message, 'Invitation resent to a@example.com.')
  const unsent = deliveryNotice('resent', { invitation: { invitedEmail: 'a@example.com' }, notificationSent: false })
  assert.equal(unsent.tone, 'warning')
  assert.match(unsent.message, /could not be delivered/)
  assert.deepEqual(cancelNotice({ invitedEmail: 'a@example.com' }), { tone: 'success', message: 'Invitation for a@example.com was cancelled.' })
})

test('errors become useful messages and keep what the backend said', () => {
  const rate = describeApiError({ status: 429, code: 'RATE_LIMITED', retryAfter: 120, message: 'backend text' })
  assert.match(rate, /too often/)
  assert.match(rate, /2 minutes/)
  assert.match(describeApiError({ status: 429, retryAfter: null }), /a little while/)
  assert.match(describeApiError({ status: 403, code: 'EMAIL_NOT_VERIFIED', message: 'x' }), /Verify your email/)
  assert.equal(describeApiError({ status: 403, code: null, message: 'You do not have permission to do that.' }), 'You do not have permission to do that.')
  assert.equal(describeApiError({ status: 409, code: 'INVITATION_ALREADY_PENDING', message: 'A pending invitation already exists.' }), 'A pending invitation already exists.')
  assert.equal(describeApiError(new Error('Cannot reach the server.')), 'Cannot reach the server.')
  assert.match(describeApiError(null), /Something went wrong/)
  assert.deepEqual(failureNotice({ status: 403, message: 'No.' }), { tone: 'error', message: 'No.' })
  assert.equal(formatWait(45), '45 seconds')
  assert.equal(formatWait(1), '1 second')
  assert.equal(formatWait(3600), '1 hour')
  assert.equal(shouldRefreshAfterFailure({ status: 409 }), true)
  assert.equal(shouldRefreshAfterFailure({ status: 429 }), false)
})

test('notices render with their tone', () => {
  const warning = render(Workspace, props('ORGANIZATION_OWNER', { notice: { tone: 'warning', message: 'Saved but not emailed' } }))
  assert.match(warning, /membership-notice warning/)
  const error = render(Workspace, props('ORGANIZATION_OWNER', { notice: { tone: 'error', message: 'Refused' } }))
  assert.match(error, /membership-notice error" role="alert"/)
})

test('a failed creation keeps the dialog open and shows the error and busy state', () => {
  const html = render(Workspace, props('ORGANIZATION_OWNER', { inviteOpen: true, inviteError: 'A pending invitation already exists.', inviteBusy: true }))
  assert.match(html, /A pending invitation already exists\./)
  assert.match(html, /Sending…/)
})

// ---- organization switching and stale responses ----------------------------------------------------------

function deferred() {
  let resolve
  let reject
  const promise = new Promise((res, rej) => { resolve = res; reject = rej })
  return { promise, resolve, reject }
}
const tick = () => new Promise(resolve => setTimeout(resolve, 0))

test('a slow response for a previous organization never reports once a new load has started', async () => {
  const requests = {}
  const fetcher = id => (requests[id] = deferred()).promise
  const seen = []

  const cancelA = startLoad(fetcher, 'A', result => seen.push(result))
  cancelA() // the user switches to B: the effect cleanup cancels A's load
  startLoad(fetcher, 'B', result => seen.push(result))

  requests.B.resolve(['b-data'])
  await tick()
  requests.A.resolve(['a-data']) // A answers late
  await tick()

  assert.deepEqual(seen, [{ organizationId: 'B', data: ['b-data'], error: null }])
})

test('a late failure for a previous organization is dropped too, and a current failure is reported', async () => {
  const requests = {}
  const fetcher = id => (requests[id] = deferred()).promise
  const seen = []
  const cancelA = startLoad(fetcher, 'A', result => seen.push(result))
  cancelA()
  startLoad(fetcher, 'B', result => seen.push(result))
  const boom = new Error('B failed')
  requests.A.reject(new Error('A failed'))
  requests.B.reject(boom)
  await tick()
  assert.equal(seen.length, 1)
  assert.equal(seen[0].organizationId, 'B')
  assert.equal(seen[0].error, boom)
  assert.deepEqual(seen[0].data, [])
})

test('a stored result only counts for the organization it was loaded for', () => {
  const stored = { organizationId: 'A', data: [1], error: null }
  assert.equal(currentResult(stored, 'A'), stored)
  assert.equal(currentResult(stored, 'B'), null, 'after switching, the old data is not shown')
  assert.equal(currentResult(null, 'A'), null)
})

test('a fetcher that throws immediately is a failed load, not a crash', async () => {
  const seen = []
  startLoad(() => { throw new TypeError('organizationId is required') }, '', result => seen.push(result))
  await tick()
  assert.equal(seen.length, 1)
  assert.match(seen[0].error.message, /required/)
})

test('one load makes one request', async () => {
  let calls = 0
  startLoad(async () => { calls += 1; return [] }, 'A', () => {})
  await tick()
  assert.equal(calls, 1)
})
