import { useEffect, useState } from 'react'
import { Outlet, useLocation } from 'react-router-dom'
import { useDispatch, useSelector } from 'react-redux'
import { CheckCircle2, X } from 'lucide-react'
import Sidebar from './Sidebar'
import Header from './Header'
import { fetchCurrentUser, selectIsAuthenticated, selectUserStatus } from '../store/authSlice'

export default function DashboardLayout() {
  const [open, setOpen] = useState(false)
  const location = useLocation()
  const [dismissedNotice, setDismissedNotice] = useState(null)
  const dispatch = useDispatch()
  const authenticated = useSelector(selectIsAuthenticated)
  const userStatus = useSelector(selectUserStatus)

  // Load the signed-in user once per session: after a login and after a page refresh both arrive here with
  // status 'idle'. A failed load is not retried automatically (that would loop while the server is down).
  useEffect(() => {
    if (authenticated && userStatus === 'idle') dispatch(fetchCurrentUser())
  }, [authenticated, userStatus, dispatch])
  const notice = location.state?.notice
  return <div className="app-shell">
    <Sidebar open={open} onClose={() => setOpen(false)} />
    <div className="main-shell">
      <Header onMenu={() => setOpen(true)} />
      <main className="page-content">
        {notice && dismissedNotice !== location.key && <div className="workspace-success" role="status">
          <CheckCircle2 size={19} /><span>{notice}</span>
          <button type="button" aria-label="Dismiss message" onClick={() => setDismissedNotice(location.key)}><X size={17} /></button>
        </div>}
        <Outlet />
      </main>
    </div>
  </div>
}
