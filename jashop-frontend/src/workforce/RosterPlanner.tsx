import { useState } from 'react'
import type { FormEvent } from 'react'
import { ApiError, post } from '../api'
import type { Store, User } from '../api'
import type { Run, Schedule } from '../dashboard/data'
import { roleLabels } from '../layout/routes'
import { Button, Card, StatusBadge } from '../ui/components'
import { seoulTimestamp } from './workforceData'
import './roster.css'

export type RosterEntry = {
  userId: number
  name: string
  role: User['role']
  homeStoreId: number | null
  homeStoreName: string | null
  homeStoreActive: boolean
  scheduleId: number | null
  scheduledStoreId: number | null
  scheduledStoreName: string | null
}

const LIMIT = 100
const homeKey = (employee: RosterEntry) => String(employee.homeStoreId ?? 'unassigned')
const homeName = (employee: RosterEntry) => employee.homeStoreName ?? (employee.homeStoreId ? '매장 #' + employee.homeStoreId : '기본 매장 없음')

export function RosterPlanner({ date, roster, stores, employeeId, selectedStore, run, onSaved, onConflict }: {
  date: string; roster: RosterEntry[]; stores: (Store & { code?: string })[]; employeeId?: number; selectedStore?: number
  run: Run; onSaved: (created: Schedule[]) => void; onConflict: () => void
}) {
  const [selectedIds, setSelectedIds] = useState<number[]>(employeeId ? [employeeId] : [])
  const [home, setHome] = useState('')
  const [status, setStatus] = useState<'unscheduled' | 'scheduled' | 'all'>('unscheduled')
  const [keyword, setKeyword] = useState('')
  const [assignment, setAssignment] = useState<'HOME_STORE' | 'SELECTED_STORE'>('HOME_STORE')
  const [destination, setDestination] = useState(selectedStore)
  const byId = new Map(roster.map(employee => [employee.userId, employee]))
  const selected = selectedIds.map(id => byId.get(id)).filter((employee): employee is RosterEntry =>
    employee !== undefined && employee.scheduleId === null)
  const selectedSet = new Set(selected.map(employee => employee.userId))
  const homeUnavailable = selected.some(employee => !employee.homeStoreActive)
  const assignedStore = stores.find(store => store.id === destination)
  const groups = new Map<string, { label: string; employees: RosterEntry[] }>()
  for (const employee of roster) {
    const key = homeKey(employee)
    if (!groups.has(key)) groups.set(key, { label: homeName(employee), employees: [] })
    groups.get(key)!.employees.push(employee)
  }
  const byName = (a: string, b: string) => a.localeCompare(b, 'ko', { numeric: true })
  const orderedGroups = [...groups].sort(([keyA, a], [keyB, b]) =>
    keyA === 'unassigned' ? 1 : keyB === 'unassigned' ? -1 : byName(a.label, b.label))
  const normalized = keyword.trim().toLocaleLowerCase('ko-KR')
  const visibleGroups = orderedGroups.filter(([key]) => !home || key === home).map(([key, group]) => ({
    key, ...group,
    employees: group.employees.filter(employee =>
      (status === 'all' || (status === 'scheduled') === (employee.scheduleId !== null)) &&
      (!normalized || employee.name.toLocaleLowerCase('ko-KR').includes(normalized) || String(employee.userId).includes(normalized)),
    ).sort((a, b) => byName(a.name, b.name) || a.userId - b.userId),
  })).filter(group => group.employees.length > 0)
  const blocked = !selected.length || (assignment === 'HOME_STORE' ? homeUnavailable : !assignedStore)

  function toggle(id: number, checked: boolean) {
    setSelectedIds(previous => checked ? [...selectedSet, id] : previous.filter(person => person !== id))
  }

  function register(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (blocked) return
    const form = event.currentTarget
    const formData = new FormData(form)
    const startAt = seoulTimestamp(date, String(formData.get('start')))
    const end = String(formData.get('end') ?? '')
    const endAt = end ? seoulTimestamp(date, end) : null
    run(async () => {
      if (endAt && Date.parse(endAt) <= Date.parse(startAt)) throw new Error('퇴근 예정 시각은 출근 예정 시각보다 늦어야 합니다.')
      const userIds = selected.map(employee => employee.userId)
      try {
        const created = await post<Schedule[]>('/work-schedules/batch', {
          userIds, assignment, storeId: assignment === 'SELECTED_STORE' ? assignedStore?.id : null, startAt, endAt,
        })
        setSelectedIds([])
        form.reset()
        onSaved(created)
      } catch (failure) {
        if (failure instanceof ApiError && failure.code) onConflict()
        throw failure
      }
    })
  }

  return <Card className="work-card roster-planner">
    <h2>근무 일정 등록</h2>
    <p className="content-note">기본 소속 매장별로 직원을 찾고, {date} 일정이 없는 직원을 선택하세요.</p>
    <div className="work-filter">
      <label>일정 상태<select name="roster-status" value={status} onChange={event => {
        const value = event.target.value
        if (value === 'unscheduled' || value === 'scheduled' || value === 'all') setStatus(value)
      }}>
        <option value="unscheduled">미등록</option><option value="scheduled">등록 완료</option><option value="all">전체</option>
      </select></label>
      <label>기본 소속 매장<select name="roster-home" value={home} onChange={event => setHome(event.target.value)}>
        <option value="">전체 기본 매장</option>
        {orderedGroups.map(([key, group]) => <option key={key} value={key}>{group.label}</option>)}
      </select></label>
    </div>
    <label>직원 검색<input type="search" value={keyword} onChange={event => setKeyword(event.target.value)} placeholder="이름 또는 직원 ID" /></label>
    <div className="roster-groups">
      {!visibleGroups.length && <p className="content-note">조건에 맞는 직원이 없습니다.</p>}
      {visibleGroups.map(group => <section key={group.key} className="roster-group">
        <h3>{group.label} <small>{group.employees.length}명</small></h3>
        <ul>{group.employees.map(employee => <li key={employee.userId}>
          <label className="roster-row">
            <input type="checkbox" checked={selectedSet.has(employee.userId)}
              disabled={employee.scheduleId !== null || (!selectedSet.has(employee.userId) && selected.length >= LIMIT)}
              onChange={event => toggle(employee.userId, event.target.checked)} />
            <span><strong>{employee.name}</strong>
              <small>{roleLabels[employee.role]} · #{employee.userId}</small>
            </span>
            <StatusBadge tone={employee.scheduleId === null ? 'pending' : 'neutral'}>
              {employee.scheduleId === null ? '미등록' : '등록 완료'}
            </StatusBadge>
          </label>
          {employee.scheduleId !== null && <p className="roster-destination">근무 배정 · {employee.scheduledStoreName ?? '매장 #' + employee.scheduledStoreId}</p>}
        </li>)}</ul>
      </section>)}
    </div>
    <form className="work-form roster-form" onSubmit={register}>
      <div className="work-title"><strong>선택한 직원 {selected.length}명</strong>
        {!!selected.length && <Button variant="secondary" onClick={() => setSelectedIds([])}>선택 해제</Button>}</div>
      {!!selected.length && <p className="content-note">{selected.map(employee => employee.name).join(', ')}</p>}
      <label>배정 방식<select name="assignment" value={assignment} onChange={event =>
        setAssignment(event.target.value === 'HOME_STORE' ? 'HOME_STORE' : 'SELECTED_STORE')}>
        <option value="HOME_STORE">각 직원의 기본 매장</option>
        <option value="SELECTED_STORE">근무 매장 지정 (타 매장 포함)</option>
      </select></label>
      {assignment === 'SELECTED_STORE' ? <label>배정할 근무 매장<select name="assignment-store" value={assignedStore?.id ?? ''}
        onChange={event => setDestination(Number(event.target.value))} required>
        <option value="">매장 선택</option>
        {stores.map(store => <option key={store.id} value={store.id}>{store.name}</option>)}
      </select></label> : homeUnavailable ? <p className="content-note">기본 매장이 없거나 비활성인 직원이 있습니다. 근무 매장을 지정해 주세요.</p>
        : !!selected.length && <p className="content-note">배정 매장 · {[...new Set(selected.map(homeName))].join(', ')}</p>}
      <div className="work-filter">
        <label>출근 예정 시각<input name="start" type="time" required /></label>
        <label>퇴근 예정 시각 (선택)<input name="end" type="time" /></label>
      </div>
      <Button type="submit" disabled={blocked}>선택 직원 일정 등록</Button>
    </form>
  </Card>
}
