import { useEffect, useState } from 'react'
import NameEditor from './NameEditor'
import './App.css'

async function request(path, options) {
  const response = await fetch(path, options)
  if (!response.ok) throw new Error(`Request failed (${response.status})`)
  return response.json()
}

function App() {
  const [organizations, setOrganizations] = useState([])
  const [selected, setSelected] = useState('')
  const [hotels, setHotels] = useState([])
  const [organizationName, setOrganizationName] = useState('')
  const [hotelName, setHotelName] = useState('')
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(false)

  useEffect(() => {
    let active = true
    request('/api/organizations').then(data => {
      if (active) setOrganizations(data)
    }).catch(err => { if (active) setError(err.message) })
    return () => { active = false }
  }, [])

  useEffect(() => {
    let active = true
    if (selected) request(`/api/organizations/${selected}/hotels`).then(data => {
      if (active) setHotels(data)
    }).catch(err => { if (active) setError(err.message) })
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
        setOrganizations(previous => [...previous, data])
        setHotels([])
        setSelected(data.id)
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
      setOrganizations(previous => previous.map(org => org.id === id ? updated : org))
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
    <main className="workspace">
      <header>
        <p className="eyebrow">Hotel Management</p>
        <h1>Organization workspace</h1>
        <p>Manage organizations and their hotels.</p>
      </header>
      {error && <p role="alert" className="error">{error}</p>}
      <section>
        <h2>Organizations</h2>
        <form onSubmit={event => create(event, 'organization')}>
          <label>Organization name
            <input required maxLength={160} value={organizationName} onChange={event => setOrganizationName(event.target.value)} />
          </label>
          <button disabled={busy || !organizationName.trim()}>Create organization</button>
        </form>
        <label>Selected organization
          <select disabled={busy} value={selected} onChange={event => { setHotels([]); setSelected(event.target.value); setError('') }}>
            <option value="">Select an organization</option>
            {organizations.map(org => <option key={org.id} value={org.id}>{org.name}</option>)}
          </select>
        </label>
        {selectedOrganization && <div className="record">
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
    </main>
  )
}
export default App
