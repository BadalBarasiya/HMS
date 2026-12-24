import { after, before, beforeEach, test } from 'node:test'
import assert from 'node:assert/strict'
import { createElement } from 'react'
import { renderToStaticMarkup } from 'react-dom/server'
import { Provider } from 'react-redux'
import { configureStore } from '@reduxjs/toolkit'
import { createServer } from 'vite'
import react from '@vitejs/plugin-react'
import { clearSavedOrganization, readSavedOrganization, saveOrganization } from '../src/organization/selectionStorage.js'

let server
let api
let auth
let slice
let persistence
let Switcher
let requests

// An in-memory stand-in for window.localStorage, shared by the whole test file.
const data = new Map()
globalThis.localStorage = {
  getItem: key => (data.has(key) ? data.get(key) : null),
  setItem: (key, value) => { data.set(key, String(value)) },
  removeItem: key => { data.delete(key) },
}

before(async () => {
  server = await createServer({
    configFile: false,
    plugins: [react()],
    appType: 'custom',
    server: { middlewareMode: true, hmr: false, watch: null },
  })
  api = await server.ssrLoadModule('/src/api.js')
  auth = await server.ssrLoadModule('/src/store/authSlice.js')
  slice = await server.ssrLoadModule('/src/store/organizationSlice.js')
  persistence = await server.ssrLoadModule('/src/store/organizationPersistence.js')
  Switcher = (await server.ssrLoadModule('/src/components/OrganizationSwitcher.jsx')).default
})

after(async () => { await server?.close() })

beforeEach(() => {
  data.clear()
  requests = 0
})

const orgs = (...names) => names.map(name => ({ id: 'org-' + name, name, createdAt: 'x', updatedAt: 'x' }))

// The next GET /api/organizations answers with `reply()` (it may be async to control timing).
function backend(reply) {
  api.default.defaults.adapter = async config => {
    requests += 1
    assert.equal(config.url, '/api/organizations')
    const result = await reply()
    if (result instanceof Error) throw result
    return { status: 200, statusText: 'OK', data: result, headers: {}, config }
  }
}

// A real store with the real reducers and the real persistence subscriber.
function makeStore() {
  const store = configureStore({ reducer: { auth: auth.default, organizations: slice.default } })
  persistence.watchSelection(store)
  return store
}
const load = (store, userId, force) => store.dispatch(slice.loadOrganizations({ userId, force }))
const state = store => store.getState().organizations
const key = userId => 'stayline.selectedOrganization.' + userId

function deferred() {
  let resolve
  const promise = new Promise(res => { resolve = res })
  return { promise, resolve }
}

// ---- the choice rule --------------------------------------------------------------------------------------

test('chooseOrganization: none, one, saved, invalid saved, no saved', () => {
  const { chooseOrganization } = slice
  assert.equal(chooseOrganization([], 'org-A'), null)
  assert.equal(chooseOrganization(null, 'org-A'), null)
  assert.equal(chooseOrganization(orgs('A'), undefined), 'org-A')
  assert.equal(chooseOrganization(orgs('A'), 'org-ZZ'), 'org-A', 'a single organization is always selected')
  assert.equal(chooseOrganization(orgs('A', 'B', 'C'), 'org-B'), 'org-B', 'the saved organization is restored')
  assert.equal(chooseOrganization(orgs('A', 'B', 'C'), 'org-GONE'), 'org-A', 'an unknown saved id falls back to a valid one')
  assert.equal(chooseOrganization(orgs('A', 'B'), null), 'org-A')
})

// ---- the saved selection storage -------------------------------------------------------------------------

test('saved selections are scoped to the user id and tolerate bad input and broken storage', () => {
  saveOrganization('user-1', 'org-A')
  saveOrganization('user-2', 'org-B')
  assert.equal(readSavedOrganization('user-1'), 'org-A')
  assert.equal(readSavedOrganization('user-2'), 'org-B')
  assert.equal(readSavedOrganization('user-3'), null, 'another account never gets someone else\'s choice')
  assert.deepEqual([...data.keys()].sort(), [key('user-1'), key('user-2')])
  assert.equal([...data.values()].includes('user-1'), false, 'only the organization id is stored')

  clearSavedOrganization('user-1')
  assert.equal(readSavedOrganization('user-1'), null)
  assert.equal(readSavedOrganization('user-2'), 'org-B')

  // Nothing is stored without a user or with an unusable id.
  saveOrganization('', 'org-A'); saveOrganization(undefined, 'org-A'); saveOrganization('user-1', ''); saveOrganization('user-1', 'x'.repeat(500))
  assert.equal(data.size, 1)

  const broken = { getItem() { throw new Error('blocked') }, setItem() { throw new Error('full') }, removeItem() { throw new Error('blocked') } }
  assert.equal(readSavedOrganization('user-1', broken), null)
  assert.doesNotThrow(() => saveOrganization('user-1', 'org-A', broken))
  assert.doesNotThrow(() => clearSavedOrganization('user-1', broken))
  assert.equal(readSavedOrganization('user-1', null), null)
})

