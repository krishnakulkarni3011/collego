import { useState } from 'react'
import { useNavigate } from 'react-router-dom'
import { motion, AnimatePresence } from 'framer-motion'
import {
  GraduationCap, CaretRight as ChevronRight, CaretLeft as ChevronLeft, Eye, EyeSlash as EyeOff, Envelope as Mail, Lock, WarningCircle as AlertCircle, CheckCircle as CheckCircle2, Shield, BookOpen, ArrowsClockwise as RefreshCw, IdentificationCard as IdCard, Question as HelpCircle
} from '@phosphor-icons/react'
import { authService } from '../services/authService'
import { cn } from '../lib/utils'
import { Button } from '../components/ui/button'
import heroBanner from '../assets/brand/campus-reimagined-hero.png'

const ROLES = [
  {
    id: 'STUDENT',
    label: 'Student',
    description: 'Login with USN',
    icon: GraduationCap,
    card: 'bg-gradient-to-br from-emerald-500 to-teal-600 shadow-emerald-500/25',
    ring: 'ring-emerald-300',
    text: 'text-emerald-600',
    iconBg: 'bg-emerald-50',
    iconColor: 'text-emerald-600',
    badgeColor: 'bg-emerald-500',
    placeholder: 'Enter your USN (e.g., 2BA23CS001)'
  },
  {
    id: 'FACULTY',
    label: 'Faculty',
    description: 'Manage courses & students',
    icon: BookOpen,
    card: 'bg-gradient-to-br from-blue-600 to-cyan-600 shadow-blue-500/25',
    ring: 'ring-blue-300',
    text: 'text-blue-600',
    iconBg: 'bg-blue-50',
    iconColor: 'text-blue-600',
    badgeColor: 'bg-blue-500',
    placeholder: 'Enter your email'
  },
  {
    id: 'ADMIN',
    label: 'Admin',
    description: 'System administration',
    icon: Shield,
    card: 'bg-gradient-to-br from-amber-500 to-orange-600 shadow-amber-500/25',
    ring: 'ring-amber-300',
    text: 'text-amber-600',
    iconBg: 'bg-amber-50',
    iconColor: 'text-amber-600',
    badgeColor: 'bg-amber-500',
    placeholder: 'Enter your email'
  },
]

