import { useCallback, useState } from 'react'

/** 계정에 속한 상태. 계정(owner)이 바뀌면 그 렌더부터 처음 값이 되고, 이전 계정의 늦은 응답으로 바꾸려는 시도는 버려요. */
export function useAccountState<T>(owner: number | undefined, initial: T) {
  const [held, setHeld] = useState({ owner, value: initial })
  if (held.owner !== owner) setHeld({ owner, value: initial })
  const set = useCallback((next: T | ((previous: T) => T)) => setHeld(current => current.owner === owner
    ? { owner, value: typeof next === 'function' ? (next as (previous: T) => T)(current.value) : next }
    : current), [owner])
  return [held.owner === owner ? held.value : initial, set] as const
}
