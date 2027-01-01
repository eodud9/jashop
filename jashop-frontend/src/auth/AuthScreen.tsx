import { useEffect, useRef, useState, useSyncExternalStore } from 'react'
import type { FormEvent } from 'react'
import { ArrowRight, CircleCheck, Eye, EyeOff, LockKeyhole, Mail, UserRound } from 'lucide-react'
import { ApiError, login, signup } from '../api'
import type { User } from '../api'
import { Button, Card, Feedback, Field, StatusBadge } from '../ui/components'
import './auth.css'

const subscribe = (listener: () => void) => {
  window.addEventListener('hashchange', listener)
  return () => window.removeEventListener('hashchange', listener)
}
const currentHash = () => window.location.hash

export function AuthScreen({ onAuthenticated }: { onAuthenticated: (user: User) => void }) {
  const hash = useSyncExternalStore(subscribe, currentHash)
  const [registeredEmail, setRegisteredEmail] = useState('')
  const registration = hash === '#/signup'
  const complete = hash === '#/signup/complete' && Boolean(registeredEmail)
  const heading = useRef<HTMLHeadingElement>(null)

  useEffect(() => {
    if (complete) heading.current?.focus()
  }, [complete])

  return <div className="auth-layout">
    <header className="auth-header">
      <div className="auth-header-inner">
        <a className="auth-wordmark" href="#/login" aria-label="JaShop 로그인">jashop.</a>
        <p>매장 운영과 직원 협업</p>
      </div>
    </header>
    <main className="auth-main">
      <Card className="auth-card">
        {complete
          ? <section className="auth-complete" aria-labelledby="auth-heading">
            <CircleCheck className="auth-complete-icon" size={32} aria-hidden="true" />
            <StatusBadge tone="pending">승인 대기</StatusBadge>
            <h1 ref={heading} tabIndex={-1} id="auth-heading">가입 요청을 보냈습니다</h1>
            <Feedback tone="success">총괄 매니저가 계정을 승인하면 로그인할 수 있습니다.</Feedback>
            <a className="ui-button ui-button--primary auth-submit" href="#/login">로그인으로 돌아가기 <ArrowRight size={18} aria-hidden="true" /></a>
          </section>
          : <AuthForm key={registration ? 'signup' : 'login'} registration={registration}
              registeredEmail={registeredEmail} onAuthenticated={onAuthenticated}
              onRegistered={email => { setRegisteredEmail(email); window.location.replace('#/signup/complete') }} />}
      </Card>
    </main>
  </div>
}

type AuthFormProps = {
  registration: boolean
  registeredEmail: string
  onAuthenticated: (user: User) => void
  onRegistered: (email: string) => void
}

function AuthForm({ registration, registeredEmail, onAuthenticated, onRegistered }: AuthFormProps) {
  const [pending, setPending] = useState(false)
  const [error, setError] = useState('')
  const [fieldErrors, setFieldErrors] = useState<Record<string, string>>({})
  const [showPassword, setShowPassword] = useState(false)
  const [showConfirmation, setShowConfirmation] = useState(false)
  const inFlight = useRef(false)

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (inFlight.current) return
    const data = new FormData(event.currentTarget)
    const email = String(data.get('email')).trim()
    const password = String(data.get('password'))
    const name = String(data.get('name') ?? '').trim()
    const validation: Record<string, string> = {}

    if (registration && !name) validation.name = '이름을 입력해 주세요.'
    if (registration && password.length < 8) validation.password = '비밀번호는 8자 이상 입력해 주세요.'
    if (new TextEncoder().encode(password).length > 72) validation.password = '비밀번호는 UTF-8 기준 72바이트까지 입력할 수 있습니다.'
    if (registration && password !== data.get('confirmation')) validation.confirmation = '비밀번호가 일치하지 않습니다.'
    setError('')
    setFieldErrors(validation)
    const firstInvalid = Object.keys(validation)[0]
    if (firstInvalid) {
      document.getElementById('auth-' + firstInvalid)?.focus()
      return
    }

    inFlight.current = true
    setPending(true)
    try {
      if (registration) {
        const account = await signup({ name, email, password })
        onRegistered(account.email)
      } else {
        onAuthenticated(await login(email, password))
      }
    } catch (failure) {
      if (failure instanceof ApiError) {
        setFieldErrors(failure.fields)
        setError(failure.message)
      } else {
        setError('서버에 연결할 수 없습니다. 잠시 후 다시 시도해 주세요.')
      }
    } finally {
      inFlight.current = false
      setPending(false)
    }
  }

  const showToggle = (shown: boolean, onToggle: () => void, fieldName: string) => {
    const Icon = shown ? EyeOff : Eye
    return <button type="button" className="auth-visibility" onClick={onToggle}
      aria-label={fieldName + (shown ? ' 숨기기' : ' 보기')}><Icon size={19} aria-hidden="true" /></button>
  }

  return <section aria-labelledby="auth-heading">
    <h1 id="auth-heading">{registration ? '회원가입' : '로그인'}</h1>
    <p className="auth-description">{registration ? '계정을 신청하면 총괄 매니저가 가입을 검토합니다.' : '이메일과 비밀번호를 입력해 주세요.'}</p>

    {error && <Feedback tone="error">{error}</Feedback>}
    <form className="auth-form" onSubmit={submit}>
      <fieldset disabled={pending}>
        {registration && <Field id="auth-name" name="name" label="이름" placeholder="이름 입력"
          autoComplete="name" required maxLength={100} error={fieldErrors.name} icon={<UserRound size={19} />} />}
        <Field id="auth-email" name="email" label="이메일" type="email" placeholder="name@example.com"
          autoComplete="username" required maxLength={254} defaultValue={registration ? undefined : registeredEmail}
          error={fieldErrors.email} icon={<Mail size={19} />} />
        <Field id="auth-password" name="password" label="비밀번호" type={showPassword ? 'text' : 'password'}
          placeholder="비밀번호 입력" autoComplete={registration ? 'new-password' : 'current-password'}
          required maxLength={72} hint={registration ? '8~72자 · UTF-8 최대 72바이트' : undefined}
          error={fieldErrors.password} icon={<LockKeyhole size={19} />}
          accessory={showToggle(showPassword, () => setShowPassword(!showPassword), '비밀번호')} />
        {registration && <Field id="auth-confirmation" name="confirmation" label="비밀번호 확인"
          type={showConfirmation ? 'text' : 'password'} placeholder="비밀번호 다시 입력" autoComplete="new-password"
          required maxLength={72} error={fieldErrors.confirmation} icon={<LockKeyhole size={19} />}
          accessory={showToggle(showConfirmation, () => setShowConfirmation(!showConfirmation), '확인 비밀번호')} />}
      </fieldset>
      <Button type="submit" pending={pending} pendingLabel={registration ? '가입 요청 중' : '로그인 중'} className="auth-submit">
        {registration ? '가입 요청' : '로그인'}<ArrowRight size={18} aria-hidden="true" />
      </Button>
    </form>
    <p className="auth-alternate">
      {registration ? '이미 계정이 있나요?' : '처음 사용하시나요?'}
      {' '}<a href={registration ? '#/login' : '#/signup'} aria-disabled={pending || undefined}
        onClick={event => { if (pending) event.preventDefault() }}>{registration ? '로그인' : '회원가입'}</a>
    </p>
  </section>
}
