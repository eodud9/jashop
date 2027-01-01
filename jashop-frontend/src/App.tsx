import { useEffect, useRef, useState } from 'react'
import type { FormEvent } from 'react'
import { api, clockTime, login, logout, post } from './api'
import type { Board, Member, Page, Store, User } from './api'
import { Inventory, Requests, Support } from './Operations'
import './App.css'

export type Run = (action: () => Promise<void>) => void
const states: Record<string, string> = {
  ONSITE: '매장 근무 중', TASK_ASSIGNED: '업무 배정됨', TASK_OUTBOUND: '현장 업무 중', TASK_RETURNING: '복귀 중',
  FETCH_ASSIGNED: '가져오기 수락', FETCH_OUTBOUND: '창고로 이동 중', FETCH_RETURNING: '창고에서 복귀 중', FETCH_RELEASED_AWAY: '담당 해제 · 복귀 확인 전',
  SUPPORT_ASSIGNED: '지원 배정됨', SUPPORT_OUTBOUND: '지원 매장으로 이동 중', SUPPORT_ARRIVED: '지원 매장 근무 중',
  SUPPORT_RETURNING: '원래 매장으로 복귀 중', SUPPORT_AWAY: '다른 매장 지원 중',
}

const tabs = ['직원 현황', '상품·재고', '가져오기', '매장 지원', '내 근무'] as const
type Tab = typeof tabs[number]
const operations = '/operations'
const transition = (id: number, action: string) => post(operations + '/activities/' + id + '/transition', { action })

function App() {
  const [user, setUser] = useState<User>()
  const [board, setBoard] = useState<Board>()
  const [stores, setStores] = useState<Store[]>([])
  const [tab, setTab] = useState<Tab>('직원 현황')
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(false)
  const pending = useRef(false)
  const boardVersion = useRef(0)

  async function loadBoard() {
    const version = ++boardVersion.current
    const next = await api<Board>(operations + '/board')
    if (boardVersion.current === version) setBoard(next)
  }

  const run: Run = (action) => {
    if (pending.current) return
    pending.current = true
    setBusy(true)
    setError('')
    void action().catch((failure: unknown) => {
      setError(failure instanceof Error ? failure.message : '요청을 처리하지 못했습니다.')
    }).finally(() => {
      pending.current = false
      setBusy(false)
    })
  }

  useEffect(() => {
    if (!user) return
    let active = true
    const refresh = () => { void loadBoard().catch(() => { if (active) setError('현황을 갱신하지 못했습니다.') }) }
    const timer = window.setInterval(refresh, 20_000)
    return () => { active = false; window.clearInterval(timer) }
  }, [user])

  function signIn(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const data = new FormData(event.currentTarget)
    run(async () => {
      const session = await login(String(data.get('email')), String(data.get('password')))
      setUser(session)
      setTab('직원 현황')
      await Promise.all([loadBoard(), api<Page<Store>>('/stores?size=100').then(page => setStores(page.content))])
    })
  }

  if (!user) return <main className="login"><p className="brand">jashop</p><h1>매장 업무에 로그인</h1>
    <form onSubmit={signIn}>
      <label>이메일<input name="email" type="email" autoComplete="username" required /></label>
      <label>비밀번호<input name="password" type="password" autoComplete="current-password" required /></label>
      <button className="primary" disabled={busy}>로그인</button>
    </form>{error && <p role="alert" className="error">{error}</p>}</main>

  const refresh = () => run(loadBoard)
  const me = board?.members.find(member => member.userId === user.id)
  const workingStore = me?.onsiteStoreId ?? (me?.state.startsWith('SUPPORT_') && me.state !== 'SUPPORT_ARRIVED' ? null : me?.teamStoreId)
  const viewStores = new Map(stores.map(store => [store.id, store.name]))

  return <main className="workspace">
    <header className="mast"><p className="brand">jashop</p><div><strong>{user.name}</strong>
      <button type="button" disabled={busy} onClick={() => run(async () => { await logout(); ++boardVersion.current; setUser(undefined); setBoard(undefined); setStores([]) })}>로그아웃</button></div>
    </header>
    <nav aria-label="업무 메뉴">{tabs.filter(item => item !== '매장 지원' || user.role !== 'STAFF').map(item =>
      <button type="button" key={item} aria-pressed={item === tab} onClick={() => { setError(''); setTab(item) }}>{item}</button>)}</nav>
    {error && <p role="alert" className="error">{error}</p>}
    <fieldset disabled={busy} className="surface">
      {tab === '직원 현황' && <><div className="section-title"><h1>직원 현황</h1><button onClick={refresh}>새로고침</button></div>
        {board?.stores.length ? <div className="counts">{board.stores.map(store =>
          <div key={store.id}><span>{store.name}</span><strong>{store.onsiteCount}명</strong></div>)}</div> : null}
        {!board ? <p>현황을 불러오는 중입니다.</p> : !board.members.length ? <p>표시할 근무 중인 직원이 없습니다.</p> : null}
        <div className="members">{board?.members.map(member => <article key={member.userId} className="member">
          <div className="member-title"><strong>{member.name}</strong><span className={member.onsiteStoreId ? 'tag onsite' : 'tag away'}>{states[member.state] ?? member.state}</span></div>
          {member.title && <p>{member.title}</p>}
          <small>{member.destination ?? viewStores.get(member.teamStoreId)} · {clockTime(member.changedAt)}</small>
          <MemberActions member={member} user={user} run={run} reload={loadBoard} />
          {member.stockFetchId && <button type="button" onClick={() => setTab('가져오기')}>가져오기 보기</button>}
        </article>)}</div>
        <TaskForm user={user} members={board?.members ?? []} working={Boolean(me)} run={run} reload={loadBoard} />
      </>}
      {tab === '상품·재고' && <Inventory run={run} enabled={Boolean(workingStore)} />}
      {tab === '가져오기' && <Requests key={workingStore ?? user.homeStoreId} user={user} store={workingStore ?? user.homeStoreId} stores={stores} run={run} reloadBoard={loadBoard} />}
      {tab === '매장 지원' && <Support user={user} stores={stores} members={board?.members ?? []} run={run} reloadBoard={loadBoard} />}
      {tab === '내 근무' && <Attendance run={run} reloadBoard={loadBoard} />}
    </fieldset>
  </main>
}

