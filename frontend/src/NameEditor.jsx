import { useState } from 'react'

export default function NameEditor({ name, onSave }) {
  const [editing, setEditing] = useState(false)
  const [draft, setDraft] = useState(name)
  const [saving, setSaving] = useState(false)
  const [error, setError] = useState('')

  async function submit(event) {
    event.preventDefault()
    setSaving(true)
    setError('')
    try {
      await onSave(draft.trim())
      setEditing(false)
    } catch (err) {
      setError(err.message)
    } finally {
      setSaving(false)
    }
  }

  if (!editing) return <button type="button" onClick={() => { setDraft(name); setError(''); setEditing(true) }}>Edit name</button>
  return (
    <form className="name-editor" onSubmit={submit}>
      <label>Name
        <input required maxLength={160} value={draft} onChange={event => setDraft(event.target.value)} />
      </label>
      <button disabled={saving || !draft.trim()}>Save</button>
      <button type="button" disabled={saving} onClick={() => setEditing(false)}>Cancel</button>
      {error && <p role="alert" className="error">{error}</p>}
    </form>
  )
}
