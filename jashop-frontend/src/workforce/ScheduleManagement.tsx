import { useState } from 'react'
import type { FormEvent } from 'react'
import { api, patch, post } from '../api'
import type { Store, User } from '../api'
import { scheduleHistory, seoulDay, storeAttendance, workTime } from '../dashboard/data'
import type { Run, Schedule } from '../dashboard/data'
import { Button, Card, DataState, Feedback } from '../ui/components'
import { useResource } from '../ui/useResource'
import { ScheduleCard, WorkDate, WorkDateInput } from './WorkCards'
import { employeeName, seoulTimestamp } from './workforceData'
import { RosterPlanner } from './RosterPlanner'
import type { RosterEntry } from './RosterPlanner'

type ScheduleContext = {
  stores: (Store & { code?: string })[]
  names: ReadonlyMap<number, string>
  run: Run
}

export function ScheduleManagement({ stores, names, run, employeeId, preferredStoreId }: ScheduleContext & { employeeId?: number; preferredStoreId?: number }) {
  const [date, setDate] = useState(seoulDay)
  const [selectedStore, setSelectedStore] = useState(preferredStoreId)
  const [message, setMessage] = useState('')
  const [revision, setRevision] = useState(0)
  const storeId = stores.find(store => store.id === selectedStore)?.id ?? stores[0]?.id
  const roster = useResource(`schedule-roster:${date}`,
    signal => api<RosterEntry[]>('/work-schedules/roster?date=' + date, { signal }))
  const displayNames = new Map(names)
  if (roster.value.status === 'ready') {
    for (const employee of roster.value.data) displayNames.set(employee.userId, employee.name)
  }

  function saved(row: Schedule, notice: string) {
    setSelectedStore(row.storeId)
    setDate(row.workDate)
    setMessage(notice)
    setRevision(value => value + 1)
    roster.reload()
  }

  if (!storeId) return <Card className="work-card">
    <h2>근무 일정 등록</h2>
    <p>일정을 등록하려면 활성 매장이 필요합니다.</p>
    <a className="ui-button ui-button--secondary" href="#/profile/stores">매장 관리로 이동</a>
  </Card>

  return <div className="work-stack">
    {message && <Feedback tone="success">{message}</Feedback>}
    <div className="work-filter"><WorkDate date={date} onChange={value => { setDate(value); setMessage('') }} /></div>
    <div className="work-grid">
      {roster.value.status === 'ready'
        ? <RosterPlanner key={date} date={date} roster={roster.value.data} stores={stores} employeeId={employeeId}
          selectedStore={storeId} run={run} onConflict={() => { roster.reload(); setRevision(value => value + 1) }}
          onSaved={created => {
            if (new Set(created.map(row => row.storeId)).size === 1) setSelectedStore(created[0].storeId)
            setMessage(created.length + '명의 근무 일정을 등록했습니다.')
            setRevision(value => value + 1)
            roster.reload()
          }} />
        : <Card className="work-card"><h2>근무 일정 등록</h2><DataState result={roster.value} retry={roster.reload} label="직원 목록" /></Card>}
      <section className="work-stack" aria-label="등록된 일정">
        <h2>매장별 근무 일정</h2>
        <div className="work-filter">
          <label>조회 매장<select value={storeId} onChange={event => { setSelectedStore(Number(event.target.value)); setMessage('') }}>
            {stores.map(store => <option key={store.id} value={store.id}>{store.name}</option>)}
          </select></label>
        </div>
        <ScheduleList key={storeId + ':' + date} date={date} storeId={storeId} stores={stores}
          names={displayNames} run={run} revision={revision}
          onCanceled={() => {
            setMessage('근무 일정을 취소했습니다.')
            setRevision(value => value + 1)
            roster.reload()
          }} onUpdated={row => saved(row, '근무 일정을 수정했습니다.')} />
      </section>
    </div>
  </div>
}

