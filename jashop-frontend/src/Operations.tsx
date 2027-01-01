import { useState } from 'react'
import { api, clockTime, post } from './api'
import type { Member, Page, Store, User } from './api'
import { DataState } from './ui/components'
import type { Run } from './dashboard/data'
import { useResource } from './ui/useResource'

type Product = { id: number; name: string; category: string | null }
type Variant = { id: number; sku: string; size: string | null; color: string | null; productName: string }
type StockLocation = { storageLocationId: number; name: string; type: string; lastVerifiedQuantity: number | null; lastVerifiedAt: string | null }

export function Inventory({ run, enabled, initialKeyword }: { run: Run; enabled: boolean; initialKeyword: string }) {
  const [keyword, setKeyword] = useState(initialKeyword || undefined)
  const results = useResource('products:' + (keyword ?? ''), async signal => {
    if (keyword === undefined) return []
    return (await api<Page<Product>>('/products?size=100&keyword=' + encodeURIComponent(keyword), { signal })).content
  })
  const products = results.value.status === 'ready' ? results.value.data : []
  const [variants, setVariants] = useState<Variant[]>([])
  const [optionsFor, setOptionsFor] = useState<Product>()
  const [variant, setVariant] = useState<Variant>()
  const [locations, setLocations] = useState<StockLocation[]>([])
  const [confirmation, setConfirmation] = useState('')
  const loadStock = async (id: number) => setLocations((await api<{ locations: StockLocation[] }>(`/product-variants/${id}/stock-records`)).locations)

  return <><h2>상품 검색</h2>
    <form className="toolbar" onSubmit={event => {
      event.preventDefault()
      const next = String(new FormData(event.currentTarget).get('keyword') ?? '').trim()
      if (next === keyword) results.reload()
      setKeyword(next)
      setOptionsFor(undefined)
      setVariant(undefined)
      setConfirmation('')
    }}><label>상품명·SKU·옵션 검색<input name="keyword" type="search" placeholder="예: 유니폼"
      maxLength={100} defaultValue={initialKeyword} /></label><button className="primary">검색</button></form>
    {keyword !== undefined && <DataState result={results.value} retry={results.reload} label="상품 검색" />}
    {keyword !== undefined && results.value.status === 'ready' && !products.length && <p>검색 결과가 없습니다.</p>}
    {products.length > 0 && <div className="choices">{products.map(product => <button key={product.id}
      aria-pressed={optionsFor?.id === product.id} onClick={() => run(async () => {
        const list = await api<Page<Variant>>(`/products/${product.id}/variants?size=100`)
        setOptionsFor(product); setVariants(list.content); setVariant(undefined); setConfirmation('')
      })}>{product.name}</button>)}</div>}
    {optionsFor && <section className="panel"><h2>{optionsFor.name} 옵션</h2>
      <div className="choices">{variants.map(option => <button key={option.id} aria-pressed={variant?.id === option.id}
        onClick={() => run(async () => { await loadStock(option.id); setVariant(option); setConfirmation('') })}>
        {[option.size, option.color, option.sku].filter(Boolean).join(' · ')}
      </button>)}</div>
    </section>}
    {variant && <section className="panel"><h2>{variant.productName} · {variant.sku}</h2>
      <div className="members">{locations.map(location => <article key={location.storageLocationId} className="member">
        <strong>{location.name}</strong>
        <p>{location.lastVerifiedQuantity == null ? '미확인' : `마지막 확인 ${location.lastVerifiedQuantity}개`}</p>
        {location.lastVerifiedAt && <small>{clockTime(location.lastVerifiedAt)}</small>}
        {enabled && <form className="inline-form" onSubmit={event => {
          event.preventDefault()
          const form = event.currentTarget
          const quantity = Number(new FormData(form).get('verified'))
          run(async () => {
            await post('/stock-verifications', { productVariantId: variant.id, storageLocationId: location.storageLocationId, verifiedQuantity: quantity })
            form.reset(); await loadStock(variant.id)
          })
        }}><label>직접 센 수량<input name="verified" type="number" min="0" required /></label><button>기록</button></form>}
      </article>)}</div>
      {enabled && locations.some(location => location.type === 'SHARED_EXTERNAL') && <form className="toolbar" onSubmit={event => {
        event.preventDefault()
        const form = event.currentTarget
        const data = new FormData(form)
        run(async () => {
          await post('/stock-fetch-requests', { productVariantId: variant.id,
            storageLocationId: Number(data.get('location')), requestedQuantity: Number(data.get('quantity')) })
          form.reset(); setConfirmation('가져오기 요청을 보냈습니다.')
        })
      }}>
        <label>가져올 창고<select name="location">{locations.filter(location => location.type === 'SHARED_EXTERNAL').map(location =>
          <option key={location.storageLocationId} value={location.storageLocationId}>{location.name}</option>)}</select></label>
        <label>필요 수량<input name="quantity" type="number" min="1" max="2147483647" defaultValue="1" required /></label>
        <button className="primary">가져오기 요청</button>
      </form>}
      {confirmation && <p role="status">{confirmation}</p>}
    </section>}
  </>
}

