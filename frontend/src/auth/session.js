// Access-token persistence for the current browser tab (sessionStorage).
// Only the token and its expiry time are stored. Passwords are never stored.
// A copy is also kept in memory so requests keep working if storage is unavailable.

const KEY = 'stayline.auth'
let current = null

function isValid(session) {
  return Boolean(session)
    && typeof session.token === 'string' && session.token.length > 0
    && typeof session.expiresAt === 'number' && session.expiresAt > Date.now()
}

export function loadSession() {
  let stored
  try {
    stored = JSON.parse(sessionStorage.getItem(KEY))
  } catch {
    stored = null
  }
  if (isValid(stored)) {
    current = { token: stored.token, expiresAt: stored.expiresAt }
  } else {
    clearSession()
  }
  return current
}

export function saveSession(session) {
  current = { token: session.token, expiresAt: session.expiresAt }
  try {
    sessionStorage.setItem(KEY, JSON.stringify(current))
  } catch {
    // Storage unavailable: the session lives in memory only.
  }
}

export function clearSession() {
  current = null
  try {
    sessionStorage.removeItem(KEY)
  } catch {
    // Nothing to clear.
  }
}

export function getAccessToken() {
  return current ? current.token : null
}
