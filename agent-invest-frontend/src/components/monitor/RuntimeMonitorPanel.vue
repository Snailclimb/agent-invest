<template>
  <section class="runtime-monitor">
    <h2>业务与运行状态</h2>
    <p class="scope">当前实例 · 最近 {{ runtime.windowMinutes }} 分钟（分钟桶）· 重启清空。状态表示最近一次结果，不是可用性承诺。</p>
    <el-alert v-if="snapshotExpired" title="业务快照已过期，以下为最后一次读取的统计，不能代表当前运行状态。" type="warning" :closable="false" />
    <el-tabs v-model="tab">
      <el-tab-pane v-for="group in groups" :key="group.id" :name="group.id" :label="group.label">
        <p class="scope">{{ group.note }}</p>
        <div class="signal-grid">
          <article v-for="item in runtime.signals.filter(s => s.group === group.id)" :key="item.id" class="signal-card">
            <header><h3>{{ item.label }}</h3><el-tag :type="state(item).type">{{ state(item).text }}</el-tag></header>
            <dl>
              <div><dt>成功 / 空结果</dt><dd>{{ count(item, 'SUCCESS') }} / {{ count(item, 'EMPTY') }}</dd></div>
              <div><dt>失败 / 超时 / 上游限流</dt><dd>{{ count(item, 'FAILED') }} / {{ count(item, 'TIMEOUT') }} / {{ count(item, 'RATE_LIMITED') }}</dd></div>
              <div><dt>部分 / 旧数据 / 口径拒绝</dt><dd>{{ count(item, 'PARTIAL') }} / {{ count(item, 'STALE') }} / {{ count(item, 'INCOMPATIBLE') }}</dd></div>
              <div><dt>准入拒绝 / 跳过 / 取消</dt><dd>{{ count(item, 'REJECTED') }} / {{ count(item, 'SKIPPED') }} / {{ count(item, 'CANCELLED') }}</dd></div>
              <div v-if="count(item, 'INVALID_DATA')"><dt>数据校验失败</dt><dd>{{ count(item, 'INVALID_DATA') }}</dd></div>
              <div><dt>窗口成功率</dt><dd>{{ item.successRate == null ? '暂无样本' : `${item.successRate.toFixed(1)}%` }}</dd></div>
              <div><dt>成功耗时 p95 上界</dt><dd>{{ item.p95UpperMs == null ? '样本或耗时数据不足' : `≤ ${item.p95UpperMs} ms` }}</dd></div>
              <div v-if="item.id === 'KLINE_LOAD'"><dt>备用源成功次数</dt><dd>{{ item.fallbacks || 0 }}</dd></div>
              <div v-if="group.id === 'ai'"><dt>额外模型尝试次数</dt><dd>{{ item.retries }}</dd></div>
              <div><dt>最近结果</dt><dd>{{ time(item.observedAt) }}</dd></div>
              <div><dt>最近成功</dt><dd>{{ time(item.lastSuccessAt) }}</dd></div>
              <div v-if="item.activeSince"><dt>本轮连续忙碌始于</dt><dd>{{ time(item.activeSince) }}</dd></div>
            </dl>
            <details v-if="item.quality" class="quality">
              <summary>数据质量与来源</summary>
              <p>{{ qualityText(item.quality, runtime.expectedDailyDate) }}</p>
              <dl>
                <div><dt>最近样本条数</dt><dd>{{ item.quality.rows }}</dd></div>
                <div><dt>数据日期 / 时间</dt><dd>{{ item.quality.dataDate || '未采集' }}</dd></div>
                <div><dt>采集时间</dt><dd>{{ time(item.quality.fetchedAt) }}</dd></div>
                <div><dt>来源 / 缓存</dt><dd>{{ item.quality.source }} / {{ item.quality.cacheTier }}</dd></div>
                <div><dt>价格 / 成交量口径</dt><dd>{{ item.quality.priceBasis }} / {{ item.quality.volumeUnit }}</dd></div>
                <div><dt>样本记录时间</dt><dd>{{ time(item.quality.observedAt) }}</dd></div>
              </dl>
            </details>
          </article>
        </div>
        <el-empty v-if="!runtime.signals.some(s => s.group === group.id)" description="没有已注册的观测能力" />
      </el-tab-pane>
      <el-tab-pane label="应用资源" name="resources">
        <p class="scope">每 30 秒采样，最多保留 31 个点。{{ resourceExpired ? '资源快照尚未采集或已过期，请勿视为当前值。' : `采样于 ${time(latest.observedAt)}` }}</p>
        <div class="resource-grid">
          <article v-for="item in latest?.measurements || []" :key="item.id" class="signal-card"><span>{{ item.label }}</span><strong>{{ resourceExpired ? '未知' : measurementText(item) }}</strong></article>
        </div>
        <div class="trend">
          <label for="monitor-trend">查看趋势</label>
          <select id="monitor-trend" v-model="trend"><option value="heap.used">堆内存</option><option value="process.cpu.usage">进程 CPU</option><option value="hikaricp.connections.pending">数据库连接等待</option><option value="agentinvest.market.kline.executor.queued">K 线排队</option><option value="agentinvest.sentiment.stream.pending">Stream 待确认</option></select>
          <svg v-if="points.length" viewBox="0 0 600 120" role="img" aria-label="所选指标最近十五分钟趋势，纵轴从零开始，各图独立缩放"><polyline v-for="(segment, index) in points" :key="index" :points="segment" fill="none" stroke="currentColor" stroke-width="2" /></svg>
          <p v-else class="scope">至少需要两个有效采样点才能展示趋势。</p>
          <p class="scope">{{ time(runtime.resources[0]?.observedAt) }} → {{ time(latest?.observedAt) }} · 纵轴从 0 至 {{ trendMax }}，缺失样本断开显示。</p>
        </div>
      </el-tab-pane>
    </el-tabs>
    <p class="scope">今日交易日历：{{ { OPEN: '交易日', CLOSED: '休市', UNKNOWN: '未知' }[runtime.tradingDay] || '未知' }}；最近已收盘交易日：{{ runtime.expectedDailyDate || '无法确认' }}。末柱日期仅用于核对，停牌、上市时间与盘中数据完整性需另行判断。</p>
    <p class="scope">成功率 =（成功 + 空结果）/（成功 + 空结果 + 部分 + 旧数据 + 失败 + 超时 + 上游限流 + 口径拒绝 + 校验失败）；准入拒绝、取消、跳过单列。p95 为固定直方图区间上界，至少 {{ runtime.minimumSamples }} 个有耗时的成功样本，超过 300 秒不估算。</p>
  </section>
