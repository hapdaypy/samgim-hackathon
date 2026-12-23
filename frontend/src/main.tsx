import React from 'react'
import ReactDOM from 'react-dom/client'
import { isApp, startApp } from './native'
import { returnToApp } from './server/return-to-app'
import './index.css'

async function start() {
  if (returnToApp()) return
  if (isApp) {
    document.documentElement.classList.add('app')
    await startApp()
  }
  // 약관, 개인정보 처리방침, 탈퇴 안내는 로그인과 상관없이 주소로 열려요.
  const { documentAt } = await import('./documents')
  const page = documentAt(window.location.pathname)
  if (page) { ReactDOM.createRoot(document.getElementById('root')!).render(page); return }
  // 불러오는 순간 저장된 로그인과 주소를 읽으므로 앱 준비가 끝난 뒤에 불러요.
  const { default: App } = await import('./App')
  ReactDOM.createRoot(document.getElementById('root')!).render(
    <React.StrictMode>
      <App />
    </React.StrictMode>,
  )
}
void start()
