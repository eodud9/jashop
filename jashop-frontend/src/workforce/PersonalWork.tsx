import { useState } from 'react'
import { post } from '../api'
import type { Store } from '../api'
import { personalAttendance, scheduleHistory, seoulDay } from '../dashboard/data'
import type { Run } from '../dashboard/data'
import { ShiftCard } from '../dashboard/Home'
import { DataState } from '../ui/components'
import { useResource } from '../ui/useResource'
import { AttendanceCard, NoticeList, ScheduleCard, WorkDate } from './WorkCards'
import { noticeHistory } from './workforceData'

export function PersonalWork({ stores, run, reloadBoard }: { stores: Store[]; run: Run; reloadBoard: () => void }) {
  const [date, setDate] = useState(seoulDay)
  const schedules = useResource('personal-schedules:' + date, signal => scheduleHistory(undefined, date, signal))
  const attendance = useResource('personal-attendance:' + date, signal => personalAttendance(date, signal))
  const notices = useResource('personal-notices:' + date, signal => noticeHistory(undefined, date, signal))
  const name = (id: number) => stores.find(store => store.id === id)?.name ?? '매장 #' + id
  const rows = attendance.value.status === 'ready' ? attendance.value.data : []
  return <div className="work-stack">
    <div className="work-grid">
      <ShiftCard run={run} reloadBoard={() => { reloadBoard(); attendance.invalidate() }} />
      <section className="work-stack">
        <h2>내 근무 기록</h2>
        <div className="work-filter"><WorkDate date={date} onChange={setDate} /></div>
        <section className="work-stack">
          <h3>근무 일정</h3>
          <DataState result={schedules.value} retry={schedules.reload} label="본인 일정" />
          {schedules.value.status === 'ready' && !schedules.value.data.length && <p className="content-note">이 날짜에 등록된 일정이 없습니다.</p>}
          {schedules.value.status === 'ready' && schedules.value.data.map(schedule => <ScheduleCard key={schedule.id}
            schedule={schedule} title={name(schedule.storeId)} attendanceKnown={attendance.value.status === 'ready'} attendance={rows.find(row => row.workScheduleId === schedule.id)} />)}
        </section>
        <section className="work-stack">
          <h3>출퇴근 기록</h3>
          <DataState result={attendance.value} retry={attendance.reload} label="본인 출퇴근 기록" />
          {attendance.value.status === 'ready' && !rows.length && <p className="content-note">이 날짜에 출퇴근 기록이 없습니다.</p>}
          {rows.map(row => <AttendanceCard key={row.id} record={row} title={name(row.storeId)} />)}
        </section>
        <section className="work-stack">
          <h3>받은 퇴근 안내</h3>
          <DataState result={notices.value} retry={notices.reload} label="받은 퇴근 안내" />
          {notices.value.status === 'ready' && <NoticeList notices={notices.value.data} acknowledge={id => run(async () => {
            await post('/checkout-notices/' + id + '/acknowledge')
            notices.invalidate()
          })} />}
        </section>
      </section>
    </div>
  </div>
}
