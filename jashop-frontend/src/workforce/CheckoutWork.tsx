import { useEffect, useState } from 'react'
import type { FormEvent } from 'react'
import { ApiError, post } from '../api'
import { seoulDay, storeAttendance, storeSchedules } from '../dashboard/data'
import type { AttendanceHistory, Run } from '../dashboard/data'
import { Button, Card, DataState, Feedback } from '../ui/components'
import { useResource } from '../ui/useResource'
import { AttendanceCard, NoticeList, WorkDate } from './WorkCards'
import { employeeName, halfHours, noticeHistory, seoulTimestamp } from './workforceData'
import type { Notice } from './workforceData'

type CheckoutProps = { storeId: number; names: ReadonlyMap<number, string>; run: Run }

function useClock() {
  const [now, setNow] = useState(Date.now)
  useEffect(() => {
    const timer = window.setInterval(() => setNow(Date.now()), 15_000)
    return () => window.clearInterval(timer)
  }, [])
  return now
}

export function CheckoutNotices({ storeId, names, run }: CheckoutProps) {
  const now = useClock()
  const today = seoulDay(now)
  const [date, setDate] = useState(today)
  const [selected, setSelected] = useState<number[]>([])
  const [sentCount, setSentCount] = useState<number>()
  const targets = useResource(`notice-targets:${storeId}:${today}`, async signal => {
    const [schedules, attendance] = await Promise.all([
      storeSchedules(storeId, today, signal), storeAttendance(storeId, today, signal),
    ])
    const checkedIn = new Set(attendance.filter(row => !row.closedAt).map(row => row.workScheduleId))
    return schedules.filter(schedule => checkedIn.has(schedule.id))
  })
  const history = useResource(`store-notices:${storeId}:${date}`, signal => noticeHistory(storeId, date, signal))
  const eligible = targets.value.status === 'ready' ? targets.value.data : []
  const chosen = eligible.filter(schedule => selected.includes(schedule.id)).map(schedule => schedule.id)
  const times = halfHours(today, millis => millis > now)

  function send(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const form = event.currentTarget
    const time = String(new FormData(form).get('time') ?? '')
    setSentCount(undefined)
    run(async () => {
      const plannedCheckOutAt = seoulTimestamp(today, time)
      if (!chosen.length || chosen.length > 100) throw new Error('안내 대상 직원을 1~100명 선택해 주세요.')
      if (!time || Date.parse(plannedCheckOutAt) <= Date.now()) throw new Error('지금보다 늦은 퇴근 안내 시각을 선택해 주세요.')
      try {
        const response = await post<{ notices: Notice[] }>('/checkout-notices', { workScheduleIds: chosen, plannedCheckOutAt })
        setSelected([])
        form.reset()
        setSentCount(response.notices.length)
        setDate(today)
        history.invalidate()
        targets.reload()
      } catch (error) {
        if (error instanceof ApiError && error.code === 'CHECKOUT_NOTICE_TARGET_INVALID') targets.reload()
        throw error
      }
    })
  }

  return <div className="work-grid">
    <Card className="work-card">
      <h2>퇴근 안내 발송</h2>
      <p className="content-note">오늘 담당 매장에 체크인했고 근무가 종료되지 않은 직원에게 안내합니다.</p>
      {sentCount !== undefined && <Feedback tone="success">{sentCount}명에게 퇴근 안내를 발송했습니다.</Feedback>}
      <DataState result={targets.value} retry={targets.reload} label="안내 대상" />
      {targets.value.status === 'ready' && !eligible.length && <p className="content-note">안내를 받을 근무 중인 직원이 없습니다.</p>}
      {!!eligible.length && <form className="work-form" onSubmit={send}>
        <fieldset className="work-targets">
          <legend>받는 직원 ({chosen.length}명)</legend>
          {eligible.map(schedule => <label key={schedule.id}>
            <input type="checkbox" checked={selected.includes(schedule.id)}
              disabled={!selected.includes(schedule.id) && chosen.length >= 100}
              onChange={event => {
                const checked = event.target.checked
                setSelected(previous => checked ? [...previous, schedule.id] : previous.filter(id => id !== schedule.id))
              }} />
            <span>{employeeName(schedule.userId, names)}</span>
          </label>)}
        </fieldset>
        <label>안내할 퇴근 시각 (서울)<select name="time" required defaultValue="" disabled={!times.length}>
          <option value="" disabled>시각 선택</option>
          {times.map(time => <option key={time} value={time}>{time}</option>)}
        </select></label>
        {!times.length && <p className="content-note">오늘 중 발송할 수 있는 이후 안내 시각이 없습니다.</p>}
        <Button type="submit" disabled={!chosen.length || !times.length}>퇴근 안내 발송</Button>
      </form>}
    </Card>
    <section className="work-stack">
      <h2>발송 및 확인 기록</h2>
      <div className="work-filter"><WorkDate date={date} onChange={setDate} /></div>
      <DataState result={history.value} retry={history.reload} label="퇴근 안내 기록" />
      {history.value.status === 'ready' && <NoticeList notices={history.value.data} names={names} />}
    </section>
  </div>
}

