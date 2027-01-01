import { ArrowUpRight, ClipboardList, Package, Search, Store as StoreIcon, UserRound } from 'lucide-react'
import { api, clockTime, post } from '../api'
import type { Board, Member, Page, Store, User } from '../api'
import { Button, Card, DataState, StatusBadge } from '../ui/components'
import { useResource } from '../ui/useResource'
import type { LoadResult } from '../ui/useResource'
import { memberStates, ownWork, seoulDay, storeAttendance, storeSchedules, workTime } from './data'
import type { Run } from './data'
import type { ReactNode } from 'react'
import './home.css'

type BoardProps = { board: LoadResult<Board>; reloadBoard: () => void }
type HomeProps = BoardProps & { user: User; stores: Store[]; run: Run }

function Metric({ label, children, href }: { label: string; children: ReactNode; href?: string }) {
  return <Card className="home-metric">
    <h2>{href ? <a className="home-metric-link" href={href}>{label}<ArrowUpRight size={15} aria-hidden="true" /></a> : label}</h2>
    {children}
  </Card>
}

function MetricValue({ value, unit }: { value: number; unit: string }) {
  return <p className="metric-value">{value.toLocaleString('ko-KR')}<span>{unit}</span></p>
}

function PreparedMetric() {
  return <Metric label="미처리 요청"><StatusBadge>준비 중</StatusBadge></Metric>
}

export function ShiftCard({ run, reloadBoard }: { run: Run; reloadBoard: () => void }) {
  const day = seoulDay()
  const shift = useResource('own-work:' + day, signal => ownWork(day, signal))

  const work = shift.value.status === 'ready' ? shift.value.data : undefined
  const schedule = work?.schedule
  const active = work?.active
  const actualCheckIn = active?.checkInAt ?? work?.completed?.checkInAt
  const label = active ? '근무 중' : work?.completed ? '퇴근 완료' : schedule ? '출근 예정' : '일정 없음'

  function changeAttendance() {
    if (!schedule) return
    run(async () => {
      if (active) {
        await post('/attendances/me/check-out', undefined, {
          'X-Attendance-Id': String(active.id), 'Idempotency-Key': crypto.randomUUID(),
        })
      } else {
        await post('/attendances/me/check-in', { workScheduleId: schedule.id })
      }
      shift.invalidate()
      reloadBoard()
    })
  }

  return <Card className="home-shift">
    <div className="home-section-heading">
      <h2>오늘의 근무</h2>
      {work && <span className={'tag' + (active ? ' onsite' : '')}>{label}</span>}
    </div>
    {schedule && <>
      <dl className="shift-times">
        <div><dt>{actualCheckIn ? '출근 시간' : '예정 출근'}</dt><dd>{workTime(actualCheckIn ?? schedule.startAt)}</dd></div>
        <div><dt>예정 퇴근</dt><dd>{schedule.endAt ? workTime(schedule.endAt) : '미정'}</dd></div>
      </dl>
      {!work?.completed && <Button className="home-action" onClick={changeAttendance}>{active ? '퇴근하기' : '출근하기'}</Button>}
    </>}
    {work && !schedule && <p className="content-note">오늘 등록된 근무 일정이 없습니다.</p>}
    <DataState result={shift.value} retry={shift.reload} label="근무 일정" />
  </Card>
}

