import { defineConfig, loadEnv } from 'vite'
import vue from '@vitejs/plugin-vue'
import { globSync } from 'node:fs'
import path from 'path'
import { fileURLToPath } from 'node:url'
import AutoImport from 'unplugin-auto-import/vite'
import Components from 'unplugin-vue-components/vite'
import { ElementPlusResolver } from 'unplugin-vue-components/resolvers'

const apiProxyTarget = process.env.VITE_API_PROXY_TARGET || 'http://127.0.0.1:8888'
// The resolver injects style imports after Vite scans the lazy-loaded pages.
const elementPlusStyles = globSync('components/*/style/css.mjs', {
  cwd: path.dirname(fileURLToPath(import.meta.resolve('element-plus/es')))
}).map(file => 'element-plus/es/' + file.split(path.sep).join('/').replace(/\.mjs$/, ''))

export default defineConfig({
  cacheDir: process.env.VITE_CACHE_DIR || 'node_modules/.vite',
  optimizeDeps: {
    include: ['element-plus/es', ...elementPlusStyles]
  },
  plugins: [
    {
      name: 'local-login-prefill',
      apply: 'serve',
      config(config, { mode, isPreview }) {
        // 仅向本机开发服务提供显式配置的测试账号，避免共享预览和构建产物携带口令。
        if (mode !== 'development' || isPreview || !['127.0.0.1', 'localhost', '::1'].includes(config.server?.host)) return
        if (apiProxyTarget !== 'http://127.0.0.1:8888') return
        const { LOCAL_LOGIN_USERNAME: username, LOCAL_LOGIN_PASSWORD: password } =
          loadEnv(mode, import.meta.dirname, 'LOCAL_LOGIN_')
        if (username && password) {
          return { define: { 'import.meta.env.LOCAL_LOGIN': JSON.stringify({ username, password }) } }
        }
      }
    },
    vue(),
    AutoImport({
      resolvers: [ElementPlusResolver()]
    }),
    Components({
      resolvers: [ElementPlusResolver()]
    })
  ],
  resolve: {
    alias: {
      '@': path.resolve(import.meta.dirname, 'src')
    }
  },
  build: {
    chunkSizeWarningLimit: 1000,
    manifest: true
  },
  server: {
    port: 3000,
    proxy: {
      '/api': {
        target: apiProxyTarget,
        changeOrigin: true,
        secure: false,
        ws: true,
        configure: (proxy, options) => {
          proxy.on('error', (err, req, res) => {
            console.log('proxy error', err)
          })
          proxy.on('proxyReq', (proxyReq, req, res) => {
            console.log('Sending Request to the Target:', req.url)
          })
          proxy.on('proxyRes', (proxyRes, req, res) => {
            console.log('Received Response from the Target:', proxyRes.statusCode, req.url)
          })
        }
      }
    }
  }
})
