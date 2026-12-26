<template>
  <div class="monitor-page">
    <PageHeader title="系统监控" subtitle="查看基础设施、数据源、后台任务与 AI 分析的运行状态。" />
    <div class="monitor-toolbar">
      <div class="monitor-scope">
        当前实例 · {{ snapshot?.instanceId || '—' }}
        <span>每轮检测结束后 {{ snapshot?.intervalSeconds || 30 }} 秒再次采样</span>
        <span>本次请求耗时 {{ requestDurationMs == null ? '—' : `${requestDurationMs} ms` }}</span>
      </div>
      <div class="monitor-actions">
        <el-switch v-model="autoRefresh" active-text="自动刷新" aria-label="自动刷新监控状态" :disabled="terminal" @change="schedule" />
        <el-button :loading="loading" :disabled="terminal" @click="refresh">刷新状态</el-button>
      </div>
    </div>
    <el-alert v-if="error" :title="error" type="error" :closable="false" show-icon />
    <el-alert v-if="!error && !snapshot && loading" title="正在读取监控快照…" type="info" :closable="false" />
    <div v-if="snapshot" class="monitor-grid" :aria-busy="loading">
      <section v-for="item in snapshot.components" :key="item.id" class="monitor-card">
        <header><h2>{{ item.label }}</h2><el-tag :type="status(item).type">{{ status(item).text }}</el-tag></header>
        <p class="monitor-description">{{ item.scope }}</p>
        <p v-if="!['OK', 'NOT_CHECKED', 'DISABLED'].includes(item.code)" class="monitor-code">{{ errorText[item.code] || '检查失败' }} · {{ item.code }}</p>
        <dl>
          <div><dt>最近检查</dt><dd>{{ formatTime(item.observedAt) }}</dd></div>
          <div><dt>最近成功</dt><dd>{{ formatTime(item.lastSuccessAt) }}</dd></div>
          <div><dt>探针耗时</dt><dd>{{ item.elapsedMs == null ? '—' : `${item.elapsedMs} ms` }}</dd></div>
          <div><dt>采样状态</dt><dd>{{ item.code === 'DISABLED' ? '已关闭' : item.checking ? '检查中' : '等待下一次采样' }}</dd></div>
        </dl>
        <div v-if="item.measurements?.max != null" class="monitor-pool">
          <span>连接池 {{ item.measurements.active }} / {{ item.measurements.max }} 使用中</span>
          <span>空闲 {{ item.measurements.idle }} · 等待 {{ item.measurements.pending }}</span>
        </div>
      </section>
    </div>
    <div v-if="snapshot" class="monitor-footnote">
      <span>快照读取于 {{ receivedAt }}</span>
      <span>服务启动于 {{ formatTime(snapshot.startedAt) }}</span>
      <span>状态来自当前实例，刷新按钮不会额外发起数据库或外网检测。</span>
    </div>
    <RuntimeMonitorPanel v-if="snapshot?.runtime" :key="snapshot.bootId" :runtime="snapshot.runtime" :now="serverNow" :snapshot-at="snapshot.serverTime" />
    <el-alert class="monitor-boundary" title="监控范围" description="数据库检查为只读，Redis 检查为 PING。业务统计来自当前实例真实调用；刷新只读取快照，不触发抓取、模型调用或任务补跑。" type="info" :closable="false" />
  </div>
</template>

<script setup>
import { onMounted, onBeforeUnmount, ref } from 'vue'
import RuntimeMonitorPanel from '@/components/monitor/RuntimeMonitorPanel.vue'
import PageHeader from '@/components/PageHeader.vue'
import { systemMonitorApi } from '@/api/systemMonitor'
import { monitorStatus, monitorFailure } from '@/utils/monitorState'

