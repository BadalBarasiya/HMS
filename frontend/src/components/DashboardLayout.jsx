import { useEffect, useState } from 'react'
import { Outlet, useLocation } from 'react-router-dom'
import { useDispatch, useSelector } from 'react-redux'
import { CheckCircle2, X } from 'lucide-react'
import Sidebar from './Sidebar'
import Header from './Header'
import VerifyEmailBanner from './VerifyEmailBanner'
import { fetchCurrentUser, selectCurrentUser, selectIsAuthenticated, selectUserStatus } from '../store/authSlice'
import { loadOrganizations } from '../store/organizationSlice'

export default function DashboardLayout() {
  const [open, setOpen] = useState(false)
  const location = useLocation()
  const [dismissedNotice, setDismissedNotice] = useState(null)
  const [retrying, setRetrying] = useState(false)
  const dispatch = useDispatch()
  const authenticated = useSelector(selectIsAuthenticated)
  const userStatus = useSelector(selectUserStatus)
  const user = useSelector(selectCurrentUser)
  // Shown while the profile we hold says the email is not verified. There is no user during the first load or
  // after a failed first load, so nothing shows then. A failed refresh keeps the last known profile, so the
  // banner stays. Only a successful /me response with emailVerified true removes it.
  const showVerifyBanner = authenticated && user?.emailVerified === false

  // Load the signed-in user once per session: after a login and after a page refresh both arrive here with
  // status 'idle'. A failed load is not retried automatically (that would loop while the server is down).
  useEffect(() => {
    if (authenticated && userStatus === 'idle') dispatch(fetchCurrentUser())
  }, [authenticated, userStatus, dispatch])

  // Load the user's organizations once their profile (and so their id) is known, and again for another user who
  // signs in later. The remembered selection is per user id, so it cannot be read before that. loadOrganizations
  // skips the request when the list is already loading or loaded for this user, so renders, StrictMode and
  // profile refreshes never cause a second request. A failed load is not retried automatically.
  const userId = user?.id
  useEffect(() => {
    if (authenticated && userId) dispatch(loadOrganizations({ userId }))
  }, [authenticated, userId, dispatch])

  // While the profile we hold says the email is not verified, check /me again whenever this tab becomes
  // visible. This catches a verification done in another tab (each tab has its own session, so this tab
  // would otherwise keep showing the banner). visibilitychange fires once per change, so a tab that stays
  // visible makes no extra requests. A refresh that is already running is skipped by fetchCurrentUser, and
  // the banner goes away only when /me answers with emailVerified true.
  const unverified = authenticated && user?.emailVerified === false
  useEffect(() => {
    if (!unverified) return undefined
    function onVisible() {
      if (document.visibilityState === 'visible') dispatch(fetchCurrentUser({ force: true }))
    }
    document.addEventListener('visibilitychange', onVisible)
    return () => document.removeEventListener('visibilitychange', onVisible)
  }, [unverified, dispatch])

  // The first /me request failed and there is no profile to show. The user retries by clicking: nothing here
  // retries automatically. While a Retry is running the message stays, with a disabled button, so the first
  // automatic load (status 'loading' without a click) never shows an error.
  const profileFailed = authenticated && !user && (userStatus === 'failed' || (userStatus === 'loading' && retrying))
  async function retryProfile() {
    if (retrying) return
    setRetrying(true)
    await dispatch(fetchCurrentUser()) // skipped by the thunk if a request is already running
    setRetrying(false)
  }

  const notice = location.state?.notice
  return <div className="app-shell">
    <Sidebar open={open} onClose={() => setOpen(false)} />
    <div className="main-shell">
      <Header onMenu={() => setOpen(true)} />
      <main className="page-content">
        {showVerifyBanner && <VerifyEmailBanner />}
        {/* The wrapper and the alert region are always mounted; only their content and styling change. */}
        <div className={profileFailed ? 'profile-error' : undefined}>
          <div role="alert">{profileFailed && <p>We could not load your account information. Check your connection and try again.</p>}</div>
          {profileFailed && <button type="button" className="profile-error-button" onClick={retryProfile} disabled={retrying}>
            {retrying ? 'Retrying…' : 'Retry'}
          </button>}
        </div>
        {notice && dismissedNotice !== location.key && <div className="workspace-success" role="status">
          <CheckCircle2 size={19} /><span>{notice}</span>
          <button type="button" aria-label="Dismiss message" onClick={() => setDismissedNotice(location.key)}><X size={17} /></button>
        </div>}
        <Outlet />
      </main>
    </div>
  </div>
}
