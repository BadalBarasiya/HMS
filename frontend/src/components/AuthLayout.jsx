import { Link } from 'react-router-dom'
import { Building2, ArrowLeft } from 'lucide-react'
import './AuthLayout.css'

function HotelIllustration() {
  return <svg className="hotel-illustration" viewBox="0 0 460 235" fill="none" aria-hidden="true">
    <g stroke="currentColor" strokeWidth="1.4" strokeLinejoin="round">
      <path d="M14 211H446M48 211V117L106 95V211M106 211V60L227 24L329 59V211M227 24V211M329 211V104L401 122V211" />
      <path d="M99 63L227 24L336 61L329 67L227 35L106 72Z M41 120L106 95M329 104L409 122L401 128L329 112" />
      <path d="M151 211V177L182 168L209 176V211M182 168V211M240 211V180L271 190V211" />
      {Array.from({ length: 4 }, (_, row) => Array.from({ length: 3 }, (_, col) => {
        const x = 121 + col * 33, y = 78 + row * 24 - col * 9
        return <path key={row + '-' + col} d={`M${x} ${y}l17 -5v15l-17 5z`} />
      }))}
      {Array.from({ length: 4 }, (_, row) => Array.from({ length: 3 }, (_, col) => {
        const x = 240 + col * 28, y = 53 + row * 26 + col * 9
        return <path key={row + '-' + col} d={`M${x} ${y}l15 5v14l-15 -5z`} />
      }))}
      {Array.from({ length: 3 }, (_, row) => <g key={row}>
        <path d={`M62 ${130 + row * 23}l13 -5v13l-13 5z M83 ${122 + row * 23}l13 -5v13l-13 5z`} />
        <path d={`M343 ${119 + row * 24}l15 4v13l-15 -4z M371 ${126 + row * 24}l15 4v13l-15 -4z`} />
      </g>)}
      <path d="M20 211v-22m-8 0 8-18 8 18zm401 22v-27m-10 0 10-22 10 22zM36 218H423" />
    </g>
  </svg>
}

export default function AuthLayout({ title, description, children, footer }) {
  return <main className="auth-layout">
    <aside className="auth-brand-panel">
      <Link to="/" className="auth-brand" aria-label="Stayline dashboard">
        <span className="brand-mark"><Building2 size={25} strokeWidth={2.2} /></span>
        <span><strong>Stayline</strong><small>Hotel Management</small></span>
      </Link>
      <div className="auth-brand-story">
        <span className="auth-eyebrow">Hotel workspace</span>
        <h2>Hospitality, organized.</h2>
        <p>One workspace for your properties and daily hotel operations.</p>
        <HotelIllustration />
      </div>
      <div className="auth-brand-foot">Stayline · Hotel Management</div>
    </aside>
    <div className="auth-form-panel">
      <Link to="/" className="auth-back"><ArrowLeft size={16} /> Back to dashboard</Link>
      <div className="auth-form-content">
        <div className="auth-form-heading"><span className="auth-kicker">STAYLINE WORKSPACE</span>
          <h1>{title}</h1><p>{description}</p>
        </div>
        {children}
        <div className="auth-footer">{footer}</div>
      </div>
    </div>
  </main>
}
