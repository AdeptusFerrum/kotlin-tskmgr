import { defineConfig } from 'vite'
import react from '@vitejs/plugin-react'

export default defineConfig(({ command }) => ({
  plugins: [react()],
  base: command === 'build' ? '/app/' : '/',
  server: {
    port: 5173,
    strictPort: true,
    proxy: {
      '/auth': 'http://127.0.0.1:8080',
      '/tasks': 'http://127.0.0.1:8080',
      '/workspaces': 'http://127.0.0.1:8080',
      '/analytics': 'http://127.0.0.1:8080',
      '/calendar': 'http://127.0.0.1:8080',
      '/audit': 'http://127.0.0.1:8080',
      '/search': 'http://127.0.0.1:8080',
      '/notifications': 'http://127.0.0.1:8080',
      '/health': 'http://127.0.0.1:8080',
      '/docs': 'http://127.0.0.1:8080',
      '/openapi.yaml': 'http://127.0.0.1:8080',
      '/ws': { target: 'ws://127.0.0.1:8080', ws: true },
    },
  },
  build: {
    outDir: '../src/main/resources/web',
    emptyOutDir: true,
    sourcemap: false,
  },
}))
