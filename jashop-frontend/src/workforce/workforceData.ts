import { dayRange, allPages } from '../dashboard/data'

export type Notice = {
  id: number; userId: number; plannedCheckOutAt: string; sentAt: string; acknowledgedAt: string | null
}

export function noticeHistory(storeId: number | undefined, day: string, signal: AbortSignal) {
  const endpoint = storeId ? '/checkout-notices?storeId=' + storeId + '&' : '/checkout-notices/me?'
  return allPages<Notice>(endpoint + dayRange(day), signal)
}

// These forms represent local Seoul time regardless of the browser's time zone.
export function seoulTimestamp(day: string, time: string) {
  return day + 'T' + (time.length === 5 ? time + ':00' : time) + '+09:00'
}

export function halfHours(day: string, eligible: (millis: number) => boolean) {
  return Array.from({ length: 48 }, (_, slot) => {
    const hours = String(Math.floor(slot / 2)).padStart(2, '0')
    return hours + (slot % 2 ? ':30' : ':00')
  }).filter(time => eligible(Date.parse(seoulTimestamp(day, time))))
}

export function employeeName(id: number, names: ReadonlyMap<number, string>) {
  return names.get(id) ?? '직원 #' + id
}
