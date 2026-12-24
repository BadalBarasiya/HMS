import { after, before, test } from 'node:test'
import assert from 'node:assert/strict'
import { createElement } from 'react'
import { renderToStaticMarkup } from 'react-dom/server'
import { createServer } from 'vite'
import react from '@vitejs/plugin-react'
import { formatDate, formatRole, formatStatus } from '../src/components/membership/formatters.js'
import { validateInvite } from '../src/components/membership/inviteForm.js'

let server
let MemberTable
let InvitationTable
let InviteMemberDialog
let OrganizationMembersPanel
let ReceivedInvitationsTable

before(async () => {
  server = await createServer({
    configFile: false,
    plugins: [react()],
    appType: 'custom',
    server: { middlewareMode: true, hmr: false, watch: null },
  })
  const base = '/src/components/membership/'
  MemberTable = (await server.ssrLoadModule(base + 'MemberTable.jsx')).default
  InvitationTable = (await server.ssrLoadModule(base + 'InvitationTable.jsx')).default
  InviteMemberDialog = (await server.ssrLoadModule(base + 'InviteMemberDialog.jsx')).default
  OrganizationMembersPanel = (await server.ssrLoadModule(base + 'OrganizationMembersPanel.jsx')).default
  ReceivedInvitationsTable = (await server.ssrLoadModule(base + 'ReceivedInvitationsTable.jsx')).default
})

after(async () => { await server?.close() })

const render = (component, props) => renderToStaticMarkup(createElement(component, props))

test('formatters handle missing, invalid and valid values', () => {
  assert.equal(formatRole(null), '—')
  assert.equal(formatRole('ORGANIZATION_ADMIN'), 'Admin')
  assert.equal(formatStatus('INVITED'), 'Invited')
  assert.equal(formatStatus(undefined), 'Unknown')
  assert.equal(formatDate(null), '—')
  assert.equal(formatDate('not a date'), '—')
  assert.notEqual(formatDate('2030-01-01T12:00:00Z'), '—')
})

test('invite validation rejects missing and invalid fields', () => {
  assert.deepEqual(Object.keys(validateInvite('', '', [])), ['email', 'role'])
  assert.ok(validateInvite('invalid', 'ORGANIZATION_MEMBER', ['ORGANIZATION_MEMBER']).email)
  assert.ok(validateInvite('a@example.com', 'OTHER', ['ORGANIZATION_MEMBER']).role)
  assert.deepEqual(validateInvite(' a@example.com ', 'ORGANIZATION_MEMBER', ['ORGANIZATION_MEMBER']), {})
})

test('empty and null lists render their empty states', () => {
  assert.match(render(MemberTable, { members: null }), /No members to display/)
  assert.match(render(InvitationTable, { invitations: [] }), /No invitations to display/)
})

test('tables render supplied values and tolerate missing optional fields', () => {
  const members = render(MemberTable, { members: [{ id: 'm1', name: 'Alex', role: 'ORGANIZATION_ADMIN', status: 'ACTIVE' }] })
  assert.match(members, /Alex/)
  assert.match(members, /Admin/)
  const invitations = render(InvitationTable, { invitations: [{ id: 'i1', status: 'EXPIRED' }] })
  assert.match(invitations, /Expired/)
  assert.match(invitations, /—/)
})

test('panel renders loading and error states', () => {
  assert.match(render(OrganizationMembersPanel, { loading: true }), /Loading/)
  assert.match(render(OrganizationMembersPanel, { error: 'Unable to load' }), /Unable to load/)
})

test('dialog has labeled fields and a close control', () => {
  const html = render(InviteMemberDialog, { roles: ['ORGANIZATION_MEMBER'] })
  assert.match(html, /aria-labelledby="invite-dialog-title"/)
  assert.match(html, /Email address/)
  assert.match(html, /Organization role/)
  assert.match(html, /Close dialog/)
  assert.match(html, /Member/)
})

test('invitation views display supplied details and notices', () => {
  assert.match(render(InvitationTable, { invitations: [{ id: 'i2', invitedEmail: 'guest@example.com' }] }), /guest@example.com/)
  assert.match(render(ReceivedInvitationsTable, {
    invitations: [{ id: 'i3', organizationName: 'Harbor Hotels', invitedByName: 'Alex', role: 'ORGANIZATION_MEMBER' }],
  }), /Harbor Hotels/)
  assert.match(render(ReceivedInvitationsTable, { loading: true }), /Loading invitations/)
  assert.match(render(ReceivedInvitationsTable, { error: 'Unavailable' }), /Unavailable/)
  assert.match(render(OrganizationMembersPanel, { notice: { tone: 'warning', message: 'Delivery failed' } }), /Delivery failed/)
})