type Fetch = {
  id: number; productVariantId: number; storageLocationId: number; requestedQuantity: number; actualQuantity: number | null
  assignedTo: number | null; status: string; outboundAt: string | null; departedAt: string | null; returnedAt: string | null
}
const fetchLabels: Record<string, string> = {
  REQUESTED: '수락 대기', ACCEPTED: '수락됨', IN_TRANSIT: '전달 중', COMPLETED: '전달 완료',
  UNAVAILABLE: '확보 불가', CANCELLED: '해제됨',
}

export function Requests({ user, store, stores, run, reloadBoard }: {
  user: User; store: number | null | undefined; stores: Store[]; run: Run; reloadBoard: () => Promise<void>
}) {
  const [selected, setSelected] = useState(store)
  const [requests, setRequests] = useState<Fetch[]>([])
  const [products, setProducts] = useState<Record<number, Variant>>({})
  const [locations, setLocations] = useState<Record<number, string>>({})
  const [loaded, setLoaded] = useState(false)
  async function load(id: number | null | undefined = selected) {
    if (!id) return
    const [page, locationList] = await Promise.all([
      api<Page<Fetch>>(`/stock-fetch-requests?storeId=${id}&size=100`),
      api<Page<{ id: number; name: string }>>('/storage-locations?type=SHARED_EXTERNAL&size=100'),
    ])
    const variants = await Promise.all([...new Set(page.content.map(row => row.productVariantId))].map(async id =>
      [id, await api<Variant>('/product-variants/' + id).catch(() => null)] as const))
    setProducts(Object.fromEntries(variants.filter((row): row is readonly [number, Variant] => row[1] !== null)))
    setLocations(Object.fromEntries(locationList.content.map(location => [location.id, location.name])))
    setRequests(page.content)
    setLoaded(true)
  }
  const command = (id: number, action: string, body?: unknown) => run(async () => {
    await post(`/stock-fetch-requests/${id}/${action}`, body)
    await Promise.all([load(), reloadBoard()])
  })
  const supervisor = user.role === 'MANAGER' || (user.role === 'ASSISTANT_MANAGER' && user.homeStoreId === selected)
  return <><div className="section-title"><h2>가져오기 요청</h2>
    <button disabled={!selected} onClick={() => run(() => load())}>요청 조회</button></div>
    {user.role === 'MANAGER' && <label>매장<select value={selected ?? ''} onChange={event => {
      const id = Number(event.target.value)
      setSelected(id); setRequests([]); setLoaded(false)
      run(() => load(id))
    }}><option value="">선택</option>{stores.map(item => <option key={item.id} value={item.id}>{item.name}</option>)}</select></label>}
    {!selected && <p>근무 매장이 있어야 팀 요청을 볼 수 있습니다.</p>}
    {loaded && !requests.length && <p>가져오기 요청이 없습니다.</p>}
    <div className="members">{requests.map(request => {
      const variant = products[request.productVariantId]
      const own = request.assignedTo === user.id
      const zeroReturning = request.status === 'UNAVAILABLE' && request.outboundAt && !request.returnedAt
      const releasedAway = request.status === 'CANCELLED' && (request.outboundAt || request.departedAt) && !request.returnedAt
      return <article className="member" key={request.id}>
        <div className="member-title"><strong>{variant ? `${variant.productName} · ${variant.sku}` : `옵션 #${request.productVariantId}`}</strong>
          <span className="tag">{zeroReturning ? '확보 불가 · 복귀 중' : fetchLabels[request.status]}</span></div>
        <p>{locations[request.storageLocationId] ?? `창고 #${request.storageLocationId}`} · 요청 {request.requestedQuantity}개
          {request.actualQuantity != null && ` · 확보 ${request.actualQuantity}개`}</p>
        {request.status === 'REQUESTED' && selected === store && <button onClick={() => command(request.id, 'accept')}>수락</button>}
        {own && request.status === 'ACCEPTED' && !request.outboundAt &&
          <button className="primary" onClick={() => command(request.id, 'depart')}>창고로 출발</button>}
        {own && request.status === 'ACCEPTED' && request.outboundAt && <form className="toolbar" onSubmit={event => {
          event.preventDefault()
          const values = new FormData(event.currentTarget)
          command(request.id, 'pickup', { actualQuantity: Number(values.get('actual')), remainingQuantity: Number(values.get('remaining')) })
        }}>
          <label>실제 확보 수량<input name="actual" type="number" min="0" max={request.requestedQuantity} required /></label>
          <label>창고 잔여 수량<input name="remaining" type="number" min="0" required /></label>
          <button className="primary">확보 기록 후 복귀</button>
        </form>}
        {own && request.status === 'IN_TRANSIT' && <button className="primary" onClick={() => command(request.id, 'complete')}>전달·복귀 완료</button>}
        {own && (zeroReturning || releasedAway) && <button className="primary" onClick={() => command(request.id, 'return')}>매장 복귀 확인</button>}
        {supervisor && (['ACCEPTED', 'IN_TRANSIT'].includes(request.status) || zeroReturning) &&
          <details><summary>담당 업무 해제</summary><form onSubmit={event => {
            event.preventDefault()
            command(request.id, 'release', { reason: new FormData(event.currentTarget).get('reason') })
          }}><label>해제 사유<input name="reason" required maxLength={250} /></label><button>해제</button></form></details>}
      </article>
    })}</div></>
}

