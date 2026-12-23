import { useEffect, useState } from 'react'
import { getAnalysis } from './analysis-api'
import type { Report } from './model'
import { errorText } from './use-action'

/** 첨부된 측정 결과. 전체 결과(result)가 없으면 id로 불러와요. */
export function useAttached(result: Report | undefined, id: number | undefined) {
  const [loaded, setLoaded] = useState<{ id: number; result?: Report; error?: string }>()
  const [attempt, setAttempt] = useState(0)
  const wanted = result ? undefined : id
  useEffect(() => {
    if (wanted === undefined) return
    let live = true
    setLoaded(undefined)
    getAnalysis(wanted).then(found => { if (live) setLoaded({ id: wanted, result: found }) }, error => { if (live) setLoaded({ id: wanted, error: errorText(error) }) })
    return () => { live = false }
  }, [wanted, attempt])
  const current = loaded && loaded.id === wanted ? loaded : undefined
  return { result: result ?? current?.result, error: current?.error ?? '', retry: () => setAttempt(n => n + 1) }
}
