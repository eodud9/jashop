const origin = import.meta.env.VITE_API_ORIGIN ?? 'http://localhost:8080'
const base = origin + '/api/v1'
let accessToken: string | undefined
let rotating: Promise<Session> | undefined

export type User = { id: number; name: string; role: 'STAFF' | 'ASSISTANT_MANAGER' | 'MANAGER'; homeStoreId: number | null }
type Session = { accessToken: string; user: User }
export type Page<T> = { content: T[]; totalPages: number }
export type Store = { id: number; name: string }
export type Member = {
  userId: number; name: string; teamStoreId: number; onsiteStoreId: number | null; state: string
  title: string | null; destination: string | null; changedAt: string; activityId: number | null; stockFetchId: number | null
}
export type Board = { viewerTeamId: number | null; stores: (Store & { onsiteCount: number })[]; members: Member[] }

class ApiError extends Error {
  constructor(message: string) { super(message) }
}

async function decode<T>(response: Response): Promise<T> {
  if (!response.ok) {
    const error = await response.json().catch(() => null)
    throw new ApiError(error?.message ?? '요청을 처리하지 못했습니다.')
  }
  return response.status === 204 ? undefined as T : response.json()
}

async function cookieCommand<T>(route: string, body?: unknown): Promise<T> {
  const csrf = await decode<{ token: string; headerName: string }>(
    await fetch(base + '/auth/csrf', { credentials: 'include' }),
  )
  return decode<T>(await fetch(base + '/auth/' + route, {
    method: 'POST', credentials: 'include',
    headers: { [csrf.headerName]: csrf.token, ...(body === undefined ? {} : { 'Content-Type': 'application/json' }) },
    body: body === undefined ? undefined : JSON.stringify(body),
  }))
}

function remember(session: Session) {
  accessToken = session.accessToken
  return session
}

export async function login(email: string, password: string) {
  return remember(await cookieCommand<Session>('login', { email, password })).user
}

export async function logout() {
  await cookieCommand('logout')
  accessToken = undefined
}

function refresh() {
  if (!rotating) {
    const rotate = () => cookieCommand<Session>('refresh')
    rotating = (navigator.locks ? navigator.locks.request('jashop-refresh', rotate) : rotate())
      .then(remember).finally(() => { rotating = undefined })
  }
  return rotating
}

export async function api<T>(path: string, options: RequestInit = {}): Promise<T> {
  const usedToken = accessToken
  const request = () => {
    const headers = new Headers(options.headers)
    if (accessToken) headers.set('Authorization', 'Bearer ' + accessToken)
    return fetch(base + path, { ...options, headers })
  }
  let response = await request()
  if (response.status === 401 && usedToken) {
    if (accessToken === usedToken) await refresh()
    response = await request()
  }
  return decode<T>(response)
}

export function post<T>(path: string, body?: unknown, headers?: HeadersInit) {
  const requestHeaders = new Headers(headers)
  if (body !== undefined) requestHeaders.set('Content-Type', 'application/json')
  return api<T>(path, { method: 'POST', headers: requestHeaders, body: body === undefined ? undefined : JSON.stringify(body) })
}

export function clockTime(value: string) {
  return new Intl.DateTimeFormat('ko-KR', {
    timeZone: 'Asia/Seoul', month: 'numeric', day: 'numeric', hour: '2-digit', minute: '2-digit',
  }).format(new Date(value))
}
