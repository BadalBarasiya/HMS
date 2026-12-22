import { NavLink } from 'react-router-dom'
import { Building2, X } from 'lucide-react'
import { navigation } from '../data/navigation'

export default function Sidebar({ open, onClose }) {
  return (
    <>
      {open && <button className="sidebar-backdrop" aria-label="Close navigation" onClick={onClose} />}
      <aside className={'sidebar ' + (open ? 'sidebar-open' : '')}>
        <div className="brand">
          <span className="brand-mark"><Building2 size={25} strokeWidth={2.2} /></span>
          <div><strong>Stayline</strong><span>Hotel Management</span></div>
          <button className="mobile-close" onClick={onClose} aria-label="Close navigation"><X size={20} /></button>
        </div>
        <nav aria-label="Main navigation" className="side-navigation">
          {navigation.map(group => (
            <div className="nav-group" key={group.label}>
              <div className="nav-label">{group.label}</div>
              {group.items.map(({ label, path, icon: Icon }) => (
                <NavLink key={path} to={path} end={path === '/'} onClick={onClose}
                  className={({ isActive }) => 'side-link ' + (isActive ? 'active' : '')}>
                  <Icon size={19} strokeWidth={1.8} /><span>{label}</span>
                </NavLink>
              ))}
            </div>
          ))}
        </nav>
        <div className="sidebar-footer"><span className="workspace-mark"><Building2 size={17} /></span>
          <div><strong>Hotel workspace</strong><span>Management console</span></div>
        </div>
      </aside>
    </>
  )
}