// ---- loading and selecting --------------------------------------------------------------------------------

test('exactly one organization is selected automatically and remembered', async () => {
  backend(() => orgs('A'))
  const store = makeStore()
  await load(store, 'user-1')
  assert.equal(state(store).status, 'loaded')
  assert.equal(state(store).selectedId, 'org-A')
  assert.equal(readSavedOrganization('user-1'), 'org-A')
})

test('several organizations: the saved one is restored', async () => {
  saveOrganization('user-1', 'org-C')
  backend(() => orgs('A', 'B', 'C'))
  const store = makeStore()
  await load(store, 'user-1')
  assert.equal(state(store).selectedId, 'org-C')
})

test('several organizations and nothing saved: the first one is selected', async () => {
  backend(() => orgs('A', 'B'))
  const store = makeStore()
  await load(store, 'user-1')
  assert.equal(state(store).selectedId, 'org-A')
  assert.equal(readSavedOrganization('user-1'), 'org-A')
})

test('a saved organization that is not in the backend list is ignored and replaced', async () => {
  saveOrganization('user-1', 'org-OF-SOMEONE-ELSE')
  backend(() => orgs('A', 'B'))
  const store = makeStore()
  await load(store, 'user-1')
  assert.equal(state(store).selectedId, 'org-A')
  assert.equal(readSavedOrganization('user-1'), 'org-A', 'the invalid value is overwritten with a valid one')
  assert.deepEqual(state(store).items.map(item => item.id), ['org-A', 'org-B'], 'only the backend list is ever exposed')
})

test('no organizations: nothing is selected, the state is loaded (empty), and a stale saved choice is removed', async () => {
  saveOrganization('user-1', 'org-OLD')
  backend(() => [])
  const store = makeStore()
  await load(store, 'user-1')
  assert.equal(state(store).status, 'loaded')
  assert.deepEqual(state(store).items, [])
  assert.equal(state(store).selectedId, null)
  assert.equal(readSavedOrganization('user-1'), null)
})

test('a failed load selects nothing, reports the error, and keeps the remembered choice', async () => {
  saveOrganization('user-1', 'org-B')
  backend(() => Object.assign(new Error('network'), { response: undefined }))
  const store = makeStore()
  await load(store, 'user-1')
  assert.equal(state(store).status, 'failed')
  assert.ok(state(store).error)
  assert.equal(state(store).selectedId, null)
  assert.equal(readSavedOrganization('user-1'), 'org-B', 'a failed load must not erase the remembered choice')
  // A manual retry works and restores the choice.
  backend(() => orgs('A', 'B'))
  await load(store, 'user-1', true)
  assert.equal(state(store).selectedId, 'org-B')
})

test('malformed list entries are dropped', async () => {
  backend(() => [{ id: 'org-A', name: 'A' }, null, { name: 'no id' }, { id: 5, name: 'bad' }])
  const store = makeStore()
  await load(store, 'user-1')
  assert.deepEqual(state(store).items.map(item => item.id), ['org-A'])
})

test('selecting only works for organizations in the loaded list, and the choice is remembered', async () => {
  backend(() => orgs('A', 'B'))
  const store = makeStore()
  await load(store, 'user-1')
  store.dispatch(slice.organizationSelected('org-B'))
  assert.equal(state(store).selectedId, 'org-B')
  assert.equal(readSavedOrganization('user-1'), 'org-B')
  store.dispatch(slice.organizationSelected('org-NOT-MINE'))
  store.dispatch(slice.organizationSelected(''))
  store.dispatch(slice.organizationSelected(undefined))
  assert.equal(state(store).selectedId, 'org-B', 'ids outside the user\'s list are ignored')
  assert.equal(readSavedOrganization('user-1'), 'org-B')
})

test('a new organization joins the list and is selected; a rename updates it', async () => {
  backend(() => orgs('A'))
  const store = makeStore()
  await load(store, 'user-1')
  store.dispatch(slice.organizationAdded({ id: 'org-N', name: 'New', createdAt: 'x', updatedAt: 'x' }))
  assert.equal(state(store).selectedId, 'org-N')
  assert.equal(readSavedOrganization('user-1'), 'org-N')
  store.dispatch(slice.organizationAdded({ id: 'org-N', name: 'Duplicate' }))
  assert.equal(state(store).items.length, 2)
  store.dispatch(slice.organizationRenamed({ id: 'org-N', name: 'Renamed', createdAt: 'x', updatedAt: 'y' }))
  assert.equal(state(store).items.find(item => item.id === 'org-N').name, 'Renamed')
})

// ---- duplicate calls and races ---------------------------------------------------------------------------

test('loading is requested once, however often it is asked for', async () => {
  const gate = deferred()
  backend(() => gate.promise)
  const store = makeStore()
  const first = load(store, 'user-1')
  const second = load(store, 'user-1') // a re-render or StrictMode effect while the first is running
  gate.resolve(orgs('A'))
  await Promise.all([first, second])
  await load(store, 'user-1') // already loaded for this user
  assert.equal(requests, 1)
  await load(store, 'user-1', true) // an explicit reload is allowed
  assert.equal(requests, 2)
})

