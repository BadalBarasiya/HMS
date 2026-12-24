import { useState } from 'react'
import { Link, useLocation, useNavigate } from 'react-router-dom'
import { useDispatch } from 'react-redux'
import { Bell, ChevronDown, ChevronRight, Menu, UserRound } from 'lucide-react'
import { navigation } from '../data/navigation'
import { signedOut } from '../store/authSlice'
import OrganizationSwitcher from './OrganizationSwitcher'

export default function Header({ onMenu }) {
  const { pathname } = useLocation()
  const dispatch = useDispatch()
  const navigate = useNavigate()
  const page = navigation.flatMap(group => group.items).find(item => item.path === pathname)
  const [menu, setMenu] = useState('')
  const toggle = name => setMenu(current => current === name ? '' : name)
  function signOut() {
    dispatch(signedOut())
    navigate('/login', { replace: true })
  }
  return (
    <header className="topbar">
      <div className="breadcrumb">
        <button className="menu-button" onClick={onMenu} aria-label="Open navigation"><Menu size={22} /></button>
        <span className="breadcrumb-root">Workspace</span><ChevronRight size={15} />
        <strong>{page?.label || 'Page'}</strong>
      </div>
      <div className="header-actions">
        <OrganizationSwitcher />
        <div className="popover-wrap">
          <button className="icon-button" aria-label="Notifications" aria-expanded={menu === 'notifications'} onClick={() => toggle('notifications')}><Bell size={20} /></button>
          {menu === 'notifications' && <div className="popover"><strong>Notifications</strong><p>No notifications to display.</p></div>}
        </div>
        <span className="header-divider" />
        <div className="popover-wrap">
          <button className="profile-button" aria-expanded={menu === 'profile'} onClick={() => toggle('profile')}>
            <span className="avatar"><UserRound size={19} /></span><span className="profile-label">Workspace</span><ChevronDown size={15} />
          </button>
          {menu === 'profile' && <div className="popover"><strong>Workspace profile</strong><p>Profile details are not connected.</p>
            <Link to="/settings" onClick={() => setMenu('')}>Workspace settings</Link>
            <button type="button" className="signout-button" onClick={signOut}>Sign out</button></div>}
        </div>
      </div>
    </header>
  )
}
