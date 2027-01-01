import { useEffect, useEffectEvent, useRef, useState } from 'react'
import { api, logout } from './api'
import type { Board, User } from './api'
import { Inventory, Requests, Support } from './Operations'
import { AuthScreen } from './auth/AuthScreen'
import { Home } from './dashboard/Home'
import { allPages } from './dashboard/data'
import type { Run } from './dashboard/data'
import { TeamWork } from './dashboard/TeamWork'
import { WorkspaceLayout } from './layout/WorkspaceLayout'
import { roleLabels, useWorkspaceRoute } from './layout/routes'
import { ApplicantManagement, StoreManagement } from './management/Management'
import type { RegisteredStore } from './management/Management'
import { Button, Card, DataState, Feedback } from './ui/components'
import { useResource } from './ui/useResource'
import { ScheduleManagement, TeamSchedules } from './workforce/ScheduleManagement'
import { CheckoutApprovals, CheckoutNotices } from './workforce/CheckoutWork'
import { PersonalWork } from './workforce/PersonalWork'
import './workforce/workforce.css'
import './App.css'

function App() {
  const [user, setUser] = useState<User>()
  return user ? <Workspace user={user} onSignedOut={() => setUser(undefined)} />
    : <AuthScreen onAuthenticated={session => {
      history.replaceState(null, '', '#/home')
      setUser(session)
    }} />
}