export function CheckoutApprovals({ storeId, names, run, reloadBoard }: CheckoutProps & { reloadBoard: () => void }) {
  const [date, setDate] = useState(seoulDay)
  const [selection, setSelection] = useState<number>()
  const [message, setMessage] = useState('')
  const records = useResource(`approvals:${storeId}:${date}`, signal => storeAttendance(storeId, date, signal))

  function approve(event: FormEvent<HTMLFormElement>, record: AttendanceHistory) {
    event.preventDefault()
    const time = String(new FormData(event.currentTarget).get('time') ?? '')
    setMessage('')
    run(async () => {
      const recordedCheckOutAt = seoulTimestamp(record.workDate, time)
      if (!time || Date.parse(recordedCheckOutAt) < Date.parse(record.recordedCheckInAt) || Date.parse(recordedCheckOutAt) > Date.now()) {
        throw new Error('인정 출근 시각부터 현재 시각 사이의 운영 퇴근 시각을 선택해 주세요.')
      }
      try {
        await post('/attendances/' + record.id + '/approve', { recordedCheckOutAt })
        setSelection(undefined)
        setMessage(employeeName(record.userId, names) + '의 퇴근 기록을 승인했습니다.')
        records.invalidate()
        reloadBoard()
      } catch (error) {
        if (error instanceof ApiError && error.code === 'ATTENDANCE_ALREADY_APPROVED') {
          setSelection(undefined)
          records.invalidate()
        }
        throw error
      }
    })
  }

  return <section className="work-stack">
    <h2>퇴근 기록 승인</h2>
    <div className="work-filter"><WorkDate date={date} onChange={value => {
      setDate(value); setSelection(undefined); setMessage('')
    }} /></div>
    {message && <Feedback tone="success">{message}</Feedback>}
    <DataState result={records.value} retry={records.reload} label="출퇴근 기록" />
    {records.value.status === 'ready' && (!records.value.data.length ? <p className="content-note">이 날짜에 출퇴근 기록이 없습니다.</p>
      : records.value.data.map(record => <AttendanceCard key={record.id} record={record} title={employeeName(record.userId, names)}>
        {record.approvalStatus === 'PENDING' && (selection === record.id
          ? <ApprovalForm record={record} onSubmit={event => approve(event, record)} onCancel={() => setSelection(undefined)} />
          : <Button variant="secondary" onClick={() => setSelection(record.id)}>퇴근 기록 승인</Button>)}
      </AttendanceCard>))}
  </section>
}

function ApprovalForm({ record, onSubmit, onCancel }: {
  record: AttendanceHistory; onSubmit: (event: FormEvent<HTMLFormElement>) => void; onCancel: () => void
}) {
  const start = Date.parse(record.recordedCheckInAt)
  const now = useClock()
  const times = halfHours(record.workDate, millis => millis >= start && millis <= now)
  return <form className="work-form" onSubmit={onSubmit}>
    {!record.closedAt && <p className="content-note">직원이 아직 퇴근을 기록하지 않았습니다. 승인하면 운영상 근무가 종료됩니다.</p>}
    <label>운영 퇴근 시각 (서울)<select name="time" defaultValue="" required disabled={!times.length}>
      <option value="" disabled>시각 선택</option>
      {times.map(time => <option key={time} value={time}>{time}</option>)}
    </select></label>
    {!times.length && <p className="content-note">현재 승인할 수 있는 30분 단위 시각이 없습니다.</p>}
    <div className="work-actions"><Button variant="secondary" onClick={onCancel}>닫기</Button>
      <Button type="submit" disabled={!times.length}>승인 확정</Button></div>
  </form>
}
