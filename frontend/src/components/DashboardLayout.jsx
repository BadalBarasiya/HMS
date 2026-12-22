import { useState } from 'react'
import { Outlet, useLocation } from 'react-router-dom'
import { CheckCircle2, X } from 'lucide-react'
import Sidebar from './Sidebar'
import Header from './Header'

export default function DashboardLayout() {
  const [open, setOpen] = useState(false)
  const location = useLocation()
  const [dismissedNotice, setDismissedNotice] = useState(null)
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