</template>
<script setup>
import { computed, ref } from 'vue'
import { signalStatus, measurementText, qualityText, trendPoints } from '@/utils/runtimeMonitor'
const props = defineProps({ runtime: { type: Object, required: true }, now: { type: Number, required: true }, snapshotAt: { type: String, required: true } })
const snapshotExpired = computed(() => props.now - Date.parse(props.snapshotAt) >= 90000)
const state = item => snapshotExpired.value ? { text: '快照已过期', type: 'warning' } : signalStatus(item, props.now, props.runtime.windowMinutes)
const tab = ref('data'), trend = ref('heap.used')
const groups = [
  { id: 'data', label: '数据服务', note: '报价按一次批量查询统计；K 线查询包含缓存；共享抓取单列（从执行开始计时，不含线程池排队），备用源次数表示尝试多个来源后取得数据；资讯按每个来源的一次刷新统计。采集成功不等于交易数据完整。' },
  { id: 'source', label: '外部数据源', note: '仅记录应用实际发起的来源适配器调用，可能包含适配器内部重试，不代表 HTTP 请求次数。未调用的来源显示暂无观测。' },
  { id: 'task', label: '后台任务', note: '扫描完成不等于通知送达或每条记录成功。Stream 确认仅表示消息处理结束，失败也可能确认，需同时看消费结果和积压。' },
  { id: 'ai', label: 'AI 分析', note: '模型调用统计排除角色汇总；一次逻辑调用可有多次尝试。无样本时不主动调用收费模型。会话连续忙碌时间可用于排查长时间未结束的任务。' }
]
const count = (item, key) => item.counts?.[key] || 0
const time = value => value ? new Date(value).toLocaleString('zh-CN', { hour12: false }) : '—'
const latest = computed(() => props.runtime.resources.at(-1))
const resourceExpired = computed(() => !latest.value || props.now - Date.parse(latest.value.observedAt) >= 90000)
const points = computed(() => trendPoints(props.runtime.resources, trend.value))
const trendMax = computed(() => {
  const items = props.runtime.resources.flatMap(p => p.measurements.filter(m => m.id === trend.value && m.value != null))
  if (!items.length) return '未知'
  return measurementText({ ...items[0], value: Math.max(1, ...items.map(m => m.value)) })
})
</script>
<style scoped>
.runtime-monitor { margin-top:28px; }.runtime-monitor h2 { font-size:18px; }.scope { font-size:12px; line-height:1.7; color:var(--text-secondary); }
.signal-grid { display:grid; grid-template-columns:repeat(2,minmax(0,1fr)); gap:12px; }.signal-card { border:1px solid var(--border-primary); border-radius:10px; padding:16px; background:var(--bg-secondary); min-width:0; font-size:13px; }
.signal-card header { display:flex; flex-wrap:wrap; align-items:center; justify-content:space-between; gap:8px; }.signal-card h3 { font-size:14px; margin:0; }.signal-card dl { margin:12px 0 0; }.signal-card dl>div { display:flex; justify-content:space-between; gap:12px; padding:5px 0; }.signal-card dt { color:var(--text-secondary); }.signal-card dd { margin:0; text-align:right; overflow-wrap:anywhere; }.quality { border-top:1px solid var(--border-primary); margin-top:12px; padding-top:12px; }.quality summary { cursor:pointer; }.quality p { font-size:12px; line-height:1.7; }
.resource-grid { display:grid; grid-template-columns:repeat(3,minmax(0,1fr)); gap:12px; }.resource-grid strong { display:block; margin-top:8px; font-size:18px; }.trend { margin-top:20px; font-size:13px; }.trend select { margin-left:12px; padding:6px; color:var(--text-primary); background:var(--bg-secondary); border:1px solid var(--border-primary); border-radius:6px; }.trend svg { width:100%; height:160px; color:var(--color-primary, #00806d); margin-top:12px; }
@media(max-width:768px) { .signal-grid { grid-template-columns:1fr; }.resource-grid { grid-template-columns:repeat(2,minmax(0,1fr)); }.signal-card { padding:12px; }.signal-card dl>div { font-size:12px; } }
</style>
