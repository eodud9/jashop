import { useState } from 'react'
import type { FormEvent } from 'react'
import { ArrowRight, Hash, Store as StoreIcon, UserRound } from 'lucide-react'
import { api, ApiError, clockTime, post } from '../api'
import type { Page, Store } from '../api'
import type { Run } from '../dashboard/data'
import { Button, Card, DataState, Feedback, Field, StatusBadge } from '../ui/components'
import { useResource } from '../ui/useResource'
import type { LoadResult } from '../ui/useResource'
import './management.css'

export type RegisteredStore = Store & { code: string }
type Applicant = { id: number; name: string; email: string; createdAt: string }
type PendingPage = Page<Applicant> & { page: number }
type Decision = 'approve' | 'reject'

type StoreData = {
  stores: LoadResult<RegisteredStore[]>
  reloadStores: () => void
  run: Run
}

export function StoreManagement({ stores, reloadStores, run }: StoreData) {
  const [registered, setRegistered] = useState<RegisteredStore>()
  const [fields, setFields] = useState<Record<string, string>>({})

  function create(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const form = event.currentTarget
    const data = new FormData(form)
    const code = String(data.get('code') ?? '').trim()
    const name = String(data.get('name') ?? '').trim()
    setRegistered(undefined)
    setFields({})
    if (!code || !name) {
      setFields({ ...(!code && { code: '매장 코드를 입력해 주세요.' }), ...(!name && { name: '매장 이름을 입력해 주세요.' }) })
      return
    }
    run(async () => {
      try {
        const store = await post<RegisteredStore>('/stores', { code, name })
        setRegistered(store)
        form.reset()
        reloadStores()
      } catch (error) {
        if (error instanceof ApiError) {
          setFields(error.code === 'DUPLICATE_STORE_CODE' ? { ...error.fields, code: error.message } : error.fields)
        }
        throw error
      }
    })
  }

  return <div className="management-grid">
    <section aria-labelledby="store-create-title">
      <Card className="management-card">
        <h2 id="store-create-title">매장 등록</h2>
        <p className="content-note">등록한 매장은 직원 가입을 승인할 때 소속 매장으로 지정할 수 있습니다.</p>
        <form className="management-form" onSubmit={create}>
          <Field id="store-code" label="매장 코드" name="code" required maxLength={40} error={fields.code}
            hint="매장을 구분하는 고유 코드입니다." icon={<Hash size={19} />} />
          <Field id="store-name" label="매장 이름" name="name" required maxLength={120} error={fields.name}
            icon={<StoreIcon size={19} />} />
          <Button type="submit">매장 등록</Button>
        </form>
        {registered && <div className="management-result">
          <Feedback tone="success">{registered.name} 매장을 등록했습니다.</Feedback>
          <a className="management-link" href="#/profile/users">가입 심사로 이동 <ArrowRight size={16} aria-hidden="true" /></a>
        </div>}
      </Card>
    </section>
    <section className="management-stack" aria-labelledby="store-list-title">
      <h2 id="store-list-title">활성 매장</h2>
      <DataState result={stores} retry={reloadStores} label="활성 매장" />
      {stores.status === 'ready' && (!stores.data.length
        ? <Card className="management-card"><p className="content-note">등록된 활성 매장이 없습니다.</p></Card>
        : <ul className="management-list">{stores.data.map(store =>
          <li key={store.id}><Card className="management-row">
            <span className="home-row-icon"><StoreIcon size={20} aria-hidden="true" /></span>
            <div><strong>{store.name}</strong><p className="content-note">코드 {store.code}</p></div>
          </Card></li>)}</ul>)}
    </section>
  </div>
}

