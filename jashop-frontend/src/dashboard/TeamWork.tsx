import { clockTime, post } from '../api'
import type { Board, Member, Store, User } from '../api'
import { Button, DataState } from '../ui/components'
import { memberStates } from './data'
import type { Run } from './data'
import type { LoadResult } from '../ui/useResource'

const operations = '/operations'
const transition = (id: number, action: string) => post(operations + '/activities/' + id + '/transition', { action })

export function TeamWork({ user, board, stores, run, reload }: {
  user: User; board: LoadResult<Board>; stores: Store[]; run: Run; reload: () => void
}) {
  const details = board.status === 'ready' ? board.data : undefined
  const members = details?.members ?? []
  const storeNames = new Map(stores.map(store => [store.id, store.name]))
  return <>
    <div className="section-title"><h2>직원 현황</h2><Button variant="secondary" onClick={reload}>새로고침</Button></div>
    {!!details?.stores.length && <div className="counts">{details.stores.map(store =>
      <div key={store.id}><span>{store.name}</span><strong>현장 {store.onsiteCount}명</strong></div>)}</div>}
    <DataState result={board} retry={reload} label="직원 현황" />
    {details && !members.length && <p>표시할 근무 중인 직원이 없습니다.</p>}
    <div className="members">{members.map(member => <article key={member.userId} className="member">
      <div className="member-title"><strong>{member.name}</strong><span className={member.onsiteStoreId ? 'tag onsite' : 'tag away'}>{memberStates[member.state] ?? member.state}</span></div>
      {member.title && <p>{member.title}</p>}
      <small>{member.destination ?? storeNames.get(member.teamStoreId)} · {clockTime(member.changedAt)}</small>
      <MemberActions member={member} user={user} run={run} reload={reload} />
      {member.stockFetchId && <a className="ui-button ui-button--secondary" href="#/tasks/fetch">가져오기 보기</a>}
    </article>)}</div>
    <TaskForm user={user} members={members} working={members.some(member => member.userId === user.id)} run={run} reload={reload} />
  </>
}

function MemberActions({ member, user, run, reload }: { member: Member; user: User; run: Run; reload: () => void }) {
  const own = member.userId === user.id
  const supervisor = user.role === 'MANAGER' || (user.role === 'ASSISTANT_MANAGER' && user.homeStoreId === member.teamStoreId)
  const action = (key: string, label: string) => <button type="button" onClick={() => run(async () => {
    await transition(member.activityId!, key)
    reload()
  })}>{label}</button>
  if (!member.activityId) return null
  return <div className="actions">
    {own && ['TASK_ASSIGNED', 'SUPPORT_ASSIGNED'].includes(member.state) && action('START', '출발')}
    {supervisor && ['TASK_ASSIGNED', 'SUPPORT_ASSIGNED'].includes(member.state) && action('CANCEL', '배정 취소')}
    {own && member.state === 'SUPPORT_OUTBOUND' && action('ARRIVE', '도착')}
    {((own && member.state === 'TASK_OUTBOUND') || (supervisor && member.state === 'SUPPORT_ARRIVED')) && action('FINISH', '업무 완료')}
    {own && ['TASK_RETURNING', 'SUPPORT_RETURNING'].includes(member.state) && action('RETURN', '복귀 확인')}
  </div>
}

function TaskForm({ user, members, working, run, reload }: { user: User; members: Member[]; working: boolean; run: Run; reload: () => void }) {
  const assignable = members.filter(m => m.userId !== user.id && m.onsiteStoreId &&
    (user.role === 'MANAGER' || (user.role === 'ASSISTANT_MANAGER' && m.teamStoreId === user.homeStoreId)))
  if (!working && !assignable.length) return null
  return <section className="panel"><h2>현장 업무 등록</h2>
    <form onSubmit={event => {
      event.preventDefault()
      const form = event.currentTarget
      const data = new FormData(form)
      run(async () => {
        await post(operations + '/tasks', { workerId: Number(data.get('worker')) || user.id, title: data.get('title'), destination: data.get('destination') })
        form.reset()
        reload()
      })
    }}>
      <label>담당자<select name="worker" required defaultValue={working ? user.id : ''}>
        {!working && <option value="" disabled>선택</option>}
        {working && <option value={user.id}>나 · 바로 시작</option>}
        {assignable.map(member => <option key={member.userId} value={member.userId}>{member.name} · 배정</option>)}
      </select></label>
      <label>할 일<input name="title" placeholder="예: 택배 발송" required maxLength={100} /></label>
      <label>장소<input name="destination" placeholder="예: 우체국" required maxLength={100} /></label>
      <button className="primary">등록</button>
    </form>
  </section>
}