function StaffHome({ user, board, run, reloadBoard }: HomeProps) {
  const own = board.status === 'ready' ? board.data.members.find(member => member.userId === user.id) : undefined
  const task = own && own.state !== 'ONSITE' ? own : undefined
  return <div className="home-grid">
    <div className="home-stack">
      <ShiftCard run={run} reloadBoard={reloadBoard} />
      <a className="ui-button ui-button--secondary home-action" href="#/work">내 일정·퇴근 안내 보기</a>
      <form className="home-search" role="search" onSubmit={event => {
        event.preventDefault()
        const keyword = String(new FormData(event.currentTarget).get('keyword') ?? '').trim()
        window.location.hash = '/products' + (keyword ? '?q=' + encodeURIComponent(keyword) : '')
      }}>
        <Search size={21} aria-hidden="true" />
        <input type="search" name="keyword" aria-label="상품명 또는 SKU 검색" placeholder="상품명 또는 SKU 검색" maxLength={100} />
        <button type="submit" aria-label="상품 검색"><ArrowUpRight size={19} aria-hidden="true" /></button>
      </form>
      <section className="home-stack">
        <h2 className="home-section-title">최근 조회 상품</h2>
        <Card className="home-row"><span className="home-row-icon"><Package size={21} aria-hidden="true" /></span><StatusBadge>준비 중</StatusBadge></Card>
      </section>
    </div>
    <section className="home-stack">
      <h2 className="home-section-title">내 업무</h2>
      {board.status !== 'ready' ? <Card className="home-row"><DataState result={board} retry={reloadBoard} label="내 업무" /></Card>
        : task ? <a className="ui-card home-task-link" href={task.stockFetchId ? '#/tasks/fetch' : '#/tasks'}>
          <div className="home-section-heading"><span className={'tag' + (task.onsiteStoreId ? '' : ' away')}>{memberStates[task.state] ?? task.state}</span>
            <small>{clockTime(task.changedAt)}</small></div>
          <strong>{task.title ?? '내 업무 현황'}</strong>
          {task.destination && <p>{task.destination}</p>}
        </a>
        : <Card className="home-row"><span className="home-row-icon"><ClipboardList size={21} aria-hidden="true" /></span>
          <p className="content-note">현재 진행 중인 업무가 없습니다.</p></Card>}
    </section>
  </div>
}

function MemberRow({ member, detail }: { member: Member; detail?: string }) {
  return <Card className="home-row">
    <span className="home-row-icon"><UserRound size={22} aria-hidden="true" /></span>
    <div className="home-row-main"><strong>{member.name}</strong><p>{detail ?? member.destination ?? clockTime(member.changedAt)}</p></div>
    <span className={'tag ' + (member.onsiteStoreId ? 'onsite' : 'away')}>{memberStates[member.state] ?? member.state}</span>
  </Card>
}

function AssistantHome({ user, board, reloadBoard }: HomeProps) {
  const day = seoulDay()
  const storeId = user.homeStoreId
  const schedules = useResource(`schedules:${storeId}:${day}`, signal => storeId ? storeSchedules(storeId, day, signal) : Promise.resolve([]))
  const attendance = useResource(`attendance:${storeId}:${day}`, signal => storeId ? storeAttendance(storeId, day, signal) : Promise.resolve([]))
  if (!storeId) return <Card className="home-row"><p>배정된 담당 매장이 없습니다.</p></Card>

  const workers = board.status === 'ready' ? board.data.members : []
  const shiftRows = attendance.value.status === 'ready' ? attendance.value.data : []
  const checkIns = new Map(shiftRows.filter(row => !row.closedAt).map(row => [row.userId, row.checkInAt]))
  const onsite = board.status === 'ready' ? board.data.stores.find(store => store.id === storeId) : undefined
  const upcoming = schedules.value.status === 'ready' && attendance.value.status === 'ready' && board.status === 'ready'
    ? schedules.value.data.filter(item => !shiftRows.some(row => row.workScheduleId === item.id)
        && !workers.some(member => member.userId === item.userId))
    : []
  return <div className="home-grid">
    <div className="home-stack">
      <div className="home-metrics">
        <Metric label="예정 인원">{schedules.value.status === 'ready' ? <MetricValue value={schedules.value.data.length} unit="명" />
          : <DataState result={schedules.value} retry={schedules.reload} label="예정 인원" />}</Metric>
        <Metric label="현장 근무">{onsite ? <MetricValue value={onsite.onsiteCount} unit="명" />
          : board.status === 'ready' ? <p className="content-note">집계할 매장 없음</p> : <DataState result={board} retry={reloadBoard} label="현장 근무" />}</Metric>
        <Metric label="퇴근 승인 대기" href="#/work/approvals">{attendance.value.status === 'ready'
          ? <MetricValue value={shiftRows.filter(row => row.closedAt && row.approvalStatus === 'PENDING').length} unit="건" />
          : <DataState result={attendance.value} retry={attendance.reload} label="퇴근 승인 대기" />}</Metric>
        <PreparedMetric />
      </div>
    </div>
    <section className="home-stack">
      <div className="home-section-heading"><h2 className="home-section-title">현재 근무 직원</h2><a href="#/tasks">직원 현황</a></div>
      <DataState result={board} retry={reloadBoard} label="직원 현황" />
      {board.status === 'ready' && !workers.length && !upcoming.length && <Card className="home-row"><p className="content-note">표시할 직원이 없습니다.</p></Card>}
      {workers.map(member => <MemberRow key={member.userId} member={member}
        detail={member.state === 'ONSITE' && checkIns.has(member.userId) ? workTime(checkIns.get(member.userId)!) + ' 출근' : undefined} />)}
      {upcoming.map(item => <Card key={item.id} className="home-row">
        <span className="home-row-icon"><UserRound size={22} aria-hidden="true" /></span>
        <div className="home-row-main"><strong>직원 #{item.userId}</strong><p>{workTime(item.startAt)} 예정</p></div>
        <span className="tag away">미출근</span>
      </Card>)}
      <a className="ui-button ui-button--primary home-action" href="#/work/notices">퇴근 안내 발송</a>
    </section>
  </div>
}

