// Dev-only fixture. The real page is mounted; its only API is replaced before mounting.
import { createApp, h, ref } from 'vue'
import { createRouter, createMemoryHistory } from 'vue-router'
import ElementPlus from 'element-plus'
import 'element-plus/dist/index.css'
import '../../src/style.css'
import SystemMonitor from '../../src/views/SystemMonitor.vue'
import { systemMonitorApi } from '../../src/api/systemMonitor'
import { monitorFixtureData } from './monitorFixtureData'

const mode = ref('正常'), calls = ref(0)
systemMonitorApi.overview = async () => {
  calls.value++
  if (mode.value === '断网') throw Error('isolated offline')
  if (mode.value === '无权限') throw Object.assign(Error('isolated forbidden'), { code: 403 })
  return monitorFixtureData(mode.value)
}
const router = createRouter({ history: createMemoryHistory(), routes: [{ path: '/', component: { render: () => null } }] })
createApp({ setup() {
  const version = ref(0)
  return () => h('div', [
    h('div', { style: 'padding:12px;display:flex;flex-wrap:wrap;gap:8px' }, [
      ...['正常', '首次检测', '超时', '过期', '断网', '无权限'].map(value =>
        h('button', { onClick: () => { mode.value = value } }, value)),
      h('button', { onClick: () => { mode.value = '正常'; version.value++ } }, '重新进入'),
      h('span', { 'data-testid': 'calls' }, `请求次数 ${calls.value} · 下次响应 ${mode.value}`)
    ]), h(SystemMonitor, { key: version.value })
  ])
} }).use(ElementPlus).use(router).mount('#app')
