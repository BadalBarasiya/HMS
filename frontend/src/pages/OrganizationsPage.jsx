import { useEffect, useState } from 'react'
import { useDispatch, useSelector } from 'react-redux'
import NameEditor from '../NameEditor'
import PageHeader from '../components/PageHeader'
import { request } from '../api'
import OrganizationMembershipSection from '../components/membership/OrganizationMembershipSection'
import { selectCurrentUser } from '../store/authSlice'
import {
  loadOrganizations, organizationAdded, organizationRenamed, organizationSelected,
  selectOrganizationError, selectOrganizations, selectOrganizationStatus, selectSelectedOrganizationId,
} from '../store/organizationSlice'

function OrganizationsPage({ hotelFocus = false }) {
  // The organization list and the selected organization live in the store (see organizationSlice): they are
  // loaded once after sign-in, remembered per user, and shared with the header's organization switcher.
  const dispatch = useDispatch()
  const currentUser = useSelector(selectCurrentUser)
  const organizations = useSelector(selectOrganizations)
  const organizationStatus = useSelector(selectOrganizationStatus)
  const organizationError = useSelector(selectOrganizationError)
  const selected = useSelector(selectSelectedOrganizationId) || ''
  const [hotelState, setHotelState] = useState({ organizationId: '', items: [] })
  const [organizationName, setOrganizationName] = useState('')
  const [hotelName, setHotelName] = useState('')
  // The selection can also change from the header, so an error belongs to the organization it happened in.
  const [pageError, setPageError] = useState({ organizationId: '', message: '' })
  const [busy, setBusy] = useState(false)
  // Hotels are only shown for the organization they were loaded for, so switching never shows stale hotels.
  const hotels = hotelState.organizationId === selected ? hotelState.items : []
  const error = pageError.organizationId === selected ? pageError.message : ''
  const setError = message => setPageError({ organizationId: selected, message })
  const setHotels = update => setHotelState(previous => {
    const current = previous.organizationId === selected ? previous.items : []
    return { organizationId: selected, items: typeof update === 'function' ? update(current) : update }
  })

  useEffect(() => {
    let active = true
    if (selected) request(`/api/organizations/${selected}/hotels`).then(data => {
      if (active) setHotelState({ organizationId: selected, items: data })
    }).catch(err => { if (active) setPageError({ organizationId: selected, message: err.message }) })
    return () => { active = false }
  }, [selected])

  async function create(event, kind) {
    event.preventDefault()
    setError('')
    setBusy(true)
    try {
      const path = kind === 'organization' ? '/api/organizations' : `/api/organizations/${selected}/hotels`
      const data = await request(path, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ name: kind === 'organization' ? organizationName : hotelName }),
      })
      if (kind === 'organization') {
        dispatch(organizationAdded(data)) // joins the list and becomes the selected organization
        setOrganizationName('')
      } else {
        setHotels(previous => [...previous, data])
        setHotelName('')
      }
    } catch (err) {
      setError(err.message)
    } finally {
      setBusy(false)
    }
  }

  async function rename(kind, id, name) {
    const path = kind === 'organization'
      ? `/api/organizations/${id}`
      : `/api/organizations/${selected}/hotels/${id}`
    const updated = await request(path, {
      method: 'PUT',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ name }),
    })
    if (kind === 'organization') {
      dispatch(organizationRenamed(updated))
    } else {
      setHotels(previous => previous.map(hotel => hotel.id === id ? updated : hotel))
    }
  }

  const selectedOrganization = organizations.find(org => org.id === selected)

  async function changeStatus(hotel) {
    setBusy(true)
    setError('')
    try {
      const updated = await request(`/api/organizations/${selected}/hotels/${hotel.id}/status`, {
        method: 'PUT',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ active: !hotel.active }),
      })
      setHotels(previous => previous.map(item => item.id === hotel.id ? updated : item))
    } catch (err) {
      setError(err.message)
    } finally {
      setBusy(false)
    }
  }

  return (
    <div className="workspace">
      <PageHeader title={hotelFocus ? 'Hotel workspace' : 'Organization workspace'}
        description={hotelFocus ? 'Manage hotels within an organization.' : 'Manage organizations and their hotels.'} />
      {error && <p role="alert" className="error">{error}</p>}
      {organizationStatus === 'failed' && <p role="alert" className="error">{organizationError}{' '}
        <button type="button" onClick={() => currentUser?.id && dispatch(loadOrganizations({ userId: currentUser.id, force: true }))}>Try again</button></p>}
      <section>
        <h2>Organizations</h2>
        {!hotelFocus && <form onSubmit={event => create(event, 'organization')}>
          <label>Organization name
            <input required maxLength={160} value={organizationName} onChange={event => setOrganizationName(event.target.value)} />
          </label>
          <button disabled={busy || !organizationName.trim()}>Create organization</button>
        </form>}
        {organizationStatus === 'loaded' && organizations.length === 0 && <p>You do not belong to any organization yet. Create one to get started.</p>}
        <label>Selected organization
          <select disabled={busy} value={selected} onChange={event => dispatch(organizationSelected(event.target.value))}>
            {!selected && <option value="">Select an organization</option>}
            {organizations.map(org => <option key={org.id} value={org.id}>{org.name}</option>)}
          </select>
        </label>
        {!hotelFocus && selectedOrganization && <div className="record">
          <span>{selectedOrganization.name}</span>
          <NameEditor key={selectedOrganization.id} name={selectedOrganization.name}
            onSave={name => rename('organization', selectedOrganization.id, name)} />
        </div>}
      </section>
      {selected && <section>
        <h2>Hotels</h2>
        <form onSubmit={event => create(event, 'hotel')}>
          <label>Hotel name
            <input required maxLength={160} value={hotelName} onChange={event => setHotelName(event.target.value)} />
          </label>
          <button disabled={busy || !hotelName.trim()}>Create hotel</button>
        </form>
        {hotels.length ? <ul>{hotels.map(hotel => <li className="record" key={hotel.id}>
          <span>{hotel.name} · {hotel.active ? 'Active' : 'Inactive'}</span>
          <NameEditor name={hotel.name} onSave={name => rename('hotel', hotel.id, name)} />
          <button type="button" disabled={busy} onClick={() => changeStatus(hotel)}>
            {hotel.active ? 'Deactivate' : 'Activate'}
          </button>
        </li>)}</ul> : <p>No hotels to display.</p>}
      </section>}
      {!hotelFocus && selected && <OrganizationMembershipSection key={selected} organizationId={selected} />}
    </div>
  )
}
export default OrganizationsPage
