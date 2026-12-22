import { verifyEmailRequest } from './authApi'

// Verification tokens are single-use, so the same token must never be POSTed twice at the same time.
// React StrictMode (development) mounts a page, unmounts it and mounts it again, which would run the
// page's effect twice. Both runs call verifyEmailOnce(token) and share one request.
//
// The map only lives in memory and only while a request is running: the entry is removed as soon as the
// request settles (success or failure), so a later call, such as a "Try again" click, sends a new request.
// Nothing is cached, so a success is never remembered. The token is used only as the map key: it is never
// stored anywhere else, logged, or placed in an error message.
const inFlight = new Map()

export function verifyEmailOnce(token) {
  const running = inFlight.get(token)
  if (running) return running
  const request = verifyEmailRequest(token).finally(() => {
    if (inFlight.get(token) === request) inFlight.delete(token)
  })
  inFlight.set(token, request)
  return request
}