function Workspace({ user, onSignedOut }: { user: User; onSignedOut: () => void }) {
  const { route, destination, keyword, employeeId, preferredStoreId, taskLinks, profileLinks, workLinks } = useWorkspaceRoute(user.role)
  const board = useResource('board', signal => api<Board>('/operations/board', { signal }))
  const storeList = useResource('stores', signal => allPages<RegisteredStore>('/stores?active=true', signal))
  const [commandError, setCommandError] = useState<{ route: string; message: string }>()
  const [busy, setBusy] = useState(false)
  const pending = useRef(false)
  const refreshBoard = useEffectEvent(board.reload)

  useEffect(() => {
    const timer = window.setInterval(() => refreshBoard(), 20_000)
    return () => window.clearInterval(timer)
  }, [])

  const run: Run = action => {
    if (pending.current) return
    pending.current = true
    setBusy(true)
    setCommandError(undefined)
    void action().catch((failure: unknown) => {
      setCommandError({ route, message: failure instanceof Error ? failure.message : '요청을 처리하지 못했습니다.' })
    }).finally(() => {
      pending.current = false
      setBusy(false)
    })
  }

  const data = board.value.status === 'ready' ? board.value.data : undefined
  const stores = storeList.value.status === 'ready' ? storeList.value.data : data?.stores ?? []
  const me = data?.members.find(member => member.userId === user.id)
  const workingStore = me?.onsiteStoreId ?? (me?.state.startsWith('SUPPORT_') && me.state !== 'SUPPORT_ARRIVED' ? null : me?.teamStoreId)
  const requestStore = user.role === 'STAFF' ? workingStore : workingStore ?? user.homeStoreId
  const storeName = (id: number | null | undefined) => stores.find(store => store.id === id)?.name
  const managementStore = storeName(user.homeStoreId)
  const teamStore = storeName(data?.viewerTeamId)
  const scope = user.role === 'MANAGER' ? '전체 매장'
    : user.role === 'ASSISTANT_MANAGER' ? managementStore ? '담당 매장 · ' + managementStore : '담당 매장'
      : teamStore ? '근무 팀 · ' + teamStore : managementStore ? '소속 매장 · ' + managementStore : '내 근무'
  const homeTitle = user.role === 'MANAGER' ? '전체 매장 운영 현황'
    : user.role === 'ASSISTANT_MANAGER' ? (managementStore ? managementStore + ' 운영 현황' : '담당 매장 운영 현황')
      : '안녕하세요, ' + user.name + '님'
  const pageTitles = { '/home': homeTitle, '/work': '근무', '/products': '상품·재고', '/tasks': '업무', '/profile': '내 정보' }
  const subpageTitles = { '/profile/stores': '매장 관리', '/profile/users': '가입 심사',
    '/work/notices': '퇴근 안내', '/work/approvals': '퇴근 기록 승인', '/work/me': '내 근무 기록' } as const
  const title = route in subpageTitles ? subpageTitles[route as keyof typeof subpageTitles] : pageTitles[destination]
  const names = new Map(data?.members.map(member => [member.userId, member.name]))
  names.set(user.id, user.name)
  const reloadBoard = async () => board.reload()
  const reloadStores = () => { storeList.invalidate(); board.reload() }

  return <WorkspaceLayout user={user} destination={destination} title={title} scope={scope}>
    {commandError?.route === route && <Feedback tone="error">{commandError.message}</Feedback>}
    {storeList.value.status === 'error' && !route.startsWith('/profile/') && <div className="workspace-data-error">
      <span>매장 목록을 불러오지 못했습니다.</span>
      <Button variant="secondary" onClick={storeList.reload}>다시 시도</Button>
    </div>}
    <fieldset disabled={busy} aria-busy={busy || undefined} className={route === '/home' ? 'workspace-fields' : 'workspace-fields workspace-page'}>
      {route === '/home' && <Home user={user} board={board.value} stores={stores} run={run} reloadBoard={board.reload} />}
      {destination === '/work' && workLinks.length > 0 && <nav className="workspace-subnav" aria-label="근무 메뉴">
        {workLinks.map(item => <a key={item.path} href={'#' + item.path} aria-current={item.path === route ? 'page' : undefined}>{item.title}</a>)}
      </nav>}
      {((route === '/work' && user.role === 'STAFF') || route === '/work/me') &&
        <PersonalWork stores={stores} run={run} reloadBoard={board.reload} />}
      {route === '/work' && user.role === 'MANAGER' && (storeList.value.status === 'ready'
        ? <ScheduleManagement key={String(employeeId) + ':' + String(preferredStoreId)} stores={storeList.value.data}
            names={names} run={run} employeeId={employeeId} preferredStoreId={preferredStoreId} />
        : <DataState result={storeList.value} retry={storeList.reload} label="근무 매장" />)}
      {route === '/work' && user.role === 'ASSISTANT_MANAGER' && <TeamSchedules user={user} names={names} />}
      {user.role === 'ASSISTANT_MANAGER' && (route === '/work/notices' || route === '/work/approvals') &&
        (user.homeStoreId == null ? <p>배정된 담당 매장이 없습니다.</p>
          : route === '/work/notices' ? <CheckoutNotices storeId={user.homeStoreId} names={names} run={run} />
            : <CheckoutApprovals storeId={user.homeStoreId} names={names} run={run} reloadBoard={board.reload} />)}
      {route === '/products' && <Inventory key={keyword} initialKeyword={keyword} run={run} enabled={Boolean(workingStore)} />}
      {destination === '/tasks' && <nav className="workspace-subnav" aria-label="업무 유형">
        {taskLinks.map(item => <a key={item.path} href={'#' + item.path} aria-current={item.path === route ? 'page' : undefined}>
          {item.title}
        </a>)}
      </nav>}
      {route === '/tasks' && <TeamWork board={board.value} stores={stores} user={user} run={run} reload={board.reload} />}
      {route === '/tasks/fetch' && <Requests key={requestStore} user={user}
        store={requestStore} stores={stores} run={run} reloadBoard={reloadBoard} />}
      {route === '/tasks/support' && user.role !== 'STAFF' && <Support user={user} stores={stores}
        members={data?.members ?? []} run={run} reloadBoard={reloadBoard} />}
      {destination === '/profile' && user.role === 'MANAGER' && <nav className="workspace-subnav" aria-label="계정 및 관리 메뉴">
        {profileLinks.map(item => <a key={item.path} href={'#' + item.path} aria-current={item.path === route ? 'page' : undefined}>{item.title}</a>)}
      </nav>}
      {route === '/profile/stores' && user.role === 'MANAGER' && <StoreManagement stores={storeList.value} reloadStores={reloadStores} run={run} />}
      {route === '/profile/users' && user.role === 'MANAGER' && <ApplicantManagement stores={storeList.value} reloadStores={reloadStores} run={run} />}
      {route === '/profile' && <div className="home-stack">
        <Card className="profile-card">
          <h2>{user.name}</h2>
          <dl>
            <div><dt>이메일</dt><dd>{user.email}</dd></div>
            <div><dt>역할</dt><dd>{roleLabels[user.role]}</dd></div>
            <div><dt>소속 매장</dt><dd>{managementStore ?? (user.homeStoreId ? '매장 정보 확인 필요' : '배정 없음')}</dd></div>
          </dl>
          <Button variant="secondary" onClick={() => run(async () => {
            await logout()
            history.replaceState(null, '', '#/login')
            onSignedOut()
          })}>로그아웃</Button>
        </Card>
        {user.role === 'MANAGER' && <Card className="profile-card">
          <h2>운영 관리</h2>
          <div className="management-entry-links">
            <a className="management-link" href="#/profile/stores">매장 등록 및 조회</a>
            <a className="management-link" href="#/profile/users">가입 승인 및 거절</a>
          </div>
        </Card>}
      </div>}
    </fieldset>
  </WorkspaceLayout>
}


export default App
