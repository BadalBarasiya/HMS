import { useEffect, useRef, useState } from 'react'
import { X } from 'lucide-react'
import { formatRole } from './formatters'
import { validateInvite } from './inviteForm'
import './MembershipUi.css'

export default function InviteMemberDialog({ roles = [], onClose, onSubmit, busy = false, error = '' }) {
  const dialog = useRef(null)
  const emailInput = useRef(null)
  const roleInput = useRef(null)
  const [email, setEmail] = useState('')
  const [role, setRole] = useState('')
  const [errors, setErrors] = useState({})
  const roleOptions = Array.isArray(roles) ? roles : []

  useEffect(() => {
    const element = dialog.current
    const opener = document.activeElement
    element.showModal()
    emailInput.current?.focus()
    return () => {
      element.close()
      if (opener?.isConnected && typeof opener.focus === 'function') opener.focus()
    }
  }, [])

  function submit(event) {
    event.preventDefault()
    if (busy) return
    const next = validateInvite(email, role, roleOptions)
    setErrors(next)
    if (next.email) emailInput.current?.focus()
    else if (next.role) roleInput.current?.focus()
    else onSubmit?.({ email: email.trim(), role })
  }

  return <dialog ref={dialog} className="member-dialog" aria-labelledby="invite-dialog-title"
    onCancel={event => { event.preventDefault(); if (!busy) onClose() }}>
    <div className="member-dialog-heading"><div><h2 id="invite-dialog-title">Invite a member</h2>
      <p>Enter the email address and select a role.</p></div>
      <button type="button" className="member-dialog-close" aria-label="Close dialog" disabled={busy} onClick={onClose}><X size={19} /></button>
    </div>
    <form className="member-dialog-form" onSubmit={submit} noValidate>
      <label>Email address<input ref={emailInput} type="email" required disabled={busy} value={email}
        aria-invalid={Boolean(errors.email)} aria-describedby={errors.email ? 'invite-email-error' : undefined}
        onChange={event => { setEmail(event.target.value); setErrors(current => ({ ...current, email: '' })) }}
        placeholder="name@example.com" /></label>
      {errors.email && <p id="invite-email-error" className="member-dialog-error" role="alert">{errors.email}</p>}
      <label>Organization role<select ref={roleInput} required disabled={busy} value={role}
        aria-invalid={Boolean(errors.role)} aria-describedby={errors.role ? 'invite-role-error' : undefined}
        onChange={event => { setRole(event.target.value); setErrors(current => ({ ...current, role: '' })) }}>
        <option value="">Select a role</option>
        {roleOptions.map(item => <option key={item} value={item}>{formatRole(item)}</option>)}
      </select></label>
      {errors.role && <p id="invite-role-error" className="member-dialog-error" role="alert">{errors.role}</p>}
      {error && <p className="member-dialog-error" role="alert">{error}</p>}
      <div className="member-dialog-actions">
        <button type="button" className="member-secondary" disabled={busy} onClick={onClose}>Cancel</button>
        <button type="submit" className="member-primary" disabled={busy || !roleOptions.length}>{busy ? 'Sending…' : 'Send invitation'}</button>
      </div>
    </form>
  </dialog>
}
