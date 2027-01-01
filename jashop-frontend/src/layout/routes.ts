import { useSyncExternalStore } from 'react'
import type { User } from '../api'

export const destinations = ['/home', '/work', '/products', '/tasks', '/profile'] as const
export type Destination = typeof destinations[number]
export const taskSections = [
  { path: '/tasks', title: '직원 현황' },
  { path: '/tasks/fetch', title: '가져오기' },
  { path: '/tasks/support', title: '매장 지원' },
] as const
export const profileSections = [
  { path: '/profile', title: '내 계정' },
  { path: '/profile/stores', title: '매장 관리' },
  { path: '/profile/users', title: '가입 심사' },
] as const
const workSections = [
  { path: '/work', title: '근무 일정' },
  { path: '/work/notices', title: '퇴근 안내' },
  { path: '/work/approvals', title: '퇴근 기록 승인' },
  { path: '/work/me', title: '내 근무 기록' },
] as const
export type Route = Destination | typeof workSections[number]['path'] | typeof taskSections[number]['path'] | typeof profileSections[number]['path']

const subscribe = (listener: () => void) => {
  window.addEventListener('hashchange', listener)
  return () => window.removeEventListener('hashchange', listener)
}
const hash = () => window.location.hash

export function useWorkspaceRoute(role: User['role']) {
  const [path, query] = useSyncExternalStore(subscribe, hash).slice(1).split('?', 2)
  const taskLinks = taskSections.filter(section => section.path !== '/tasks/support' || role !== 'STAFF')
  const profileLinks = role === 'MANAGER' ? profileSections : profileSections.slice(0, 1)
  const workLinks = role === 'ASSISTANT_MANAGER' ? workSections : role === 'MANAGER' ? workSections.filter(item => item.path === '/work' || item.path === '/work/me') : []
  const route = destinations.find(item => item === path) ?? taskLinks.find(item => item.path === path)?.path
    ?? profileLinks.find(item => item.path === path)?.path
    ?? workLinks.find(item => item.path === path)?.path
    ?? (path.startsWith('/tasks/') ? '/tasks' : path.startsWith('/profile/') ? '/profile' : path.startsWith('/work/') ? '/work' : '/home')
  const destination = destinations.find(item => item === route) ?? (route.startsWith('/profile/') ? '/profile' : route.startsWith('/work/') ? '/work' : '/tasks')
  const params = new URLSearchParams(query)
  const keyword = (params.get('q') ?? '').slice(0, 100).trim()
  const requestedStore = Number(params.get('store'))
  const preferredStoreId = Number.isSafeInteger(requestedStore) && requestedStore > 0 ? requestedStore : undefined
  const employee = Number(params.get('employee'))
  const employeeId = Number.isSafeInteger(employee) && employee > 0 ? employee : undefined
  return { route, destination, keyword, employeeId, preferredStoreId, taskLinks, profileLinks, workLinks }
}

export const roleLabels: Record<User['role'], string> = { STAFF: '직원', ASSISTANT_MANAGER: '부매니저', MANAGER: '매니저' }
