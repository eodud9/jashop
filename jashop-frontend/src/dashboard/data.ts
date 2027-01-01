import { api } from '../api'
import type { Page } from '../api'

export type Schedule = {
  id: number; userId: number; storeId: number; workDate: string; startAt: string; endAt: string | null; status: 'SCHEDULED' | 'CANCELLED'
}
type Attendance = { id: number; workScheduleId: number; checkInAt: string; closedAt: string | null; approvalStatus: 'PENDING' | 'APPROVED' }
export type AttendanceHistory = Attendance & {
  userId: number; storeId: number; workDate: string; recordedCheckInAt: string; checkOutAt: string | null
  recordedCheckOutAt: string | null; closureType: 'EMPLOYEE_CHECKOUT' | 'ASSISTANT_APPROVAL' | null
}

const dateFormat = new Intl.DateTimeFormat('sv-SE', { timeZone: 'Asia/Seoul' })
const timeFormat = new Intl.DateTimeFormat('ko-KR', { timeZone: 'Asia/Seoul', hour: '2-digit', minute: '2-digit', hourCycle: 'h23' })
export const seoulDay = (instant?: number) => dateFormat.format(instant ?? Date.now())
export const workTime = (value: string) => timeFormat.format(new Date(value))

export async function allPages<T>(path: string, signal: AbortSignal): Promise<T[]> {
  const separator = path.includes('?') ? '&' : '?'
  const url = path + separator + 'size=100&page='
  const first = await api<Page<T>>(url + '0', { signal })
  const rows = [...first.content]
  for (let page = 1; page < first.totalPages; page++) {
    rows.push(...(await api<Page<T>>(url + page, { signal })).content)
  }
  return rows
}

export const dayRange = (day: string) => `fromDate=${day}&toDate=${day}`

export async function storeSchedules(storeId: number, day: string, signal: AbortSignal) {
  const schedules = await scheduleHistory(storeId, day, signal)
  return schedules.filter(item => item.status === 'SCHEDULED')
}

export function scheduleHistory(storeId: number | undefined, day: string, signal: AbortSignal) {
  const endpoint = storeId ? '/work-schedules?storeId=' + storeId + '&' : '/work-schedules/me?'
  return allPages<Schedule>(endpoint + dayRange(day), signal)
}

export function personalAttendance(day: string, signal: AbortSignal) {
  return allPages<AttendanceHistory>('/attendances/me?' + dayRange(day), signal)
}

export function storeAttendance(storeId: number, day: string, signal: AbortSignal) {
  return allPages<AttendanceHistory>(`/attendances?storeId=${storeId}&${dayRange(day)}`, signal)
}

export async function ownWork(day: string, signal: AbortSignal) {
  const [active, schedules, history] = await Promise.all([
    api<Attendance | undefined>('/attendances/me/current', { signal }),
    scheduleHistory(undefined, day, signal),
    personalAttendance(day, signal),
  ])
  const scheduledToday = schedules.find(item => item.status === 'SCHEDULED')
  const schedule = active
    ? schedules.find(item => item.id === active.workScheduleId)
      ?? await api<Schedule>('/work-schedules/' + active.workScheduleId, { signal })
    : scheduledToday

  const completed = active ? undefined : history.find(item => item.workScheduleId === schedule?.id && item.closedAt)
  return { active, schedule, completed }
}

export const memberStates: Record<string, string> = {
  ONSITE: '매장 근무 중', TASK_ASSIGNED: '업무 배정됨', TASK_OUTBOUND: '현장 업무 중', TASK_RETURNING: '복귀 중',
  FETCH_ASSIGNED: '가져오기 수락', FETCH_OUTBOUND: '창고로 이동 중', FETCH_RETURNING: '창고에서 복귀 중', FETCH_RELEASED_AWAY: '담당 해제 · 복귀 확인 전',
  SUPPORT_ASSIGNED: '지원 배정됨', SUPPORT_OUTBOUND: '지원 매장으로 이동 중', SUPPORT_ARRIVED: '지원 매장 근무 중',
  SUPPORT_RETURNING: '원래 매장으로 복귀 중', SUPPORT_AWAY: '다른 매장 지원 중',
}

export type Run = (action: () => Promise<void>) => void
