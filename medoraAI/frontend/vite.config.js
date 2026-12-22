import react from '@vitejs/plugin-react'
import { defineConfig } from 'vite'

// https://vite.dev/config/
export default defineConfig({
  plugins: [react()],
  // 5174 so it can run next to the pharmacy UI (which uses 5173)
  server: { port: 5174 },
})