function StoreRow({ store, day }: { store: Board['stores'][number]; day: string }) {
  const planned = useResource(`schedules:${store.id}:${day}`, signal => storeSchedules(store.id, day, signal))
  return <Card className="home-row">
    <span className="home-row-icon"><StoreIcon size={22} aria-hidden="true" /></span>
    <div className="home-row-main"><strong>{store.name}</strong>
      <p>현장 {store.onsiteCount}명{planned.value.status === 'ready' ? ` / 예정 ${planned.value.data.length}명` : ''}</p>
      <DataState result={planned.value} retry={planned.reload} label="예정 인원" />
    </div>
  </Card>
}

function ManagerHome({ board, reloadBoard }: HomeProps) {
  const day = seoulDay()
  const pending = useResource('pending-users', signal => api<Page<unknown>>('/admin/users/pending?size=1', { signal }))
  return <div className="home-grid">
    <div className="home-stack">
      <div className="home-metrics">
        <Metric label="전체 매장" href="#/profile/stores">{board.status === 'ready' ? <MetricValue value={board.data.stores.length} unit="곳" />
          : <DataState result={board} retry={reloadBoard} label="매장" />}</Metric>
        <Metric label="현장 근무">{board.status === 'ready' ? <MetricValue value={board.data.stores.reduce((sum, store) => sum + store.onsiteCount, 0)} unit="명" />
          : <DataState result={board} retry={reloadBoard} label="현장 근무" />}</Metric>
        <PreparedMetric />
        <Metric label="가입 승인 대기" href="#/profile/users">{pending.value.status === 'ready' ? <MetricValue value={pending.value.data.totalElements} unit="명" />
          : <DataState result={pending.value} retry={pending.reload} label="가입 승인 대기" />}</Metric>
      </div>
    </div>
    <section className="home-stack">
      <div className="home-section-heading"><h2 className="home-section-title">매장별 근무 현황</h2><a href="#/profile/stores">매장 등록</a></div>
      <DataState result={board} retry={reloadBoard} label="매장 현황" />
      {board.status === 'ready' && !board.data.stores.length && <Card className="home-row"><p className="content-note">운영 중인 매장이 없습니다.</p></Card>}
      {board.status === 'ready' && board.data.stores.map(store => <StoreRow key={store.id} store={store} day={day} />)}
      <a className="ui-button ui-button--primary home-action" href="#/work">근무 일정 관리</a>
    </section>
  </div>
}

export function Home(props: HomeProps) {
  switch (props.user.role) {
    case 'STAFF': return <StaffHome {...props} />
    case 'ASSISTANT_MANAGER': return <AssistantHome {...props} />
    case 'MANAGER': return <ManagerHome {...props} />
  }
}
