import { useRef, useState } from 'react'
import { Link, useNavigate } from 'react-router-dom'
import { ArrowRight } from 'lucide-react'
import AuthLayout from '../components/AuthLayout'
import AuthField from '../components/AuthField'
import { registerRequest } from '../auth/authApi'

export default function RegisterPage() {
  const navigate = useNavigate()
  const [values, setValues] = useState({ name: '', email: '', password: '', confirm: '' })
  const [errors, setErrors] = useState({})
  const [formError, setFormError] = useState('')
  const [submitting, setSubmitting] = useState(false)
  // A ref blocks a second submit in the same tick, before React re-renders the disabled button.
  const inFlight = useRef(false)

  function change(field, value) {
    setValues(current => ({ ...current, [field]: value }))
    setErrors(current => ({ ...current, [field]: '', ...(field === 'password' ? { confirm: '' } : {}) }))
    setFormError('')
  }

  async function submit(event) {
    event.preventDefault()
    if (inFlight.current) return
    const next = {}
    if (!values.name.trim()) next.name = 'Full name is required.'
    else if (values.name.trim().length > 160) next.name = 'Name cannot exceed 160 characters.'
    if (!values.email.trim()) next.email = 'Email is required.'
    else if (!/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(values.email.trim())) next.email = 'Enter a valid email address.'
    else if (values.email.trim().length > 255) next.email = 'Email cannot exceed 255 characters.'
    if (!values.password) next.password = 'Password is required.'
    else if (values.password.length < 8) next.password = 'Password must be at least 8 characters.'
    if (!values.confirm) next.confirm = 'Confirm your password.'
    else if (values.confirm !== values.password) next.confirm = 'Passwords do not match.'
    setErrors(next)
    if (Object.keys(next).length > 0) return

    inFlight.current = true
    setSubmitting(true)
    setFormError('')
    try {
      const email = values.email.trim()
      await registerRequest({ name: values.name.trim(), email, password: values.password })
      // Registration returns no token, so the user signs in next. Only the email is passed along.
      navigate('/login', { replace: true, state: { registered: true, email } })
    } catch (err) {
      if (err.status === 409) setErrors({ email: err.message })
      else setFormError(err.message)
      inFlight.current = false
      setSubmitting(false)
    }
  }

  return <AuthLayout title="Create an account" description="Enter your details to get started with Stayline."
    footer={<>Already have an account? <Link to="/login">Back to login</Link></>}>
    <form className="auth-form" onSubmit={submit} noValidate aria-busy={submitting}>
      <AuthField id="register-name" label="Full name" autoComplete="name" placeholder="Your full name"
        value={values.name} onChange={event => change('name', event.target.value)} error={errors.name} disabled={submitting} />
      <AuthField id="register-email" label="Email address" type="email" autoComplete="email" placeholder="you@example.com"
        value={values.email} onChange={event => change('email', event.target.value)} error={errors.email} disabled={submitting} />
      <AuthField id="register-password" label="Password" type="password" autoComplete="new-password" placeholder="At least 8 characters"
        value={values.password} onChange={event => change('password', event.target.value)} error={errors.password} disabled={submitting} />
      <AuthField id="register-confirm" label="Confirm password" type="password" autoComplete="new-password" placeholder="Re-enter your password"
        value={values.confirm} onChange={event => change('confirm', event.target.value)} error={errors.confirm} disabled={submitting} />
      <button className="auth-submit" type="submit" disabled={submitting}>
        {submitting ? 'Creating account…' : <>Register <ArrowRight size={18} /></>}
      </button>
      {formError && <p className="auth-notice error" role="alert">{formError}</p>}
    </form>
  </AuthLayout>
}
