import { useEffect, useEffectEvent, useState } from 'react'

export type LoadResult<T> =
  | { status: 'loading' }
  | { status: 'ready'; data: T }
  | { status: 'error'; message: string }

export function useResource<T>(key: string, load: (signal: AbortSignal) => Promise<T>) {
  const [revision, setRevision] = useState(0)
  const [result, setResult] = useState<{ key: string; value: LoadResult<T> }>()
  const loadCurrent = useEffectEvent(load)

  useEffect(() => {
    const controller = new AbortController()
    void loadCurrent(controller.signal).then(
      data => {
        if (!controller.signal.aborted) setResult({ key, value: { status: 'ready', data } })
      },
      (error: unknown) => {
        if (!controller.signal.aborted) setResult({
          key, value: { status: 'error', message: error instanceof Error ? error.message : '데이터를 불러오지 못했습니다.' },
        })
      },
    )
    return () => controller.abort()
  }, [key, revision])

  const value: LoadResult<T> = result?.key === key ? result.value : { status: 'loading' }
  const reload = () => setRevision(previous => previous + 1)
  return { value, reload, invalidate: () => { setResult(undefined); reload() } }
}