export function ApplicantManagement({ stores, reloadStores, run }: StoreData) {
  const [page, setPage] = useState(0)
  const [selection, setSelection] = useState<{ id: number; mode: Decision }>()
  const [result, setResult] = useState<{ message: string; employeeId?: number; storeId?: number }>()
  const applicants = useResource('pending-users:' + page, async signal => {
    const load = (index: number) => api<PendingPage>('/admin/users/pending?size=20&page=' + index, { signal })
    const result = await load(page)
    const last = Math.max(0, result.totalPages - 1)
    return page > last ? load(last) : result
  })

  function movePage(next: number) {
    setSelection(undefined)
    if (page === next) applicants.invalidate()
    else setPage(next)
  }

  function decide(event: FormEvent<HTMLFormElement>, applicant: Applicant, mode: Decision) {
    event.preventDefault()
    const data = new FormData(event.currentTarget)
    setResult(undefined)
    const homeStoreId = Number(data.get('store'))
    const visible = applicants.value.status === 'ready' ? applicants.value.data : undefined
    run(async () => {
      try {
        if (mode === 'approve') {
          const role = data.get('role')
          if (role !== 'STAFF' && role !== 'ASSISTANT_MANAGER') throw new Error('배정할 역할을 선택해 주세요.')
          if (stores.status !== 'ready' || !stores.data.some(store => store.id === homeStoreId)) {
            throw new Error('활성 소속 매장을 선택해 주세요.')
          }
          await post('/admin/users/' + applicant.id + '/approve', { role, homeStoreId })
        } else {
          const reason = String(data.get('reason') ?? '').trim()
          await post('/admin/users/' + applicant.id + '/reject', { reason: reason || null })
        }
        setResult(mode === 'approve' ? {
          message: applicant.name + '님의 가입을 승인했습니다. 직원 ID #' + applicant.id,
          employeeId: applicant.id,
          storeId: homeStoreId,
        } : { message: applicant.name + '님의 가입 요청을 거절했습니다.' })
        movePage(visible?.content.length === 1 && visible.page > 0 ? visible.page - 1 : visible?.page ?? 0)
      } catch (error) {
        if (error instanceof ApiError) {
          if (error.code === 'USER_NOT_PENDING') movePage(visible?.page ?? 0)
          if (error.code === 'STORE_INACTIVE' || error.code === 'STORE_NOT_FOUND') reloadStores()
        }
        throw error
      }
    })
  }

  const pending = applicants.value.status === 'ready' ? applicants.value.data : undefined
  return <section className="management-stack" aria-labelledby="applicant-list-title">
    <div className="management-heading"><h2 id="applicant-list-title">가입 승인 대기{pending && ` ${pending.totalElements.toLocaleString('ko-KR')}명`}</h2>
      <Button variant="secondary" onClick={applicants.reload}>다시 조회</Button></div>
    {result && <div>
      <Feedback tone="success">{result.message}</Feedback>
      {result.employeeId && <a className="management-link" href={'#/work?employee=' + result.employeeId + '&store=' + result.storeId}>
        이 직원의 근무 일정 등록 <ArrowRight size={16} aria-hidden="true" />
      </a>}
    </div>}
    {stores.status === 'ready' && !stores.data.length && <Card className="management-card">
      <strong>승인에 사용할 활성 매장이 없습니다.</strong>
      <p className="content-note">직원을 승인하기 전에 소속으로 지정할 매장을 등록해 주세요.</p>
      <a className="management-link" href="#/profile/stores">매장 등록으로 이동 <ArrowRight size={16} aria-hidden="true" /></a>
    </Card>}
    <DataState result={applicants.value} retry={applicants.reload} label="가입 요청" />
    {pending && (!pending.content.length
      ? <Card className="management-card"><p className="content-note">승인 대기 중인 가입 요청이 없습니다.</p></Card>
      : <ul className="management-list">{pending.content.map(applicant => {
        const mode = selection?.id === applicant.id ? selection.mode : undefined
        const formId = 'applicant-decision-' + applicant.id
        return <li key={applicant.id}><Card className="management-card applicant-card">
          <div className="management-row">
            <span className="home-row-icon"><UserRound size={20} aria-hidden="true" /></span>
            <div className="applicant-details">
              <strong>{applicant.name}</strong>
              <p className="content-note">{applicant.email}</p>
              <p className="content-note">{clockTime(applicant.createdAt)} 신청</p>
            </div>
            <StatusBadge tone="pending">승인 대기</StatusBadge>
          </div>
          <div className="management-actions">
            <Button variant="secondary" aria-expanded={mode === 'approve'} aria-controls={mode === 'approve' ? formId : undefined}
              onClick={() => setSelection(mode === 'approve' ? undefined : { id: applicant.id, mode: 'approve' })}>승인</Button>
            <Button variant="secondary" aria-expanded={mode === 'reject'} aria-controls={mode === 'reject' ? formId : undefined}
              onClick={() => setSelection(mode === 'reject' ? undefined : { id: applicant.id, mode: 'reject' })}>거절</Button>
          </div>
          {mode && <form key={mode} id={formId} className="management-form applicant-decision"
            onSubmit={event => decide(event, applicant, mode)}>
            {mode === 'approve' ? <>
              <label>배정할 역할<select name="role" required defaultValue="">
                <option value="" disabled>역할 선택</option><option value="STAFF">직원</option><option value="ASSISTANT_MANAGER">부매니저</option>
              </select></label>
              {stores.status === 'ready' ? <label>소속 매장<select name="store" required defaultValue="" disabled={!stores.data.length}>
                <option value="" disabled>매장 선택</option>
                {stores.data.map(store => <option value={store.id} key={store.id}>{store.name} · {store.code}</option>)}
              </select></label> : <DataState result={stores} retry={reloadStores} label="활성 매장" />}
            </> : <label>거절 사유 (선택)<textarea name="reason" maxLength={500} rows={3} /></label>}
            <div className="management-actions">
              <Button variant="secondary" onClick={() => setSelection(undefined)}>취소</Button>
              <Button type="submit" className={mode === 'reject' ? 'decision-reject' : undefined}
                disabled={mode === 'approve' && (stores.status !== 'ready' || !stores.data.length)}>
                {mode === 'approve' ? '승인 확정' : '거절 확정'}
              </Button>
            </div>
          </form>}
        </Card></li>
      })}</ul>)}
    {pending && pending.totalPages > 1 && <nav className="management-pagination" aria-label="가입 심사 페이지">
      <Button variant="secondary" disabled={pending.page === 0} onClick={() => movePage(pending.page - 1)}>이전</Button>
      <span>{pending.page + 1} / {pending.totalPages} 페이지</span>
      <Button variant="secondary" disabled={pending.page + 1 === pending.totalPages} onClick={() => movePage(pending.page + 1)}>다음</Button>
    </nav>}
  </section>
}
