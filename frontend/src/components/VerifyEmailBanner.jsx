import { useEffect, useRef, useState } from 'react'
import { useSelector, useStore } from 'react-redux'
import { MailWarning } from 'lucide-react'
import { resendVerificationRequest } from '../auth/authApi'
import { fetchCurrentUser, selectCurrentUser } from '../store/authSlice'

// Used when a 429 arrives without a usable Retry-After header (the backend's resend interval is 1 hour).
const FALLBACK_SECONDS = 3600
const GENERIC_ERROR = 'We could not send the verification email. Please try again.'
const UNCONFIRMED_TEXT = 'We couldn\'t confirm whether the email was sent. Please check your inbox and spam folder before requesting another email.'

// Seconds -> h:mm:ss
function formatCountdown(total) {
  const hours = Math.floor(total / 3600)
  const minutes = Math.floor((total % 3600) / 60)
  const seconds = total % 60
  return `${hours}:${String(minutes).padStart(2, '0')}:${String(seconds).padStart(2, '0')}`
}

// Shown by DashboardLayout only while the signed-in user's profile is loaded and emailVerified is false.
// It keeps no copy of the profile: the user always comes from Redux.
export default function VerifyEmailBanner() {
  const store = useStore()
  const user = useSelector(selectCurrentUser)
  // idle | sending | sent | limited | unavailable | unconfirmed | checking | error
  const [phase, setPhase] = useState('idle')
  const [errorText, setErrorText] = useState('')
  // The countdown is an absolute deadline (ms since epoch), not a counter that is decremented, so a
  // throttled background tab still shows the right time when it wakes up. `now` only triggers re-rendering.
  const [deadline, setDeadline] = useState(null)
  const [now, setNow] = useState(0)
  // Blocks a second click in the same tick, before React re-renders the disabled button.
  const inFlight = useRef(false)

  useEffect(() => {
    if (deadline === null) return undefined
    function tick() {
      const current = Date.now()
      setNow(current)
      if (current >= deadline) setDeadline(null)
    }
    const timer = setInterval(tick, 1000)
    document.addEventListener('visibilitychange', tick) // catch up at once when the tab becomes visible
    return () => {
      clearInterval(timer)
      document.removeEventListener('visibilitychange', tick)
    }
  }, [deadline])

  const waiting = deadline !== null && now < deadline
  const remaining = waiting ? Math.ceil((deadline - now) / 1000) : 0
  const busy = phase === 'sending' || phase === 'checking'

  async function resend() {
    if (inFlight.current || waiting) return
    inFlight.current = true
    setPhase('sending')
    try {
      await resendVerificationRequest() // 202
      setPhase('sent')
    } catch (error) {
      if (error?.status === 429) {
        const seconds = Number.isFinite(error.retryAfter) && error.retryAfter > 0 ? error.retryAfter : FALLBACK_SECONDS
        const start = Date.now()
        setNow(start)
        setDeadline(start + seconds * 1000)
        setPhase('limited')
      } else if (error?.status === 409 && error.code === 'EMAIL_ALREADY_VERIFIED') {
        // The 409 alone does not hide the banner: only the refreshed /me data does (the layout removes this
        // component once emailVerified is true).
        setPhase('checking')
        await store.dispatch(fetchCurrentUser({ force: true }))
        if (store.getState().auth.user?.emailVerified !== true) {
          setErrorText('We could not confirm your email status yet. Please try again in a moment.')
          setPhase('error')
        }
      } else if (error?.status === 503) {
        setPhase('unavailable')
      } else if (error?.status === undefined || error?.status === null) {
        // No HTTP response at all (timeout, dropped connection, unreachable server): the request may still
        // have reached the backend and the email may have been sent. Nothing is claimed either way and
        // nothing is retried automatically. (Any answer from the server has a status and is handled above.)
        setPhase('unconfirmed')
      } else {
        // ApiError messages never contain tokens, URLs or request details.
        setErrorText(typeof error?.message === 'string' && error.message ? error.message : GENERIC_ERROR)
        setPhase('error')
      }
    } finally {
      inFlight.current = false
    }
  }

  // Progress and success are announced politely, problems assertively. Both regions below stay mounted and
  // only their text changes, which is what makes screen readers announce it reliably.
  let message = null
  if (phase === 'sent') message = { kind: 'success', role: 'status', text: 'Verification email requested. Check your inbox and spam folder. The link is valid for 24 hours.' }
  else if (phase === 'limited') message = waiting
    ? { kind: 'warn', role: 'status', text: 'Too many verification emails were requested. Please wait before trying again.' }
    : { kind: 'success', role: 'status', text: 'You can request a new verification email now.' }
  else if (phase === 'unavailable') message = { kind: 'error', role: 'alert', text: 'Email delivery is temporarily unavailable. Please try again later.' }
  else if (phase === 'unconfirmed') message = { kind: 'warn', role: 'alert', text: UNCONFIRMED_TEXT }
  else if (phase === 'error') message = { kind: 'error', role: 'alert', text: errorText }
  else if (phase === 'checking') message = { kind: 'warn', role: 'status', text: 'Checking your email status…' }

  return <section className="verify-banner" aria-labelledby="verify-banner-title">
    <MailWarning size={22} className="verify-banner-icon" aria-hidden="true" />
    <div className="verify-banner-body">
      {/* Not a heading: this banner comes before the page's <h1>, so a heading here would break the outline. */}
      <div id="verify-banner-title" className="verify-banner-title">Verify your email address</div>
      <p>Your email address{user?.email ? <> (<strong>{user.email}</strong>)</> : null} is not verified yet. Use the link in the verification email, or request a new one.</p>
      <div role="status">{message?.role === 'status' && <p className={'verify-banner-message ' + message.kind}>{message.text}</p>}</div>
      <div role="alert">{message?.role === 'alert' && <p className={'verify-banner-message ' + message.kind}>{message.text}</p>}</div>
    </div>
    <div className="verify-banner-action">
      <button type="button" className="verify-banner-button" onClick={resend} disabled={busy || waiting}>
        {phase === 'sending' ? 'Sending…' : 'Resend Verification Email'}
      </button>
      {waiting && <span className="verify-banner-countdown">Try again in {formatCountdown(remaining)}</span>}
    </div>
  </section>
}
