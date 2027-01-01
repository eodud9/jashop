import { Button, Card, StatusBadge } from '../ui/components'
import { clockTime } from '../api'
import { workTime } from '../dashboard/data'
import type { AttendanceHistory, Schedule } from '../dashboard/data'
import { employeeName } from './workforceData'
import type { Notice } from './workforceData'
import type { ReactNode } from 'react'

export function WorkDate({ date, onChange }: { date: string; onChange: (date: string) => void }) {
  return <label>조회일 (서울)<input type="date" value={date} min="1000-01-01" max="9998-12-31"
    required onChange={event => {
      if (event.target.validity.valid && event.target.value) onChange(event.target.value)
    }} /></label>
}

export function WorkDateInput({ id, name, value }: { id: string; name: string; value: string }) {
  return <label htmlFor={id}>근무일 (서울)
    <input type="date" id={id} name={name} defaultValue={value} min="1000-01-01" max="9998-12-31" required />
  </label>
}

export function ScheduleCard({ schedule, attendance, title, children, attendanceKnown = true }: {
  schedule: Schedule; attendance?: AttendanceHistory; title: string; children?: ReactNode; attendanceKnown?: boolean
}) {
  return <Card className="work-card">
    <div className="work-title"><strong>{title}</strong>
      <StatusBadge tone={schedule.status === 'CANCELLED' ? 'neutral' : 'pending'}>
        {schedule.status === 'CANCELLED' ? '취소됨' : !attendanceKnown ? '등록됨' : attendance?.closedAt ? '근무 종료' : attendance ? '체크인 완료' : '예정'}
      </StatusBadge>
    </div>
    <p className="content-note">{workTime(schedule.startAt)} 출근 예정 · {schedule.endAt ? workTime(schedule.endAt) : '미정'} 퇴근 예정</p>
    {children}
  </Card>
}

export function AttendanceCard({ record, title, children }: { record: AttendanceHistory; title: string; children?: ReactNode }) {
  const hours = (time: string | null) => time ? clockTime(time) : '기록 없음'
  return <Card className="work-card">
    <div className="work-title"><strong>{title}</strong>
      <StatusBadge tone={record.approvalStatus === 'PENDING' ? 'pending' : 'neutral'}>
        {record.approvalStatus === 'APPROVED' ? '승인 완료' : record.closedAt ? '승인 대기' : '근무 중'}
      </StatusBadge>
    </div>
    <dl className="work-record">
      <div><dt>실제 출근</dt><dd>{hours(record.checkInAt)}</dd></div>
      <div><dt>인정 출근</dt><dd>{hours(record.recordedCheckInAt)}</dd></div>
      <div><dt>실제 퇴근</dt><dd>{hours(record.checkOutAt)}</dd></div>
      <div><dt>운영 퇴근</dt><dd>{hours(record.recordedCheckOutAt)}</dd></div>
    </dl>
    {record.closureType === 'ASSISTANT_APPROVAL' && <p className="content-note">운영 승인으로 근무가 종료됐습니다.</p>}
    {children}
  </Card>
}

export function NoticeList({ notices, names, acknowledge }: {
  notices: Notice[]; names?: ReadonlyMap<number, string>; acknowledge?: (id: number) => void
}) {
  if (!notices.length) return <p className="content-note">이 날짜에 발송된 퇴근 안내가 없습니다.</p>
  return <div className="work-list">{notices.map(notice => <Card key={notice.id} className="work-card">
    <div className="work-title">
      <strong>{names ? employeeName(notice.userId, names) + ' · ' : ''}{workTime(notice.plannedCheckOutAt)} 퇴근 안내</strong>
      <StatusBadge tone={notice.acknowledgedAt ? 'neutral' : 'pending'}>{notice.acknowledgedAt ? '확인 완료' : '확인 대기'}</StatusBadge>
    </div>
    <p className="content-note">{clockTime(notice.sentAt)} 발송{notice.acknowledgedAt ? ' · ' + clockTime(notice.acknowledgedAt) + ' 확인' : ''}</p>
    {!notice.acknowledgedAt && acknowledge && <Button variant="secondary" onClick={() => acknowledge(notice.id)}>안내 확인</Button>}
  </Card>)}</div>
}
