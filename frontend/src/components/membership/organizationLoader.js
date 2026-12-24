// Request bookkeeping for "load a list for the selected organization", free of React so it can be tested.

// Starts a load and returns a cancel function. A cancelled load never reports, so a slow response for an
// organization the user has already left cannot overwrite what is on screen. A fetcher that throws before
// returning a promise (for example a bad id) is reported as a failed load, not as a crash.
export function startLoad(fetcher, organizationId, onSettled) {
  let cancelled = false
  new Promise(resolve => resolve(fetcher(organizationId))).then(
    data => { if (!cancelled) onSettled({ organizationId, data, error: null }) },
    error => { if (!cancelled) onSettled({ organizationId, data: [], error }) },
  )
  return () => { cancelled = true }
}

// A stored result only counts for the organization it was loaded for.
export function currentResult(result, organizationId) {
  return result && result.organizationId === organizationId ? result : null
}
