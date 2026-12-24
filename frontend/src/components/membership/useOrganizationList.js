import { useCallback, useEffect, useState } from 'react'
import { currentResult, startLoad } from './organizationLoader'

const NONE = []

// Loads one list for an organization (memberships, invitations) and reloads when the organization changes.
// - A result is only used for the organization it belongs to, and a response for an organization that is no
//   longer selected is dropped, so a stale response can never reach the current view.
// - Nothing is requested without an organization or while `enabled` is false.
// - `reload()` fetches again (used after a successful change). It does not clear what is on screen first.
// The fetcher must be a stable function (a module-level API function), because it is an effect dependency.
export default function useOrganizationList(organizationId, fetcher, enabled = true) {
  const [result, setResult] = useState(null)
  const [reloads, setReloads] = useState(0)
  const active = Boolean(organizationId) && enabled

  useEffect(() => {
    if (!active) return undefined
    return startLoad(fetcher, organizationId, setResult)
  }, [active, organizationId, fetcher, reloads])

  const reload = useCallback(() => setReloads(count => count + 1), [])
  const current = active ? currentResult(result, organizationId) : null
  return { data: current ? current.data : NONE, error: current ? current.error : null, loading: active && !current, reload }
}
