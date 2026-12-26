// Deterministic API fixture shared by component and routed browser checks.
export function monitorFixtureData(mode = '正常') {
  const now = Date.now()
  return { data: { instanceId: '隔离测试', bootId: 'fixture', startedAt: new Date(now - 60000).toISOString(),
    serverTime: new Date(now).toISOString(), intervalSeconds: 30,
    runtime: {
      windowMinutes: 15, minimumSamples: 20, tradingDay: 'CLOSED', expectedDailyDate: '2026-09-30',
      signals: [
        ['QUOTE', 'data', '报价查询', 'STALE'], ['KLINE', 'data', 'K 线查询', 'SUCCESS'],
        ['NEWS', 'data', '资讯来源刷新', 'PARTIAL'], ['KLINE_SINA', 'source', '新浪 · K 线', 'SUCCESS'],
        ['KLINE_BAIDU', 'source', '百度 · K 线', 'TIMEOUT'], ['NEWS_CLS', 'source', '财联社 · 资讯', 'UNKNOWN'],
        ['STREAM', 'task', '舆情预热消费', 'FAILED'], ['STREAM_ACK', 'task', 'Stream 确认', 'SUCCESS'],
        ['ANALYSIS', 'ai', '股票分析会话', 'SUCCESS'], ['MODEL', 'ai', '股票分析模型调用', 'TIMEOUT']
      ].map(([id, group, label, status]) => ({ id, group, label, status,
        observedAt: status === 'UNKNOWN' ? null : new Date(now - 1000).toISOString(), lastSuccessAt: null,
        counts: { SUCCESS: 24, FAILED: 2, STALE: 1, TIMEOUT: 1, REJECTED: 2 }, successRate: 85.7,
        p95UpperMs: status === 'UNKNOWN' ? null : 1000, retries: 2, active: id === 'ANALYSIS' ? 1 : 0,
        activeSince: id === 'ANALYSIS' ? new Date(now - 1200000).toISOString() : null,
        quality: group !== 'data' ? null : { observedAt: new Date(now - 1000).toISOString(),
          dataDate: '2026-09-30', fetchedAt: new Date(now - 20000).toISOString(), source: 'Sina',
          period: 'day', cacheTier: status === 'STALE' ? 'redis-stale' : 'loader',
          priceBasis: 'UNADJUSTED', volumeUnit: 'UNKNOWN', rows: 180, stale: status === 'STALE' }
      })),
      resources: Array.from({ length: 31 }, (_, i) => ({ observedAt: new Date(now - (30-i)*30000).toISOString(),
        measurements: [ { id: 'heap.used', label: '堆内存使用', value: (200+i*2)*1048576, unit: 'bytes' },
          { id: 'process.cpu.usage', label: '进程 CPU', value: .15, unit: 'ratio' },
          { id: 'agentinvest.sentiment.stream.pending', label: 'Stream 待确认', value: i === 16 ? null : 5, unit: 'count' } ] }))
    },
    components: ['PostgreSQL', 'Redis'].map(label => ({ id: label.toLowerCase(), label,
      status: mode === '首次检测' ? 'UNKNOWN' : mode === '超时' ? 'DOWN' : 'UP',
      code: mode === '首次检测' ? 'NOT_CHECKED' : mode === '超时' ? 'TIMEOUT' : 'OK',
      scope: '隔离数据，不访问数据库或 Redis',
      observedAt: mode === '首次检测' ? null : new Date(now).toISOString(),
      expiresAt: mode === '首次检测' ? null : new Date(now + (mode === '过期' ? -1000 : 4000)).toISOString(),
      lastSuccessAt: null, elapsedMs: null, checking: mode === '超时', measurements: {} })) } }
}