export default function Login() {
  const [step, setStep] = useState('role')
  const [selectedRole, setSelectedRole] = useState(null)
  const [username, setUsername] = useState('')
  const [password, setPassword] = useState('')
  const [showPass, setShowPass] = useState(false)
  const [error, setError] = useState('')
  const [loading, setLoading] = useState(false)
  const [forgotStep, setForgotStep] = useState('email')
  const [forgotIdentifier, setForgotIdentifier] = useState('')
  const navigate = useNavigate()

  const activeRole = ROLES.find(r => r.id === selectedRole)

  const handleRoleContinue = () => {
    if (!selectedRole) { setError('Please select your role to continue.'); return }
    setError('')
    setStep('credentials')
  }

  const handleSubmit = async (e) => {
    e.preventDefault()
    setError('')
    setLoading(true)
    try {
      const data = await authService.login(username, password)
      const rawRole = data?.role || data?.data?.role || data?.userRole || data?.user?.role || authService.getRole() || ''
      const returnedRole = String(rawRole).toUpperCase().replace(/^ROLE_/, '')
      const normalizedSelected = String(selectedRole || '').toUpperCase().replace(/^ROLE_/, '')

      if (returnedRole && normalizedSelected && returnedRole !== normalizedSelected) {
        authService.clearTokens()
        const selectedLabel = ROLES.find(r => r.id === normalizedSelected)?.label || normalizedSelected
        const returnedLabel = ROLES.find(r => r.id === returnedRole)?.label || returnedRole || 'another role'
        setError(`This account is registered as a ${returnedLabel}, not a ${selectedLabel}. Please go back and select the correct role.`)
        return
      }

      const active = returnedRole || normalizedSelected
      if (active === 'STUDENT') navigate('/student')
      else if (active === 'FACULTY') navigate('/faculty')
      else if (active === 'ADMIN') navigate('/admin')
      else navigate('/')
    } catch (err) {
      setError(err.response?.data?.message || 'Invalid username/USN or password.')
    } finally {
      setLoading(false)
    }
  }

  const openForgotPassword = () => {
    setError('')
    setForgotStep('email')
    if (username.trim()) setForgotIdentifier(username.trim())
    setStep('forgot')
  }

  const handleForgotPassword = async (e) => {
    e.preventDefault()
    setError('')
    setLoading(true)
    try {
      await authService.forgotPassword(forgotIdentifier.trim())
      setForgotStep('success')
    } catch (err) {
      setError(err.response?.data?.message || 'Failed to send reset link')
    } finally {
      setLoading(false)
    }
  }

  const progress = step === 'role' ? 50 : 100

  return (
    <div className="min-h-screen relative flex items-center justify-center overflow-hidden px-4 py-10">
      <div className="absolute inset-0 bg-cover bg-center bg-no-repeat" style={{ backgroundImage: `url(${heroBanner})` }} />

      {/* Centered sign-in */}
      <main className="relative z-10 w-full flex justify-center">
        <div className="w-full max-w-[440px]">
          <motion.div
            initial={{ opacity: 0, y: 20, scale: 0.98 }}
            animate={{ opacity: 1, y: 0, scale: 1 }}
            transition={{ duration: 0.5 }}
            className="login-card relative rounded-[2rem] overflow-hidden bg-white border border-white/60 shadow-2xl shadow-slate-900/5"
          >
            <div className="h-1 bg-slate-100">
              <motion.div
                className="h-full rounded-r-full"
                animate={{ width: `${progress}%` }}
                transition={{ duration: 0.5, ease: 'easeInOut' }}
                style={{ background: 'linear-gradient(90deg, #2563eb, #0d9488, #f59e0b)' }}
              />
            </div>

            <div className="p-8 lg:p-10">
              <AnimatePresence mode="wait">

                {/* STEP 1: Role Selection */}
                {step === 'role' && (
                  <motion.div
                    key="role"
                    initial={{ opacity: 0, x: 20 }}
                    animate={{ opacity: 1, x: 0 }}
                    exit={{ opacity: 0, x: -20 }}
                    transition={{ duration: 0.25 }}
                  >
                    <div className="mb-8">
                      <h2 className="text-2xl xl:text-3xl font-extrabold text-slate-900 mb-1">Welcome back</h2>
                      <p className="text-slate-400 text-sm">Select your role to sign in to Collego</p>
                    </div>

                    <div className="grid grid-cols-3 gap-3 mb-8">
                      {ROLES.map(role => {
                        const Icon = role.icon
                        const isActive = selectedRole === role.id
                        return (
                          <motion.button
                            key={role.id}
                            id={`role-${role.id.toLowerCase()}`}
                            onClick={() => { setSelectedRole(role.id); setError(''); setUsername(''); setPassword('') }}
                            whileHover={{ y: -4 }}
                            whileTap={{ scale: 0.97 }}
                            className={cn(
                              'relative flex flex-col items-center gap-2.5 p-4 rounded-2xl text-white shadow-lg transition-all duration-300 focus:outline-none focus-visible:ring-4 focus-visible:ring-offset-2 overflow-hidden',
                              role.card,
                              isActive
                                ? cn('ring-4 ring-offset-2 scale-[1.02] shadow-xl', role.ring)
                                : 'opacity-95 hover:opacity-100 hover:shadow-xl'
                            )}
                          >
                            <span className="pointer-events-none absolute -right-8 -top-8 h-20 w-20 rounded-full bg-white/15" />
                            {isActive && (
                              <motion.span
                                layoutId="roleCheck"
                                className="absolute right-2 top-2 flex h-5 w-5 items-center justify-center rounded-full bg-white text-slate-900 shadow"
                                initial={{ scale: 0 }}
                                animate={{ scale: 1 }}
                              >
                                <CheckCircle2 size={12} weight="fill" />
                              </motion.span>
                            )}
                            <span className="relative flex h-11 w-11 items-center justify-center rounded-2xl bg-white/20 ring-1 ring-white/30">
                              <Icon size={22} weight="duotone" className="text-white" />
                            </span>
                            <span className="relative text-center">
                              <span className="block text-sm font-bold tracking-tight text-white">{role.label}</span>
                              <span className="mt-0.5 block text-[9px] leading-tight text-white/80">{role.description}</span>
                            </span>
                          </motion.button>
                        )
                      })}
                    </div>

                    {error && (
                      <motion.div
                        initial={{ opacity: 0, y: -8 }}
                        animate={{ opacity: 1, y: 0 }}
                        className="flex items-center gap-2.5 bg-red-50 border border-red-200 text-red-600 px-4 py-3 rounded-xl text-sm mb-6"
                      >
                        <AlertCircle size={14} className="shrink-0" />
                        {error}
                      </motion.div>
                    )}

                    <button
                      id="btn-continue-role"
                      onClick={handleRoleContinue}
                      className="login-primary w-full flex items-center justify-center gap-1.5 py-3.5 rounded-xl font-semibold text-white transition-all active:scale-[0.98]"
                    >
                      Continue
                      <ChevronRight size={16} />
                    </button>
                  </motion.div>
                )}

                {/* STEP 2: Credentials / Forgot password */}
                {(step === 'credentials' || step === 'forgot') && (
                  <motion.div
                    key={step}
                    initial={{ opacity: 0, x: 20 }}
                    animate={{ opacity: 1, x: 0 }}
                    exit={{ opacity: 0, x: -20 }}
                    transition={{ duration: 0.25 }}
                  >
                    <div className="flex items-center gap-3 mb-8">
                      <button
                        id="btn-back-to-role"
                        onClick={() => { setStep('role'); setError(''); setUsername(''); setPassword('') }}
                        className="p-2 rounded-xl text-slate-400 hover:text-slate-700 hover:bg-slate-50 transition-all"
                      >
                        <ChevronLeft size={16} />
                      </button>
                      {activeRole && (
                        <div className={cn(
                          'flex items-center gap-2 px-3 py-1.5 rounded-xl text-[10px] font-semibold border',
                          activeRole.iconBg, activeRole.iconBg.replace('bg-', 'border-'), activeRole.text
                        )}>
                          <activeRole.icon size={12} />
                          Signing in as {activeRole.label}
                        </div>
                      )}
                    </div>

                    {step === 'credentials' && (
                      <>
                    <div className="mb-7">
                      <h2 className="text-2xl xl:text-3xl font-extrabold text-slate-900 mb-1">Sign in</h2>
                      <p className="text-slate-400 text-sm">Enter your credentials to access your portal</p>
                    </div>

                    <form onSubmit={handleSubmit} className="space-y-4">
                      <div>
                        <label htmlFor="login-username" className="block text-[10px] font-semibold text-slate-400 uppercase tracking-wider mb-2">
                          {activeRole?.id === 'STUDENT' ? 'University Serial Number (USN)' : 'Email Address'}
                        </label>
                        <div className="relative">
                          {activeRole?.id === 'STUDENT' ? (
                            <IdCard size={14} className="absolute left-3 top-1/2 -translate-y-1/2 text-slate-400" />
                          ) : (
                            <Mail size={14} className="absolute left-3 top-1/2 -translate-y-1/2 text-slate-400" />
                          )}
                          <input
                            id="login-username"
                            type="text"
                            value={username}
                            onChange={e => setUsername(e.target.value)}
                            className="collego-input"
                            style={{ paddingLeft: '2.5rem' }}
                            placeholder={activeRole?.placeholder || 'you@college.edu'}
                            required
                            autoFocus
                            autoComplete={activeRole?.id === 'STUDENT' ? 'username' : 'email'}
                          />
                        </div>
                        {activeRole?.id === 'STUDENT' && (
                          <p className="text-[10px] text-slate-400 mt-1.5 flex items-center gap-1">
                            <HelpCircle size={11} /> Format: 2BA23CS001 (College + Year + Branch + Number)
                          </p>
                        )}
                      </div>

                      <div>
                        <label htmlFor="login-password" className="block text-[10px] font-semibold text-slate-400 uppercase tracking-wider mb-2">Password</label>
                        <div className="relative">
                          <Lock size={14} className="absolute left-3 top-1/2 -translate-y-1/2 text-slate-400" />
                          <input
                            id="login-password"
                            type={showPass ? 'text' : 'password'}
                            value={password}
                            onChange={e => setPassword(e.target.value)}
                            className="collego-input"
                            style={{ paddingLeft: '2.5rem', paddingRight: '2.5rem' }}
                            placeholder="Enter your password"
                            required
                            autoComplete="current-password"
                          />
                          <button
                            type="button"
                            id="btn-toggle-password"
                            onClick={() => setShowPass(v => !v)}
                            className="absolute right-3 top-1/2 -translate-y-1/2 text-slate-400 hover:text-slate-600 transition-colors p-0"
                          >
                            {showPass ? <EyeOff size={14} /> : <Eye size={14} />}
                          </button>
                        </div>
                      </div>

                      {error && (
                        <motion.div
                          initial={{ opacity: 0, y: -8 }}
                          animate={{ opacity: 1, y: 0 }}
                          className="flex items-start gap-2.5 bg-red-50 border border-red-200 text-red-600 px-4 py-3 rounded-xl text-sm"
                        >
                          <AlertCircle size={14} className="mt-0.5 shrink-0" />
                          <p>{error}</p>
                        </motion.div>
                      )}

                      <div className="flex items-center justify-between mt-3">
                        <button
                          type="button"
                          onClick={openForgotPassword}
                          className="text-xs text-blue-600 hover:text-blue-700 font-medium hover:underline"
                        >
                          Forgot password?
                        </button>
                        {step !== 'forgot' && (
                          <button
                            id="btn-login-submit"
                            type="submit"
                            disabled={loading}
                            className={cn(
                              'login-submit w-auto shrink-0 whitespace-nowrap px-5 py-3 rounded-xl text-sm font-semibold transition-all active:scale-[0.98] disabled:opacity-60 disabled:cursor-not-allowed',
                              activeRole?.id === 'STUDENT'
                                ? 'login-submit-emerald'
                                : activeRole?.id === 'FACULTY'
                                  ? 'login-submit-teal'
                                  : 'login-submit-blue'
                            )}
                          >
                            {loading ? (
                              <span className="flex items-center justify-center gap-2">
                                <svg className="w-4 h-4 animate-spin" viewBox="0 0 24 24" fill="none">
                                  <circle className="opacity-25" cx="12" cy="12" r="10" stroke="currentColor" strokeWidth="4" />
                                  <path className="opacity-75" fill="currentColor" d="M4 12a8 8 0 018-8V0C5.373 0 0 5.373 0 12h4z" />
                                </svg>
                                Signing in...
                              </span>
                            ) : `Sign In as ${activeRole?.label}`}
                          </button>
                        )}
                      </div>
                    </form>
                      </>
                    )}

                    {step === 'forgot' && forgotStep === 'email' && (
                      <motion.div
                        initial={{ opacity: 0, y: 10 }}
                        animate={{ opacity: 1, y: 0 }}
                        className="glass-card p-6 border border-white/60"
                      >
                        <div className="flex items-center justify-between mb-4">
                          <button
                            type="button"
                            onClick={() => { setStep('credentials'); setError('') }}
                            className="text-xs text-slate-400 hover:text-slate-600 flex items-center gap-1"
                          >
                            <ChevronLeft size={14} /> Back
                          </button>
                          <h3 className="text-sm font-semibold text-slate-800">Forgot Password</h3>
                        </div>
                        <p className="text-sm text-slate-500 mb-5">
                          Enter your registered email or, for students, your USN. We'll send the reset link to the email on your account.
                        </p>
                        {error && (
                          <motion.div
                            initial={{ opacity: 0, y: -8 }}
                            animate={{ opacity: 1, y: 0 }}
                            className="flex items-start gap-2.5 bg-red-50 border border-red-200 text-red-600 px-4 py-3 rounded-xl text-sm mb-4"
                          >
                            <AlertCircle size={14} className="mt-0.5 shrink-0" />
                            <p>{error}</p>
                          </motion.div>
                        )}
                        <form onSubmit={handleForgotPassword} className="space-y-3">
                          <div>
                            <label className="block text-[10px] font-semibold text-slate-400 uppercase tracking-wider mb-2">
                              {activeRole?.id === 'STUDENT' ? 'USN or Email Address' : 'Email Address'}
                            </label>
                            <input
                              type="text"
                              value={forgotIdentifier}
                              onChange={e => setForgotIdentifier(e.target.value)}
                              placeholder={activeRole?.id === 'STUDENT' ? 'USN (e.g., 2BA23CS001) or email' : 'you@college.edu'}
                              className="collego-input"
                              required
                              autoFocus
                              autoComplete="username"
                            />
                          </div>
                          <Button variant="gradient" type="submit" className="w-full py-3" disabled={loading || !forgotIdentifier.trim()}>
                            {loading ? (
                              <span className="flex items-center justify-center gap-2"><RefreshCw size={14} className="animate-spin" /> Sending...</span>
                            ) : (
                              <span className="flex items-center justify-center gap-2"><Mail size={14} /> Send Reset Link</span>
                            )}
                          </Button>
                        </form>
                      </motion.div>
                    )}

                    {step === 'forgot' && forgotStep === 'success' && (
                      <motion.div
                        initial={{ opacity: 0, y: 10 }}
                        animate={{ opacity: 1, y: 0 }}
                        className="glass-card p-6 border border-white/60 text-center"
                      >
                        <div className="w-12 h-12 rounded-full bg-emerald-50 flex items-center justify-center mx-auto mb-4">
                          <CheckCircle2 size={24} className="text-emerald-600" />
                        </div>
                        <h3 className="text-sm font-semibold text-slate-800 mb-2">Check your email</h3>
                        <p className="text-sm text-slate-500 mb-4">
                          If an account exists for that email or USN, a reset link has been sent to the email on record. The link expires in 30 minutes and can be used only once.
                        </p>
                        <button
                          onClick={() => { setStep('credentials'); setForgotStep('email'); setForgotIdentifier(''); setError('') }}
                          className="w-full py-3 rounded-xl text-xs text-blue-600 font-medium hover:bg-blue-50 transition-colors border border-slate-300/80 hover:border-blue-300"
                        >
                          Back to Sign In
                        </button>
                      </motion.div>
                    )}

                  </motion.div>
                )}
              </AnimatePresence>
            </div>
          </motion.div>

          <p className="text-center text-slate-400 text-xs mt-8">
            (c) {new Date().getFullYear()} Collego - College ERP
          </p>
        </div>
      </main>
    </div>
  )
}
