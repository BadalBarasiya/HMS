// Remembers the last selected organization of each user in this browser (localStorage, so it survives a page
// refresh, closing the browser and a later login).
//
// - The key contains the signed-in user's id, so two accounts on one browser never share a selection.
// - Only the organization id is stored: no token, name, email or role.
// - A saved id is a HINT. It is never trusted: the app only uses it when the backend's own organization list
//   for the signed-in user contains it (see chooseOrganization).
// - Storage can be unavailable or full (private mode, blocked cookies): every function then quietly does
//   nothing and the app simply falls back to the first organization.

const PREFIX = 'stayline.selectedOrganization.'
const MAX_ID_LENGTH = 100

function defaultStorage() {
  try {
    return globalThis.localStorage || null
  } catch {
    return null
  }
}

function keyFor(userId) {
  return typeof userId === 'string' && userId.trim() ? PREFIX + userId.trim() : null
}

export function readSavedOrganization(userId, storage = defaultStorage()) {
  const key = keyFor(userId)
  if (!key || !storage) return null
  try {
    const value = storage.getItem(key)
    return typeof value === 'string' && value && value.length <= MAX_ID_LENGTH ? value : null
  } catch {
    return null
  }
}

export function saveOrganization(userId, organizationId, storage = defaultStorage()) {
  const key = keyFor(userId)
  if (!key || !storage || typeof organizationId !== 'string' || !organizationId || organizationId.length > MAX_ID_LENGTH) return
  try {
    storage.setItem(key, organizationId)
  } catch {
    // Storage full or blocked: the selection just is not remembered.
  }
}

export function clearSavedOrganization(userId, storage = defaultStorage()) {
  const key = keyFor(userId)
  if (!key || !storage) return
  try {
    storage.removeItem(key)
  } catch {
    // Nothing to clear.
  }
}