test('a reload keeps the current selection when it is still valid', async () => {
  backend(() => orgs('A', 'B', 'C'))
  const store = makeStore()
  await load(store, 'user-1')
  store.dispatch(slice.organizationSelected('org-C'))
  await load(store, 'user-1', true)
  assert.equal(state(store).selectedId, 'org-C')
  backend(() => orgs('A', 'B')) // C disappeared
  await load(store, 'user-1', true)
  assert.equal(state(store).selectedId, 'org-A')
})

// ---- logout and account switching ------------------------------------------------------------------------

test('logout and session end clear the in-memory organizations and selection', async () => {
  for (const action of [auth.signedOut(), auth.sessionEnded()]) {
    backend(() => orgs('A', 'B'))
    const store = makeStore()
    await load(store, 'user-1')
    store.dispatch(action)
    assert.deepEqual(state(store), { userId: null, items: [], selectedId: null, status: 'idle', error: '', requestId: null })
  }
})

test('the remembered choice survives logout for the same user only', async () => {
  backend(() => orgs('A', 'B'))
  const store = makeStore()
  await load(store, 'user-1')
  store.dispatch(slice.organizationSelected('org-B'))
  store.dispatch(auth.signedOut())
  assert.equal(readSavedOrganization('user-1'), 'org-B')

  // The same user signs in again and gets their choice back.
  await load(store, 'user-1')
  assert.equal(state(store).selectedId, 'org-B')
})

test('account switching: another user never inherits the previous user\'s organizations or choice', async () => {
  const store = makeStore()
  backend(() => orgs('A', 'B'))
  await load(store, 'user-1')
  store.dispatch(slice.organizationSelected('org-B'))

  store.dispatch(auth.signedOut())
  store.dispatch(auth.signedIn({ accessToken: 'token-of-user-2', expiresIn: 900 }))
  assert.deepEqual(state(store).items, [], 'nothing of user 1 is visible after the switch')
  assert.equal(state(store).selectedId, null)

  backend(() => orgs('X', 'Y')) // the backend returns user 2's own organizations
  await load(store, 'user-2')
  assert.equal(state(store).userId, 'user-2')
  assert.deepEqual(state(store).items.map(item => item.id), ['org-X', 'org-Y'])
  assert.equal(state(store).selectedId, 'org-X', 'user 1\'s choice (org-B) is not user 2\'s')
  assert.equal(readSavedOrganization('user-1'), 'org-B')
  assert.equal(readSavedOrganization('user-2'), 'org-X')
})

test('a late answer for the previous user is ignored after an account switch', async () => {
  const store = makeStore()
  const slow = deferred()
  backend(() => slow.promise)
  const staleLoad = load(store, 'user-1') // user 1's request is still running...
  store.dispatch(auth.signedOut()) // ...when they sign out
  store.dispatch(auth.signedIn({ accessToken: 'token-of-user-2', expiresIn: 900 }))

  backend(() => orgs('X'))
  await load(store, 'user-2')
  slow.resolve(orgs('A', 'B')) // user 1's answer arrives late
  await staleLoad

  assert.equal(state(store).userId, 'user-2')
  assert.deepEqual(state(store).items.map(item => item.id), ['org-X'])
  assert.equal(state(store).selectedId, 'org-X')
  assert.equal(readSavedOrganization('user-1'), null, 'the late answer saved nothing for user 1')
})

test('a late answer after logout is ignored too', async () => {
  const store = makeStore()
  const slow = deferred()
  backend(() => slow.promise)
  const pending = load(store, 'user-1')
  store.dispatch(auth.signedOut())
  slow.resolve(orgs('A'))
  await pending
  assert.equal(state(store).status, 'idle')
  assert.deepEqual(state(store).items, [])
  assert.equal(readSavedOrganization('user-1'), null)
})

// ---- the switcher ----------------------------------------------------------------------------------------

async function renderSwitcher(list, userId = 'user-1') {
  backend(() => list)
  const store = makeStore()
  await load(store, userId)
  return renderToStaticMarkup(createElement(Provider, { store }, createElement(Switcher)))
}

test('the switcher: a select for several organizations, a label for one, nothing for none', async () => {
  const several = await renderSwitcher(orgs('A', 'B'))
  assert.match(several, /Switch organization/)
  assert.match(several, /<select/)
  assert.match(several, /<option value="org-A" selected="">A<\/option>/)
  assert.match(several, /<option value="org-B">B<\/option>/)

  const one = await renderSwitcher(orgs('Solo'))
  assert.match(one, /Solo/)
  assert.doesNotMatch(one, /<select/)

  assert.equal(await renderSwitcher([]), '')
})

test('the switcher shows the restored organization as selected', async () => {
  saveOrganization('user-1', 'org-B')
  assert.match(await renderSwitcher(orgs('A', 'B')), /<option value="org-B" selected="">B<\/option>/)
})
