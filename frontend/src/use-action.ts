import { useCallback, useRef, useState } from 'react'
import { ApiError } from './server/api'

export const errorText = (error: unknown) => error instanceof ApiError ? error.message : '처리하지 못했어요. 잠시 뒤 다시 시도해 주세요.'
/** 처리 중에는 같은 동작을 다시 시작하지 않고, 실패하면 이유를 알려요. 성공하면 true를 돌려줘요. */
export function useAction(onError?: (message: string) => void) {
  const [pending, setPending] = useState(false), [error, setError] = useState('')
  const running = useRef(false)
  const run = useCallback(async (action: () => Promise<unknown> | void) => {
    if (running.current) return false
    running.current = true
    setError('')
    // 곧바로 끝나는 동작(체험 모드)은 '처리 중' 화면을 그리지 않아요.
    const timer = window.setTimeout(() => setPending(true))
    try { await action(); return true }
    catch (e) { setError(errorText(e)); onError?.(errorText(e)); return false }
    finally { running.current = false; window.clearTimeout(timer); setPending(false) }
  }, [onError])
  return { pending, error, setError, run }
}
