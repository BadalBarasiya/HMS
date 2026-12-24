import { after, afterEach, before, beforeEach, test } from 'node:test'
import assert from 'node:assert/strict'
import { AxiosError } from 'axios'
import { createServer } from 'vite'

let server
let apiModule
let sessionModule
let membership
let sent

// Replaces the network with an adapter that records the request and answers from `reply`.
function respondWith(reply) {
  apiModule.default.defaults.adapter = async config => {
    sent.push(config)
    const outcome = await reply(config)
    if (outcome.error) {
      throw new AxiosError('Request failed', 'ERR_BAD_REQUEST', config, {}, {
        status: outcome.status, data: outcome.data, headers: outcome.headers || {}, config,
      })
    }
    return { status: outcome.status ?? 200, statusText: 'OK', data: outcome.data, headers: {}, config }
  }
}

const ok = data => () => ({ status: 200, data })
const fail = (status, data, headers) => () => ({ error: true, status, data, headers })

before(async () => {
  server = await createServer({
    configFile: false,
    appType: 'custom',
    server: { middlewareMode: true, hmr: false, watch: null },
  })
  apiModule = await server.ssrLoadModule('/src/api.js')
  sessionModule = await server.ssrLoadModule('/src/auth/session.js')
  membership = await server.ssrLoadModule('/src/membership/membershipApi.js')
})

after(async () => { await server?.close() })

beforeEach(() => {
  sent = []
  sessionModule.saveSession({ token: 'test-token', expiresAt: Date.now() + 60_000 })
})

afterEach(() => { sessionModule.clearSession() })

const ORG = '11111111-1111-1111-1111-111111111111'
const INV = '22222222-2222-2222-2222-222222222222'

function last() { return sent[sent.length - 1] }

test('every call hits the documented method and path, with the session token and no stray body', async () => {
  respondWith(ok([]))
  const calls = [
    [() => membership.listMemberships(ORG), 'get', `/api/organizations/${ORG}/memberships`],
    [() => membership.listInvitations(ORG), 'get', `/api/organizations/${ORG}/invitations`],
    [() => membership.getInvitation(ORG, INV), 'get', `/api/organizations/${ORG}/invitations/${INV}`],
    [() => membership.resendInvitation(ORG, INV), 'post', `/api/organizations/${ORG}/invitations/${INV}/resend`],
    [() => membership.cancelInvitation(ORG, INV), 'post', `/api/organizations/${ORG}/invitations/${INV}/cancel`],
    [() => membership.listReceivedInvitations(), 'get', '/api/invitations'],
  ]
  for (const [call, method, url] of calls) {
    await call()
    assert.equal(last().method, method)
    assert.equal(last().url, url)
    assert.equal(last().data, undefined, `${method} ${url} must not send a body`)
    assert.equal(last().headers.Authorization, 'Bearer test-token')
  }
  assert.equal(sent.length, calls.length)
})

test('createInvitation POSTs only { email, role } as JSON and returns the outcome', async () => {
  const outcome = { invitation: { id: INV, status: 'PENDING' }, notificationSent: false }
  respondWith(ok(outcome))

  const result = await membership.createInvitation(ORG, {
    email: '  new.person@example.com ', role: 'ORGANIZATION_MEMBER', organizationId: 'evil', invitedBy: 'evil',
  })

  assert.deepEqual(result, outcome)
  assert.equal(last().method, 'post')
  assert.equal(last().url, `/api/organizations/${ORG}/invitations`)
  assert.deepEqual(JSON.parse(last().data), { email: 'new.person@example.com', role: 'ORGANIZATION_MEMBER' })
  assert.match(String(last().headers['Content-Type']), /application\/json/)
})

test('listInvitations adds a status filter only when asked, and rejects unknown statuses', async () => {
  respondWith(ok([]))
  await membership.listInvitations(ORG, { status: 'PENDING' })
  assert.equal(last().url, `/api/organizations/${ORG}/invitations?status=PENDING`)
  await membership.listInvitations(ORG, { status: '' })
  assert.equal(last().url, `/api/organizations/${ORG}/invitations`)
  assert.throws(() => membership.listInvitations(ORG, { status: 'pending' }), TypeError)
  assert.throws(() => membership.listInvitations(ORG, { status: 'PENDING&x=1' }), TypeError)
  assert.equal(sent.length, 2, 'the rejected calls must not reach the network')
})

test('missing ids are refused before any request is made, and ids are encoded', async () => {
  respondWith(ok({}))
  assert.throws(() => membership.listMemberships(undefined), TypeError)
  assert.throws(() => membership.getInvitation(ORG, ''), TypeError)
  assert.throws(() => membership.cancelInvitation('   ', INV), TypeError)
  assert.equal(sent.length, 0)

  await membership.getInvitation('a/b', 'c?d')
  assert.equal(last().url, '/api/organizations/a%2Fb/invitations/c%3Fd')
})

test('responses are returned unchanged, including a null email', async () => {
  const members = [{ id: 'm1', userId: 'u1', organizationId: ORG, name: 'Alex', email: null, role: 'ORGANIZATION_MEMBER', status: 'ACTIVE' }]
  respondWith(ok(members))
  assert.deepEqual(await membership.listMemberships(ORG), members)
})

test('errors keep status, code, retryAfter and message from the shared ApiError', async () => {
  respondWith(fail(429, { status: 429, message: 'Please wait before resending.', code: 'RATE_LIMITED' }, { 'retry-after': '120' }))
  await assert.rejects(membership.resendInvitation(ORG, INV), error => {
    assert.equal(error.name, 'ApiError')
    assert.equal(error.status, 429)
    assert.equal(error.code, 'RATE_LIMITED')
    assert.equal(error.retryAfter, 120)
    assert.equal(error.message, 'Please wait before resending.')
    return true
  })

  respondWith(fail(403, { status: 403, message: 'Verify your email first.', code: 'EMAIL_NOT_VERIFIED' }))
  await assert.rejects(membership.createInvitation(ORG, { email: 'a@example.com', role: 'ORGANIZATION_MEMBER' }), error => {
    assert.equal(error.status, 403)
    assert.equal(error.code, 'EMAIL_NOT_VERIFIED')
    assert.equal(error.retryAfter, null)
    return true
  })

  respondWith(fail(404, { status: 404, message: 'Organization not found' }))
  await assert.rejects(membership.listMemberships(ORG), error => error.status === 404 && error.code === null)
})

test('a 401 ends the session through the shared handler instead of any logic here', async () => {
  let ended = 0
  apiModule.setUnauthorizedHandler(() => { ended += 1 })
  respondWith(fail(401, { status: 401, message: 'Unauthorized' }))
  await assert.rejects(membership.listMemberships(ORG), error => error.status === 401)
  assert.equal(ended, 1)
  apiModule.setUnauthorizedHandler(null)
})