type SupportRequest = { id: number; requestingStoreId: number; sourceStoreId: number; headcount: number; state: string }

export function Support({ user, stores, members, run, reloadBoard }: {
  user: User; stores: Store[]; members: Member[]; run: Run; reloadBoard: () => Promise<void>
}) {
  const [requests, setRequests] = useState<SupportRequest[]>([])
  const [loaded, setLoaded] = useState(false)
  const base = '/operations/support-requests'
  const name = (id: number) => stores.find(store => store.id === id)?.name ?? `매장 #${id}`
  async function load() {
    setRequests(await api<SupportRequest[]>(base + (user.role === 'MANAGER' ? '' : `?storeId=${user.homeStoreId}`)))
    setLoaded(true)
  }
  return <><div className="section-title"><h2>매장 지원</h2><button onClick={() => run(load)}>요청 조회</button></div>
    <section className="panel"><h2>인력 요청</h2><form className="toolbar" onSubmit={event => {
      event.preventDefault()
      const data = new FormData(event.currentTarget)
      run(async () => {
        await post(base, { requestingStoreId: Number(data.get('to') ?? user.homeStoreId),
          sourceStoreId: Number(data.get('from')), headcount: Number(data.get('headcount')) })
        await load()
      })
    }}>
      {user.role === 'MANAGER' && <label>지원 받을 매장<select name="to" required>
        <option value="">선택</option>{stores.map(store => <option key={store.id} value={store.id}>{store.name}</option>)}</select></label>}
      <label>인력을 보낼 매장<select name="from" required><option value="">선택</option>
        {stores.filter(store => store.id !== user.homeStoreId).map(store => <option key={store.id} value={store.id}>{store.name}</option>)}</select></label>
      <label>요청 인원<input name="headcount" min="1" max="100" type="number" defaultValue="1" required /></label>
      <button className="primary">지원 요청</button>
    </form></section>
    {loaded && !requests.length && <p>지원 요청이 없습니다.</p>}
    <div className="members">{requests.map(request => <article className="member" key={request.id}>
      <strong>{name(request.sourceStoreId)} → {name(request.requestingStoreId)} · {request.headcount}명</strong>
      <p>{{ REQUESTED: '승인 대기', APPROVED: '배정 완료', REJECTED: '거절' }[request.state]}</p>
      {request.state === 'REQUESTED' && (user.role === 'MANAGER' || request.sourceStoreId === user.homeStoreId) &&
        <form onSubmit={event => {
          event.preventDefault()
          const workerIds = new FormData(event.currentTarget).getAll('worker').map(Number)
          run(async () => { await post(`${base}/${request.id}/decision`, { approve: true, workerIds }); await Promise.all([load(), reloadBoard()]) })
        }}>
          <label>지원 직원<select multiple name="worker" required>
            {members.filter(member => member.state === 'ONSITE' && member.onsiteStoreId === request.sourceStoreId).map(member =>
              <option key={member.userId} value={member.userId}>{member.name}</option>)}
          </select></label>
          <div className="actions"><button className="primary">승인·배정</button>
            <button type="button" onClick={() => run(async () => { await post(`${base}/${request.id}/decision`, { approve: false, workerIds: [] }); await load() })}>거절</button></div>
        </form>}
    </article>)}</div></>
}
