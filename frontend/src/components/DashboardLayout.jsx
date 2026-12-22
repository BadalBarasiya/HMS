import { useState } from 'react'
import { Outlet } from 'react-router-dom'
import Sidebar from './Sidebar'
import Header from './Header'

export default function DashboardLayout() {
  const [open, setOpen] = useState(false)
  return <div className="app-shell">
    <Sidebar open={open} onClose={() => setOpen(false)} />
    <div className="main-shell">
      <Header onMenu={() => setOpen(true)} />
      <main className="page-content"><Outlet /></main>
    </div>
  </div>
}