function MemberActions({ member, user, run, reload }: { member: Member; user: User; run: Run; reload: () => Promise<void> }) {
  const own = member.userId === user.id
  const supervisor = user.role === 'MANAGER' || (user.role === 'ASSISTANT_MANAGER' && user.homeStoreId === member.teamStoreId)
  const action = (key: string, label: string) => <button type="button" onClick={() => run(async () => {
    await transition(member.activityId!, key)
    await reload()
  })}>{label}</button>
  if (!member.activityId) return null
  return <div className="actions">
    {own && ['TASK_ASSIGNED', 'SUPPORT_ASSIGNED'].includes(member.state) && action('START', '출발')}
    {supervisor && ['TASK_ASSIGNED', 'SUPPORT_ASSIGNED'].includes(member.state) && action('CANCEL', '배정 취소')}
    {own && member.state === 'SUPPORT_OUTBOUND' && action('ARRIVE', '도착')}
    {((own && member.state === 'TASK_OUTBOUND') || (supervisor && member.state === 'SUPPORT_ARRIVED')) && action('FINISH', '업무 완료')}
    {own && ['TASK_RETURNING', 'SUPPORT_RETURNING'].includes(member.state) && action('RETURN', '복귀 확인')}
  </div>
}

function TaskForm({ user, members, working, run, reload }: { user: User; members: Member[]; working: boolean; run: Run; reload: () => Promise<void> }) {
  const assignable = members.filter(m => m.userId !== user.id && m.onsiteStoreId &&
    (user.role === 'MANAGER' || (user.role === 'ASSISTANT_MANAGER' && m.teamStoreId === user.homeStoreId)))
  if (!working && !assignable.length) return null
  return <section className="panel"><h2>현장 업무 등록</h2>
    <form onSubmit={event => {
      event.preventDefault()
      const form = event.currentTarget
      const data = new FormData(form)
      run(async () => {
        await post(operations + '/tasks', { workerId: Number(data.get('worker')) || user.id, title: data.get('title'), destination: data.get('destination') })
        form.reset()
        await reload()
      })
    }}>
      <label>담당자<select name="worker" required defaultValue={working ? user.id : ''}>
        {!working && <option value="" disabled>선택</option>}
        {working && <option value={user.id}>나 · 바로 시작</option>}
        {assignable.map(member => <option key={member.userId} value={member.userId}>{member.name} · 배정</option>)}
      </select></label>
      <label>할 일<input name="title" placeholder="예: 택배 발송" required maxLength={100} /></label>
      <label>장소<input name="destination" placeholder="예: 우체국" required maxLength={100} /></label>
      <button className="primary">등록</button>
    </form>
  </section>
}

function Attendance({ run, reloadBoard }: { run: Run; reloadBoard: () => Promise<void> }) {
  const today = new Intl.DateTimeFormat('sv-SE', { timeZone: 'Asia/Seoul' }).format(new Date())
  const [shift, setShift] = useState<{ id: number }>()
  const [schedules, setSchedules] = useState<{ id: number; startAt: string; status: string }[]>([])
  const [loaded, setLoaded] = useState(false)
  async function load() {
    const [active, page] = await Promise.all([api<{ id: number }>('/attendances/me/current'),
      api<Page<{ id: number; startAt: string; status: string }>>(`/work-schedules/me?fromDate=${today}&toDate=${today}`)])
    setShift(active)
    setSchedules(page.content.filter(item => item.status === 'SCHEDULED'))
    setLoaded(true)
  }
  return <><h1>내 근무</h1><button onClick={() => run(load)}>오늘 근무 조회</button>
    {loaded && (shift ? <p><button className="primary" onClick={() => run(async () => {
      await post('/attendances/me/check-out', undefined, { 'X-Attendance-Id': String(shift.id), 'Idempotency-Key': crypto.randomUUID() })
      await Promise.all([load(), reloadBoard()])
    })}>체크아웃</button></p> : schedules.length ?
      schedules.map(schedule => <p key={schedule.id}>{clockTime(schedule.startAt)} <button onClick={() => run(async () => {
        await post('/attendances/me/check-in', { workScheduleId: schedule.id })
        await Promise.all([load(), reloadBoard()])
      })}>체크인</button></p>) : <p>오늘 근무 일정이 없습니다.</p>)}</>
}

export default App