const snapshot = ref(null)
const loading = ref(false)
const autoRefresh = ref(true)
const terminal = ref(false)
const error = ref('')
const requestDurationMs = ref(null)
const receivedAt = ref('—')
const serverNow = ref(Date.now())
const errorText = { TIMEOUT: '检测超过预算', CONNECTION_FAILED: '连接获取失败', QUERY_FAILED: '只读查询失败', BUSINESS_READ_FAILED: '业务表访问失败', PING_FAILED: 'Redis PING 失败', CHECK_FAILED: '检查失败' }
let timer, clockTimer, controller, alive = true, sampleServerTime = 0, sampleLocalTime = 0
const formatTime = value => value ? new Date(value).toLocaleString('zh-CN', { hour12: false }) : '—'
const status = item => monitorStatus(item, serverNow.value)
const schedule = () => {
  clearTimeout(timer)
  if (alive && autoRefresh.value && !terminal.value && !document.hidden) timer = setTimeout(refresh, 30000)
}
const refresh = async () => {
  if (!alive || loading.value || terminal.value) return
  clearTimeout(timer)
  loading.value = true
  requestDurationMs.value = null
  controller = new AbortController()
  try {
    const result = await systemMonitorApi.overview(controller.signal, duration => {
      if (alive) requestDurationMs.value = duration
    })
    if (!alive) return
    snapshot.value = result.data
    sampleServerTime = Date.parse(result.data.serverTime)
    sampleLocalTime = performance.now()
    serverNow.value = sampleServerTime
    receivedAt.value = formatTime(new Date())
    error.value = ''
  } catch (failure) {
    if (!alive) return
    const state = monitorFailure(failure)
    error.value = state.message
    terminal.value = state.terminal
    if (state.terminal) { snapshot.value = null; autoRefresh.value = false }
  } finally {
    if (alive) { loading.value = false; schedule() }
  }
}
const onVisibility = () => {
  clearTimeout(timer)
  if (!document.hidden && autoRefresh.value) refresh()
}
onMounted(() => {
  refresh()
  document.addEventListener('visibilitychange', onVisibility)
  clockTimer = setInterval(() => {
    if (sampleServerTime) serverNow.value = sampleServerTime + performance.now() - sampleLocalTime
  }, 1000)
})
onBeforeUnmount(() => {
  alive = false
  controller?.abort()
  clearTimeout(timer)
  clearInterval(clockTimer)
  document.removeEventListener('visibilitychange', onVisibility)
})
</script>

<style scoped>
.monitor-page :deep(.page-header) { position:static; }
.monitor-page { padding:24px; max-width:1280px; margin:0 auto; color:var(--text-primary); }
.monitor-toolbar, .monitor-actions, .monitor-card header { display:flex; align-items:center; justify-content:space-between; gap:16px; }
.monitor-toolbar { margin:16px 0; flex-wrap:wrap; }
.monitor-scope { font-size:14px; }.monitor-scope span { display:block; font-size:12px; color:var(--text-secondary); margin-top:4px; }
.monitor-grid { display:grid; grid-template-columns:repeat(2,minmax(0,1fr)); gap:16px; margin:16px 0; }
.monitor-card { background:var(--bg-secondary); border:1px solid var(--border-primary); border-radius:12px; padding:20px; min-width:0; }
.monitor-card h2 { margin:0; font-size:18px; }.monitor-description { color:var(--text-secondary); font-size:13px; line-height:1.7; min-height:44px; }
.monitor-code { font-size:13px; overflow-wrap:anywhere; }.monitor-card dl { margin:0; }
.monitor-card dl > div { display:flex; gap:12px; justify-content:space-between; padding:8px 0; font-size:13px; }
.monitor-card dt { color:var(--text-secondary); flex-shrink:0; }.monitor-card dd { margin:0; text-align:right; overflow-wrap:anywhere; }
.monitor-pool { margin-top:12px; border-top:1px solid var(--border-primary); padding-top:12px; display:flex; flex-wrap:wrap; justify-content:space-between; gap:8px; font-size:12px; }
.monitor-footnote { display:flex; flex-direction:column; gap:6px; font-size:12px; color:var(--text-secondary); }.monitor-boundary { margin-top:20px; }
@media(max-width:768px) { .monitor-page { padding:12px; }.monitor-grid { grid-template-columns:1fr; }.monitor-card { padding:16px; }.monitor-actions { width:100%; }.monitor-description { min-height:0; } }
</style>
