import { useState, type FormEvent } from 'react'
import { ArrowRight, Check, CheckSquare, Eye, EyeOff, LockKeyhole, Sparkles } from 'lucide-react'
import { api, ApiError, storeToken } from '../api'
import type { User } from '../types'

interface AuthScreenProps {
  onAuthenticated: (token: string, user: User) => void
}

export default function AuthScreen({ onAuthenticated }: AuthScreenProps) {
  const [mode, setMode] = useState<'login' | 'register'>('login')
  const [login, setLogin] = useState('')
  const [password, setPassword] = useState('')
  const [showPassword, setShowPassword] = useState(false)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    setError('')
    setBusy(true)
    try {
      if (mode === 'register') await api.register({ login, password })
      const tokenResponse = await api.login({ login, password })
      const user = await api.me(tokenResponse.accessToken)
      storeToken(tokenResponse.accessToken)
      onAuthenticated(tokenResponse.accessToken, user)
    } catch (cause) {
      const message = cause instanceof ApiError ? cause.message : 'Something went wrong. Please try again.'
      setError(message)
    } finally {
      setBusy(false)
    }
  }

  return (
    <main className="auth-shell">
      <section className="auth-showcase">
        <div className="auth-brand">
          <span className="brand-mark"><CheckSquare size={22} strokeWidth={2.6} /></span>
          <span>taskflow</span>
        </div>
        <div className="auth-pitch">
          <span className="eyebrow eyebrow-light"><Sparkles size={14} /> YOUR WORK, IN FLOW</span>
          <h1>Make room for<br /><em>great work.</em></h1>
          <p>One clear place for the tasks that move your team forward. Less clutter, more momentum.</p>
          <div className="auth-benefits">
            <div><span className="benefit-icon"><Check size={15} /></span> See the big picture at a glance</div>
            <div><span className="benefit-icon"><Check size={15} /></span> Keep every task moving</div>
            <div><span className="benefit-icon"><Check size={15} /></span> Stay in sync with your workspace</div>
          </div>
        </div>
        <div className="auth-showcase-foot">A calmer way to get things done.</div>
        <div className="auth-decoration auth-decoration-one" />
        <div className="auth-decoration auth-decoration-two" />
      </section>

      <section className="auth-form-side">
        <div className="auth-form-wrap">
          <div className="mobile-brand auth-brand">
            <span className="brand-mark"><CheckSquare size={22} strokeWidth={2.6} /></span><span>taskflow</span>
          </div>
          <span className="eyebrow">WELCOME TO TASKFLOW</span>
          <h2>{mode === 'login' ? 'Welcome back' : 'Create your account'}</h2>
          <p className="auth-subtitle">{mode === 'login' ? 'Sign in to pick up where you left off.' : 'Start organizing your work in a few seconds.'}</p>

          <div className="auth-tabs" role="tablist" aria-label="Authentication mode">
            <button type="button" className={mode === 'login' ? 'active' : ''} onClick={() => { setMode('login'); setError('') }}>Sign in</button>
            <button type="button" className={mode === 'register' ? 'active' : ''} onClick={() => { setMode('register'); setError('') }}>Create account</button>
          </div>

          <form className="auth-form" onSubmit={submit}>
            <label htmlFor="login">Username</label>
            <input id="login" autoComplete="username" value={login} onChange={(event) => setLogin(event.target.value)} placeholder="e.g. alex_morgan" minLength={3} maxLength={32} pattern="[A-Za-z0-9_]{3,32}" required />
            <div className="field-label-row">
              <label htmlFor="password">Password</label>
              {mode === 'register' && <span className="field-hint">At least 8 characters</span>}
            </div>
            <div className="password-field">
              <LockKeyhole size={17} />
              <input id="password" type={showPassword ? 'text' : 'password'} autoComplete={mode === 'login' ? 'current-password' : 'new-password'} value={password} onChange={(event) => setPassword(event.target.value)} placeholder="Enter your password" minLength={8} maxLength={72} required />
              <button type="button" className="password-toggle" aria-label={showPassword ? 'Hide password' : 'Show password'} onClick={() => setShowPassword(!showPassword)}>{showPassword ? <EyeOff size={17} /> : <Eye size={17} />}</button>
            </div>
            {error && <div className="form-error" role="alert">{error}</div>}
            <button className="button button-primary auth-submit" type="submit" disabled={busy}>
              {busy ? <span className="spinner" /> : <>{mode === 'login' ? 'Sign in' : 'Create account'} <ArrowRight size={17} /></>}
            </button>
          </form>
          <p className="auth-legal">By continuing, you agree to use this workspace responsibly.</p>
        </div>
      </section>
    </main>
  )
}
