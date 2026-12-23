// Android 앱(Capacitor)에서만 하는 일. 웹에서는 isApp이 false이고 아무것도 하지 않아요.
import { Capacitor, registerPlugin } from '@capacitor/core'
import { App } from '@capacitor/app'

export const isApp = Capacitor.isNativePlatform()
/** 카카오 로그인 뒤 브라우저에서 앱으로 돌아오는 주소의 경로. AndroidManifest.xml의 intent-filter와 같아야 해요. 이 주소는 public/.well-known/assetlinks.json으로 확인된 우리 앱만 열 수 있어요. */
export const APP_KAKAO_PATH = '/auth/kakao/app'

/** Keystore로 암호화해서 저장하는 값 하나(android의 SessionVaultPlugin). */
const vault = registerPlugin<{ get(): Promise<{ value: string | null }>; set(options: { value: string }): Promise<void>; clear(): Promise<void> }>('SessionVault')
let saved: string | null = null
let writing: Promise<unknown> = Promise.resolve()
function write(action: () => Promise<void>) { writing = writing.then(action).catch(error => console.error('로그인을 저장하지 못했어요.', error)) }

/** localStorage처럼 바로 읽고 쓰는 로그인 저장소. 앱을 열 때 읽어 두고, 쓸 때는 차례로 암호화해 저장해요. */
export const sessionVault: Pick<Storage, 'getItem' | 'setItem' | 'removeItem'> = {
  getItem: () => saved,
  setItem: (_key, value) => { saved = value; write(() => vault.set({ value })) },
  removeItem: () => { saved = null; write(() => vault.clear()) },
}

/** 화면을 그리기 전에 한 번 불러요. */
export async function startApp() {
  try { saved = (await vault.get()).value } catch (error) { console.error('저장한 로그인을 읽지 못했어요.', error) }
  await App.addListener('backButton', ({ canGoBack }) => {
    const dialog = [...document.querySelectorAll<HTMLDialogElement>('dialog[open]')].at(-1)
    // 창이 열려 있으면 Esc를 누른 것과 같게 닫아요.
    if (dialog) { if (dialog.dispatchEvent(new Event('cancel', { cancelable: true }))) dialog.close() }
    else if (canGoBack) window.history.back()
    else void App.minimizeApp()
  })
  // 웹에서 카카오가 /auth/kakao로 돌아온 것과 똑같이 이어가요.
  await App.addListener('appUrlOpen', ({ url }) => {
    const { protocol, pathname, search } = new URL(url)
    if (protocol === 'https:' && pathname === APP_KAKAO_PATH) window.location.replace(`/auth/kakao${search}`)
  })
}
