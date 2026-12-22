import { useRef, useState } from 'react'
import { Link, useLocation, useNavigate } from 'react-router-dom'
import { useDispatch, useSelector } from 'react-redux'
import { ArrowRight } from 'lucide-react'
import AuthLayout from '../components/AuthLayout'
import AuthField from '../components/AuthField'
import { loginRequest } from '../auth/authApi'
import { signedIn } from '../store/authSlice'

export default function LoginPage() {
  const location = useLocation()
  const navigate = useNavigate()
  const dispatch = useDispatch()
  const sessionNotice = useSelector(state => state.auth.notice)
  const registered = Boolean(location.state?.registered)
  const from = location.state?.from
  const destination = from?.pathname ? from.pathname + (from.search || '') : '/'

  const [values, setValues] = useState({ email: location.state?.email || '', password: '' })
  const [errors, setErrors] = useState({})
  const [formError, setFormError] = useState('')
  const [submitting, setSubmitting] = useState(false)
  // A ref blocks a second submit in the same tick, before React re-renders the disabled button.
  const inFlight = useRef(false)

  function change(field, value) {
    setValues(current => ({ ...current, [field]: value }))
    setErrors(current => ({ ...current, [field]: '' }))
    setFormError('')
  }

  async function submit(event) {
    event.preventDefault()
    if (inFlight.current) return
    const next = {}
    if (!values.email.trim()) next.email = 'Email is required.'
    else if (!/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(values.email.trim())) next.email = 'Enter a valid email address.'
    if (!values.password) next.password = 'Password is required.'
    setErrors(next)
    if (Object.keys(next).length > 0) return

    inFlight.current = true
    setSubmitting(true)
    setFormError('')
    try {
      const data = await loginRequest({ email: values.email.trim(), password: values.password })
      if (!data?.accessToken) throw new Error('Unexpected response from the server.')
      dispatch(signedIn(data))
      navigate(destination, { replace: true, state: { notice: 'Login successful. Welcome back!' } })
    } catch (err) {
      // On the login endpoint a 401 always means the credentials were not accepted.
      setFormError(err.status === 401 ? 'Invalid email or password.' : err.message)
      inFlight.current = false
      setSubmitting(false)
    }
  }

  return <AuthLayout title="Welcome back" description="Sign in to your hotel management workspace."
    footer={<>New to Stayline? <Link to="/register">Create an account</Link></>}>
    <form className="auth-form" onSubmit={submit} noValidate aria-busy={submitting}>
      {registered && <p className="auth-notice success" role="status">Account created successfully. Please sign in.</p>}
      {sessionNotice && <p className="auth-notice" role="status">{sessionNotice}</p>}
      <AuthField id="login-email" label="Email address" type="email" autoComplete="email" placeholder="you@example.com"
        value={values.email} onChange={event => change('email', event.target.value)} error={errors.email} disabled={submitting} />
      <AuthField id="login-password" label="Password" type="password" autoComplete="current-password" placeholder="Enter your password"
        value={values.password} onChange={event => change('password', event.target.value)} error={errors.password} disabled={submitting} />
      <button className="auth-submit" type="submit" disabled={submitting}>
        {submitting ? 'Signing in…' : <>Login <ArrowRight size={18} /></>}
      </button>
      {formError && <p className="auth-notice error" role="alert">{formError}</p>}
    </form>
  </AuthLayout>
}
