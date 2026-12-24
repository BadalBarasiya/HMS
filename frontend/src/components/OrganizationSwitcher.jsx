import { useDispatch, useSelector } from 'react-redux'
import { Building2 } from 'lucide-react'
import {
  organizationSelected, selectOrganizations, selectOrganizationStatus, selectSelectedOrganizationId,
} from '../store/organizationSlice'
import './OrganizationSwitcher.css'

// Shows the selected organization in the header and lets the user switch when they belong to several.
// With one organization it is a plain label; with none (or before the list has loaded) it shows nothing.
export default function OrganizationSwitcher() {
  const dispatch = useDispatch()
  const status = useSelector(selectOrganizationStatus)
  const organizations = useSelector(selectOrganizations)
  const selectedId = useSelector(selectSelectedOrganizationId)
  if (status !== 'loaded' || organizations.length === 0) return null
  if (organizations.length === 1) {
    return <span className="org-switcher"><Building2 size={16} aria-hidden="true" /><span className="org-switcher-name">{organizations[0].name}</span></span>
  }
  return <label className="org-switcher">
    <Building2 size={16} aria-hidden="true" />
    <span className="visually-hidden">Switch organization</span>
    <select value={selectedId || ''} onChange={event => dispatch(organizationSelected(event.target.value))}>
      {organizations.map(organization => <option key={organization.id} value={organization.id}>{organization.name}</option>)}
    </select>
  </label>
}
