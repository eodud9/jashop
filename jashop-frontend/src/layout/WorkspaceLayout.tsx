import { Bell, CalendarDays, ClipboardList, House, Package, UserRound } from 'lucide-react'
import type { ReactNode } from 'react'
import type { User } from '../api'
import { StatusBadge } from '../ui/components'
import { destinations, roleLabels } from './routes'
import type { Destination } from './routes'
import './workspace.css'

const icons = [House, CalendarDays, Package, ClipboardList, UserRound]
const labels = ['홈', '근무', '상품', '업무', '내 정보']

export function WorkspaceLayout({ user, destination, title, scope, children }: {
  user: User; destination: Destination; title: string; scope: string; children: ReactNode
}) {
  return <div className="app-shell">
    <a className="skip-to-content" href="#workspace-content" onClick={event => {
      event.preventDefault()
      document.getElementById('workspace-content')?.focus()
    }}>본문으로 이동</a>
    <header className="workspace-header">
      <div className="workspace-heading">
        <div className="workspace-header-top">
          <a href="#/home" className="workspace-wordmark" aria-label="JaShop 홈">jashop.</a>
          <div className="workspace-account">
            <span><strong>{user.name}</strong><small>{roleLabels[user.role]}</small></span>
            <details className="workspace-notifications">
              <summary aria-label="알림함"><Bell size={23} aria-hidden="true" /></summary>
              <div className="workspace-notifications-panel">
                <strong>알림함</strong><StatusBadge>준비 중</StatusBadge>
              </div>
            </details>
          </div>
        </div>
        <div className="workspace-page-heading"><p>{scope}</p><h1>{title}</h1></div>
      </div>
    </header>

    <div className="workspace-body">
      <nav className="workspace-nav" aria-label={roleLabels[user.role] + ' 메뉴'}>
        {destinations.map((path, index) => {
          const Icon = icons[index]
          return <a key={path} href={'#' + path} aria-current={path === destination ? 'page' : undefined}>
            <Icon size={22} strokeWidth={1.9} aria-hidden="true" /><span>{labels[index]}</span>
          </a>
        })}
      </nav>
      <main id="workspace-content" className="workspace-content" tabIndex={-1}>{children}</main>
    </div>
  </div>
}
