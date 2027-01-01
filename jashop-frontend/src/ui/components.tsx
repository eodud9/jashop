import { CircleAlert, CircleCheck, LoaderCircle } from 'lucide-react'
import type { LoadResult } from './useResource'
import type { ButtonHTMLAttributes, InputHTMLAttributes, ReactNode } from 'react'

type ButtonProps = ButtonHTMLAttributes<HTMLButtonElement> & {
  variant?: 'primary' | 'secondary'
  pending?: boolean
  pendingLabel?: string
}

export function Button({ variant = 'primary', pending = false, pendingLabel, children, className = '',
  disabled, type = 'button', ...props }: ButtonProps) {
  return <button {...props} type={type} disabled={disabled || pending} aria-busy={pending || undefined}
    className={`ui-button ui-button--${variant} ${className}`.trim()}>
    {pending && <LoaderCircle size={18} aria-hidden="true" className="ui-spinner" />}
    {pending && pendingLabel ? pendingLabel : children}
  </button>
}

export function Card({ children, className = '' }: { children: ReactNode; className?: string }) {
  return <div className={`ui-card ${className}`.trim()}>{children}</div>
}

type FieldProps = InputHTMLAttributes<HTMLInputElement> & {
  id: string
  label: string
  icon?: ReactNode
  accessory?: ReactNode
  hint?: string
  error?: string
}

export function Field({ id, label, icon, accessory, hint, error, ...props }: FieldProps) {
  const description = [hint && id + '-hint', error && id + '-error'].filter(Boolean).join(' ')
  return <div className="ui-field">
    <label htmlFor={id}>{label}</label>
    <div className="ui-input-wrap" data-invalid={Boolean(error)}>
      {icon && <span className="ui-input-icon" aria-hidden="true">{icon}</span>}
      <input {...props} id={id} aria-invalid={error ? true : undefined} aria-describedby={description || undefined} />
      {accessory}
    </div>
    {hint && <small id={id + '-hint'}>{hint}</small>}
    {error && <small className="ui-field-error" id={id + '-error'}>{error}</small>}
  </div>
}

export function Feedback({ tone, children }: { tone: 'error' | 'success'; children: ReactNode }) {
  const Icon = tone === 'error' ? CircleAlert : CircleCheck
  return <div className={`ui-feedback ui-feedback--${tone}`} role={tone === 'error' ? 'alert' : 'status'}>
    <Icon size={19} aria-hidden="true" />
    <div>{children}</div>
  </div>
}

export function StatusBadge({ children, tone = 'neutral' }: { children: ReactNode; tone?: 'neutral' | 'pending' }) {
  return <span className={`ui-badge ui-badge--${tone}`}>{children}</span>
}


export function DataState({ result, retry, label }: { result: LoadResult<unknown>; retry: () => void; label: string }) {
  if (result.status === 'ready') return null
  if (result.status === 'loading') return <p className="content-note" role="status">{label} 불러오는 중</p>
  return <div className="data-error">
    <p role="alert">{label} 정보를 불러오지 못했습니다.</p>
    <Button variant="secondary" onClick={retry}>다시 시도</Button>
  </div>
}
