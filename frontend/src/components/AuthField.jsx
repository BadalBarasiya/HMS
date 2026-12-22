import { useState } from 'react'
import { Eye, EyeOff } from 'lucide-react'

export default function AuthField({ id, label, type = 'text', value, onChange, error, autoComplete, placeholder, disabled = false }) {
  const [visible, setVisible] = useState(false)
  const password = type === 'password'
  return <div className="auth-field">
    <label htmlFor={id}>{label}</label>
    <div className="auth-input-wrap">
      <input id={id} type={password && visible ? 'text' : type} value={value}
        onChange={onChange} autoComplete={autoComplete} placeholder={placeholder} disabled={disabled}
        aria-invalid={Boolean(error)} aria-describedby={error ? id + '-error' : undefined} required
        className={password ? 'password-input' : ''} />
      {password && <button className="password-toggle" type="button" onClick={() => setVisible(!visible)}
        aria-label={(visible ? 'Hide ' : 'Show ') + label.toLowerCase()} aria-pressed={visible}>
        {visible ? <EyeOff size={19} /> : <Eye size={19} />}
      </button>}
    </div>
    {error && <p className="field-error" id={id + '-error'} role="alert">{error}</p>}
  </div>
}
