// Pure helpers that turn API results into messages for the membership UI.

const DEFAULT_ERROR = 'Something went wrong. Please try again.'

// "45 seconds", "2 minutes", "1 hour". A missing or invalid value becomes a generic phrase.
export function formatWait(seconds) {
  if (!Number.isFinite(seconds) || seconds <= 0) return 'a little while'
  if (seconds < 60) return `${Math.ceil(seconds)} second${Math.ceil(seconds) === 1 ? '' : 's'}`
  if (seconds < 3600) {
    const minutes = Math.ceil(seconds / 60)
    return `${minutes} minute${minutes === 1 ? '' : 's'}`
  }
  const hours = Math.ceil(seconds / 3600)
  return `${hours} hour${hours === 1 ? '' : 's'}`
}

// A readable message for any error from the API layer. ApiError already carries the backend's message (or a
// status-based fallback); this only improves the cases people hit most. Nothing is retried.
export function describeApiError(error) {
  if (!error || typeof error !== 'object') return DEFAULT_ERROR
  if (error.status === 429 || error.code === 'RATE_LIMITED') {
    return `You are doing that too often. Please wait ${formatWait(error.retryAfter)} and try again.`
  }
  if (error.code === 'EMAIL_NOT_VERIFIED') {
    return 'Verify your email address before managing invitations.'
  }
  return typeof error.message === 'string' && error.message.trim() ? error.message : DEFAULT_ERROR
}

function who(email) {
  return typeof email === 'string' && email.trim() ? email.trim() : 'the invitee'
}

// The notice shown after a successful create or resend. The invitation is saved either way: when the email
// could not be delivered the notice is a warning, NOT an error, and says the invitation exists.
export function deliveryNotice(kind, outcome, fallbackEmail) {
  const email = who(outcome?.invitation?.invitedEmail || fallbackEmail)
  const sent = outcome?.notificationSent === true
  if (kind === 'created') {
    return sent
      ? { tone: 'success', message: `Invitation sent to ${email}.` }
      : { tone: 'warning', message: `Invitation saved for ${email}, but the email could not be delivered. You can resend it from the invitations list.` }
  }
  return sent
    ? { tone: 'success', message: `Invitation resent to ${email}.` }
    : { tone: 'warning', message: `Invitation for ${email} was updated, but the email could not be delivered. Try resending again later.` }
}

export function cancelNotice(invitation, fallbackEmail) {
  return { tone: 'success', message: `Invitation for ${who(invitation?.invitedEmail || fallbackEmail)} was cancelled.` }
}

export function failureNotice(error) {
  return { tone: 'error', message: describeApiError(error) }
}

// After a refused resend or cancel, the list may simply be out of date (already cancelled, expired, gone).
export function shouldRefreshAfterFailure(error) {
  return error?.status === 404 || error?.status === 409 || error?.status === 410
}