function ScheduleForm({ stores, names, run, existing, onSaved, onCancel }: ScheduleContext & {
  existing: Schedule; onSaved: (row: Schedule) => void; onCancel: () => void
}) {
  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const form = event.currentTarget
    const values = new FormData(form)
    const day = String(values.get('date'))
    const start = String(values.get('start'))
    const end = String(values.get('end') ?? '')
    const destination = Number(values.get('store'))
    const stamp = (time: string, original: string | null | undefined) =>
      day === existing.workDate && original && time === workTime(original) ? original : seoulTimestamp(day, time)
    run(async () => {
      if (!stores.some(store => store.id === destination)) throw new Error('활성 근무 매장을 선택해 주세요.')
      const body = { storeId: destination, startAt: stamp(start, existing.startAt), endAt: end ? stamp(end, existing.endAt) : null }
      if (body.endAt && Date.parse(body.endAt) <= Date.parse(body.startAt)) {
        throw new Error('퇴근 예정 시각은 같은 날 출근 예정 시각보다 늦어야 합니다.')
      }
      onSaved(await patch<Schedule>('/work-schedules/' + existing.id, body))
    })
  }

  return <form className="work-form" onSubmit={submit}>
    <p className="content-note">대상 · {employeeName(existing.userId, names)}</p>
    <label>근무 매장<select name="store" defaultValue={existing.storeId} required>
      {stores.map(store => <option key={store.id} value={store.id}>{store.name}</option>)}
    </select></label>
    <WorkDateInput id={'edit-schedule-date-' + existing.id}
      name="date" value={existing.workDate} />
    <div className="work-filter">
      <label>출근 예정 시각<input name="start" type="time" required defaultValue={workTime(existing.startAt)} /></label>
      <label>퇴근 예정 시각 (선택)<input name="end" type="time" defaultValue={existing.endAt ? workTime(existing.endAt) : undefined} /></label>
    </div>
    <div className="work-actions">
      <Button variant="secondary" onClick={onCancel}>닫기</Button>
      <Button type="submit">수정 저장</Button>
    </div>
  </form>
}

function ScheduleList({ date, storeId, stores, names, run, revision, onCanceled, onUpdated }: ScheduleContext & {
  date: string; storeId: number; revision: number; onCanceled: () => void; onUpdated: (row: Schedule) => void
}) {
  const [edit, setEdit] = useState<{ id: number; mode: 'edit' | 'cancel' }>()
  const rows = useResource(`schedule:${storeId}:${date}:${revision}`, async signal => {
    const [schedules, attendance] = await Promise.all([scheduleHistory(storeId, date, signal), storeAttendance(storeId, date, signal)])
    return { schedules, attendance: new Map(attendance.map(row => [row.workScheduleId, row])) }
  })
  const loaded = rows.value.status === 'ready' ? rows.value.data : undefined
  return <>
    <DataState result={rows.value} retry={rows.reload} label="매장 일정" />
    {loaded && !loaded.schedules.length && <Card className="work-card"><p className="content-note">이 날짜에 등록된 일정이 없습니다.</p></Card>}
    {loaded?.schedules.map(schedule => {
      const attendance = loaded.attendance.get(schedule.id)
      return <ScheduleCard key={schedule.id} schedule={schedule} attendance={attendance}
        title={employeeName(schedule.userId, names)}>
        {attendance && <p className="content-note">출근 기록이 있는 일정은 수정하거나 취소할 수 없습니다.</p>}
        {schedule.status === 'SCHEDULED' && !attendance && (edit?.id === schedule.id
          ? edit.mode === 'edit'
            ? <ScheduleForm stores={stores} names={names} run={run} existing={schedule}
              onCancel={() => setEdit(undefined)} onSaved={row => {
                setEdit(undefined); onUpdated(row)
              }} />
            : <div className="work-stack"><p>이 직원의 근무 일정을 취소할까요?</p>
              <div className="work-actions"><Button variant="secondary" onClick={() => setEdit(undefined)}>돌아가기</Button>
                <Button onClick={() => run(async () => {
                  await post('/work-schedules/' + schedule.id + '/cancel')
                  setEdit(undefined); onCanceled()
                })}>취소 확정</Button></div>
            </div>
          : <div className="work-actions">
            <Button variant="secondary" onClick={() => setEdit({ id: schedule.id, mode: 'edit' })}>수정</Button>
            <Button variant="secondary" onClick={() => setEdit({ id: schedule.id, mode: 'cancel' })}>일정 취소</Button>
          </div>)}
      </ScheduleCard>
    })}
  </>
}

export function TeamSchedules({ user, names }: { user: User; names: ReadonlyMap<number, string> }) {
  const [date, setDate] = useState(seoulDay)
  const storeId = user.homeStoreId
  const rows = useResource(`team-schedule:${storeId}:${date}`, async signal => {
    if (!storeId) return { schedules: [], attendance: new Map() }
    const [schedules, attendance] = await Promise.all([scheduleHistory(storeId, date, signal), storeAttendance(storeId, date, signal)])
    return { schedules, attendance: new Map(attendance.map(row => [row.workScheduleId, row])) }
  })
  if (!storeId) return <p>배정된 담당 매장이 없습니다.</p>
  const loaded = rows.value.status === 'ready' ? rows.value.data : undefined
  return <section className="work-stack">
    <h2>담당 매장 일정</h2>
    <div className="work-filter"><WorkDate date={date} onChange={setDate} /></div>
    <DataState result={rows.value} retry={rows.reload} label="담당 매장 일정" />
    {loaded && !loaded.schedules.length && <p className="content-note">이 날짜에 등록된 일정이 없습니다.</p>}
    {loaded?.schedules.map(schedule => <ScheduleCard key={schedule.id} schedule={schedule}
      attendance={loaded.attendance.get(schedule.id)} title={employeeName(schedule.userId, names)} />)}
  </section>
}
