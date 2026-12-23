import { defineConfig } from 'vite'
import react from '@vitejs/plugin-react'
import tailwindcss from '@tailwindcss/vite'

export default defineConfig({
  plugins: [react(), tailwindcss()],
  // 서버의 CORS_ALLOWED_ORIGIN과 같은 주소여야 한다.
  server: { port: 5173, strictPort: true },
})
