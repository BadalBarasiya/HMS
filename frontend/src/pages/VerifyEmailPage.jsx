import { useEffect, useRef, useState } from 'react'
import { Link, useLocation, useNavigate, useSearchParams } from 'react-router-dom'
import { useSelector, useStore } from 'react-redux'
import AuthLayout from '../components/AuthLayout'
import { verifyEmailOnce } from '../auth/verifyEmail'
import { fetchCurrentUser, selectIsAuthenticated } from '../store/authSlice'

// What each state shows. None of these texts contains the token.
const CONTENT = {
  loading: { title: 'Verifying your email', description: 'Please wait a moment while we confirm your email address.' },
  success: { title: 'Email verified', description: 'Thank you. Your email address is now confirmed.' },
  alreadyVerified: { title: 'Email already verified', description: 'The account you are signed in to already has a verified email address.' },
  invalid: { title: 'Link invalid or expired', description: 'This verification link is invalid, expired, or has already been used.' },
  missing: { title: 'Verification link incomplete', description: 'This page needs the link from your verification email.' },
  error: { title: 'Could not verify your email', description: 'We could not reach the server to check this link. Please try again.' },
}

// Resolves once no profile request is running. Under StrictMode two runs may ask for the profile at the same
// time; fetchCurrentUser skips the second one, so that run waits here for the first one to finish.
function profileSettled(store) {
  return new Promise(resolve => {
    if (store.getState().auth.userStatus !== 'loading') { resolve(); return }
    const unsubscribe = store.subscribe(() => {
      if (store.getState().auth.userStatus !== 'loading') { unsubscribe(); resolve() }
    })
  })
}

export default function VerifyEmailPage() {
  const [searchParams] = useSearchParams()
  const location = useLocation()
  const navigate = useNavigate()
  const store = useStore()
  const authenticated = useSelector(selectIsAuthenticated)

  // The token is read once and kept only in this component's memory (not in Redux, storage or router state).
  const [token] = useState(() => (searchParams.get('token') || '').trim())
  const [status, setStatus] = useState(token ? 'loading' : 'missing')
  const [attempt, setAttempt] = useState(0)
  const resultRef = useRef(null)
  const wasLoading = useRef(false)

  // When a verification attempt finishes, move focus to the result area so keyboard and screen-reader users
  // land on the outcome. Focus is moved only after a loading phase (never on first paint, and never for a
  // missing token), and only if the user has not already moved to something else, so it is never stolen.
  useEffect(() => {
    if (status === 'loading') { wasLoading.current = true; return }
    if (!wasLoading.current) return
    wasLoading.current = false
    const active = document.activeElement
    const element = resultRef.current
    if (element && (!active || active === document.body || element.contains(active))) element.focus()
  }, [status])

  // Remove the query string from the address bar straight away so the token does not stay visible in the
  // URL, browser history or a shared screenshot. `replace` swaps the current history entry.
  useEffect(() => {
    if (location.search) navigate({ pathname: location.pathname, search: '' }, { replace: true })
  }, [location.pathname, location.search, navigate])

  useEffect(() => {
    if (!token) return undefined
    // StrictMode runs this effect, cleans it up and runs it again. Both runs share one request
    // (see verifyEmailOnce), and only the run that is still mounted updates the screen.
    let cancelled = false
    verifyEmailOnce(token).then(
      () => {
        // Refresh the in-memory profile when signed in. The result of that refresh is separate: a failed
        // refresh never changes the outcome of the verification. Dispatching twice is harmless because
        // fetchCurrentUser skips a request that is already running.
        if (selectIsAuthenticated(store.getState())) store.dispatch(fetchCurrentUser({ force: true }))
        if (!cancelled) setStatus('success')
      },
      async error => {
        let next = error?.status === 400 ? 'invalid' : 'error'
        if (next === 'invalid' && selectIsAuthenticated(store.getState())) {
          // A rejected link does not mean "already verified". Only the signed-in user's own /me data can say so.
          // force: an already-loaded profile may be out of date (verified elsewhere), so ask the server again.
          await store.dispatch(fetchCurrentUser({ force: true }))
          await profileSettled(store)
          if (store.getState().auth.user?.emailVerified === true) next = 'alreadyVerified'
        }
        if (!cancelled) setStatus(next)
      },
    )
    return () => { cancelled = true }
  }, [token, attempt, store])

  function retry() {
    setStatus('loading')
    setAttempt(count => count + 1)
  }

  const { title, description } = CONTENT[status]
  const showDashboardLink = (status === 'success' && authenticated) || status === 'alreadyVerified'
  const showSignInLink = !authenticated && (status === 'success' || status === 'invalid' || status === 'missing')
  const footer = authenticated
    ? <>Back to the <Link to="/">dashboard</Link></>
    : <>Back to <Link to="/login">sign in</Link></>

  return <AuthLayout title={title} description={description} footer={footer}>
    <div className="auth-form verify-result" ref={resultRef} tabIndex={-1} role="group" aria-label="Verification result">
      {/* Both live regions stay mounted and only their text changes. Progress and success are polite;
          problems are assertive. */}
      <div className="auth-live" role="status">
        {status === 'loading' && <p className="auth-notice">Verifying…</p>}
        {status === 'success' && <p className="auth-notice success">Your email address has been verified.</p>}
        {status === 'success' && !authenticated && <p className="auth-notice">Sign in to continue to your workspace.</p>}
      </div>
      <div className="auth-live" role="alert">
        {/* A 400 does not say which case it is, so this does not claim the account is unverified. */}
        {status === 'invalid' && <p className="auth-notice error">{authenticated
          ? 'You can request a new verification link from your dashboard.'
          : 'If you have already verified your email, you can sign in. Otherwise, sign in to request a new verification link.'}</p>}
        {status === 'missing' && <p className="auth-notice error">No verification token was found. Open the link from your verification email again.</p>}
        {status === 'error' && <p className="auth-notice error">Something went wrong. Your link may still be valid.</p>}
      </div>
      {showDashboardLink && <Link className="auth-submit" to="/">Go to dashboard</Link>}
      {showSignInLink && <Link className="auth-submit" to="/login">Sign in</Link>}
      {status === 'error' && <button className="auth-submit" type="button" onClick={retry}>Try again</button>}
    </div>
  </AuthLayout>
}
