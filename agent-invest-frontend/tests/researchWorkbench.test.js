import assert from 'node:assert/strict'
import test from 'node:test'

import {
  getDailyFundFlowPoints,
  isSafeResearchUrl,
  mapFundFlowSeries,
  resolveResearchSectionState,
  shouldUseResearchCache,
  toResearchChartTime
} from '../src/utils/researchWorkbench.js'
import { createResearchWorkbenchState } from '../src/composables/researchWorkbenchState.js'

test('研究分区状态覆盖加载、刷新、成功、空、降级和错误', () => {
  assert.equal(resolveResearchSectionState({ status: 'idle' }), 'idle')
  assert.equal(resolveResearchSectionState({ status: 'loading' }), 'loading')
  assert.equal(resolveResearchSectionState({ status: 'refreshing' }), 'refreshing')
  assert.equal(resolveResearchSectionState({ status: 'SUCCESS' }), 'success')
  assert.equal(resolveResearchSectionState({ status: 'EMPTY' }), 'empty')
  assert.equal(resolveResearchSectionState({ status: 'DEGRADED' }), 'degraded')
  assert.equal(resolveResearchSectionState({ status: 'FAILED' }), 'error')
})

test('仅在可缓存状态且未超过 TTL 时复用研究结果', () => {
  const now = Date.parse('2026-07-11T10:30:00+08:00')
  assert.equal(shouldUseResearchCache({ status: 'SUCCESS', loadedAt: now - 29_000 }, now, 30_000), true)
  assert.equal(shouldUseResearchCache({ status: 'SUCCESS', loadedAt: now - 30_000 }, now, 30_000), true)
  assert.equal(shouldUseResearchCache({ status: 'EMPTY', loadedAt: now - 30_001 }, now, 30_000), false)
  assert.equal(shouldUseResearchCache({ status: 'FAILED', loadedAt: now - 1_000 }, now, 30_000), false)
})

test('资金流映射过滤非法点并按时间升序', () => {
  assert.deepEqual(mapFundFlowSeries([
    { time: '10:00', mainNet: '20', largeNet: '8' },
    { time: '10:00', mainNet: '21', largeNet: '9' },
    { time: '', mainNet: 10 },
    { time: '09:30', mainNet: '-5', largeNet: null },
    { time: '09:45', mainNet: 'bad' }
  ]), [
    { time: '09:30', mainNet: -5, largeNet: null },
    { time: '10:00', mainNet: 21, largeNet: 9 }
  ])
})

test('图表时间始终归一为 UNIX 秒', () => {
  assert.equal(toResearchChartTime('2026-07-10', 0), 1783641600)
  assert.equal(toResearchChartTime('2026-07-10 15:00', 0), 1783666800)
  assert.equal(typeof toResearchChartTime('bad-time', 2), 'number')
})

test('资金工作台只读取日级数据', () => {
  const daily = [{ time: '2026-07-10' }]
  assert.deepEqual(getDailyFundFlowPoints({
    minute: [{ time: '15:00' }],
    daily
  }), daily)
  assert.deepEqual(getDailyFundFlowPoints({ minute: [{ time: '15:00' }] }), [])
})

test('研究资讯链接只允许 http 和 https', () => {
  assert.equal(isSafeResearchUrl('https://example.com/report'), true)
  assert.equal(isSafeResearchUrl('http://example.com/news'), true)
  assert.equal(isSafeResearchUrl('javascript:alert(1)'), false)
  assert.equal(isSafeResearchUrl('file:///tmp/report'), false)
  assert.equal(isSafeResearchUrl('/relative/report'), false)
  assert.equal(isSafeResearchUrl(''), false)
})

test('同一规范化股票分区复用同一个 Promise 和网络请求', async () => {
  const pending = deferred()
  let calls = 0
  const state = createState(() => {
    calls += 1
    return pending.promise
  })

  const first = state.loadSection('SH600519', 'quote')
  const second = state.loadSection('600519', 'quote')
  assert.equal(first, second)
  assert.equal(calls, 1)

  pending.resolve(snapshot('600519', 'quote', 'SUCCESS', { price: 1200 }))
  await first
  assert.equal(state.getEntry('sh600519', 'quote').data.price, 1200)
})

test('概览立即请求行情，停留 350 毫秒后并行请求财务和画像基础', t => {
  t.mock.timers.enable({ apis: ['setTimeout'] })
  const calls = []
  const state = createState((code, section, signal, refresh, background) => {
    calls.push({ section, refresh, background })
    return snapshot(code, section, 'SUCCESS', {})
  })
  const stop = state.loadOverview('600519')
  assert.deepEqual(calls, [{ section: 'quote', refresh: false, background: false }])
  t.mock.timers.tick(349)
  assert.equal(calls.length, 1)
  t.mock.timers.tick(1)
  assert.deepEqual(calls[1], { section: 'financials', refresh: false, background: true })
  assert.deepEqual(calls[2], { section: 'profile-basic', refresh: false, background: true })
  assert.equal(calls.length, 3)
  stop()
})

test('画像基础返回后才异步拉取概念，基础失败也照常拉取且不再请求旧画像分区', async t => {
  t.mock.timers.enable({ apis: ['setTimeout'] })
  for (const basicStatus of ['SUCCESS', 'FAILED']) {
    const requests = []
    const state = createState((code, section, signal, refresh, background) => {
      const pending = deferred()
      requests.push({ ...pending, code, section, refresh, background })
      return pending.promise
    })
    const stop = state.loadOverview('600519')
    advanceToProfileBasic(t)
    await flush()
    assert.deepEqual(requests.map(request => request.section), ['quote', 'financials', 'profile-basic'])

    requests[2].resolve(snapshot('600519', 'profile-basic', basicStatus,
      basicStatus === 'SUCCESS' ? { basic: { industry: '白酒' } } : null))
    await flush()
    const concepts = requests.filter(request => request.section === 'profile-concepts')
    assert.deepEqual(
      concepts.map(request => [request.code, request.refresh, request.background]),
      [['600519', false, true]]
    )
    assert.equal(requests.some(request => request.section === 'profile'), false)
    stop()
  }
})

test('画像基础命中缓存时不再等待，概念未缓存则直接补拉', async t => {
  t.mock.timers.enable({ apis: ['setTimeout'] })
  const responses = [
    snapshot('600519', 'quote', 'SUCCESS', { price: 1200 }),
    snapshot('600519', 'financials', 'SUCCESS', []),
    snapshot('600519', 'profile-basic', 'SUCCESS', { basic: { industry: '白酒' } }),
    snapshot('600519', 'profile-concepts', 'FAILED', null),
    snapshot('600519', 'profile-concepts', 'SUCCESS', { concepts: { conceptTags: ['白酒'] } })
  ]
  let calls = 0
  const requested = []
  const state = createState((code, section) => {
    requested.push(section)
    return Promise.resolve(responses[calls++])
  })
  const stopFirst = state.loadOverview('600519')
  advanceToProfileBasic(t)
  await flush()
  assert.deepEqual(requested, ['quote', 'financials', 'profile-basic', 'profile-concepts'])
  assert.equal(state.getEntry('600519', 'profile-concepts').status, 'FAILED')

  const stopSecond = state.loadOverview('600519')
  advanceToProfileBasic(t)
  await flush()
  assert.deepEqual(requested,
    ['quote', 'financials', 'profile-basic', 'profile-concepts', 'profile-concepts'])
  assert.deepEqual(state.getEntry('600519', 'profile-concepts').data.concepts.conceptTags, ['白酒'])
  stopSecond()
})

test('离开概览时取消尚未发出的财务或画像请求', t => {
  t.mock.timers.enable({ apis: ['setTimeout'] })
  const calls = []
  const state = createState((code, section) => {
    calls.push([code, section])
    return snapshot(code, section, 'SUCCESS', {})
  })
  const stopFirst = state.loadOverview('600519')
  stopFirst()
  const stopSecond = state.loadOverview('600000')
  t.mock.timers.tick(349)
  stopSecond()
  t.mock.timers.tick(500)
  assert.deepEqual(calls, [['600519', 'quote'], ['600000', 'quote']])
})

test('离开概览后画像基础迟到的返回不再触发概念请求，回来后命中缓存并补拉概念', async t => {
  t.mock.timers.enable({ apis: ['setTimeout'] })
  const requests = []
  const state = createState((code, section, signal) => {
    const pending = deferred()
    requests.push({ ...pending, section, signal })
    return pending.promise
  })
  const stopFirst = state.loadOverview('600519')
  advanceToProfileBasic(t)
  stopFirst()
  requests[2].resolve(snapshot('600519', 'profile-basic', 'SUCCESS', { basic: { industry: '白酒' } }))
  await flush()
  assert.deepEqual(requests.map(request => request.section), ['quote', 'financials', 'profile-basic'])
  assert.equal(state.getEntry('600519', 'profile-basic').data.basic.industry, '白酒')

  const stopSecond = state.loadOverview('600519')
  advanceToProfileBasic(t)
  await flush()
  assert.deepEqual(requests.map(request => request.section),
    ['quote', 'financials', 'profile-basic', 'profile-concepts'])
  stopSecond()
})

test('快速切股时旧股票的基础响应不写回，也不再触发概念请求', async t => {
  t.mock.timers.enable({ apis: ['setTimeout'] })
  const requests = []
  const state = createState((code, section, signal) => {
    const pending = deferred()
    requests.push({ ...pending, code, section, signal })
    return pending.promise
  })
  const stopFirst = state.loadOverview('600519')
  advanceToProfileBasic(t)
  stopFirst()
  state.invalidateStock('600519')
  const stopSecond = state.loadOverview('600000')
  advanceToProfileBasic(t)
  const oldBasic = requests.find(request => request.code === '600519' && request.section === 'profile-basic')
  assert.equal(oldBasic.signal.aborted, true)
  oldBasic.resolve(snapshot('600519', 'profile-basic', 'SUCCESS', { basic: { industry: '白酒' } }))
  await flush()
  assert.equal(state.getEntry('600519', 'profile-basic').data, null)

  requests
    .find(request => request.code === '600000' && request.section === 'profile-basic')
    .resolve(snapshot('600000', 'profile-basic', 'SUCCESS', { basic: { industry: '银行' } }))
  await flush()
  assert.equal(state.getEntry('600000', 'profile-basic').data.basic.industry, '银行')
  assert.deepEqual(
    requests.filter(request => request.section === 'profile-concepts').map(request => request.code),
    ['600000']
  )
  stopSecond()
})

test('切股失效会一并取消该股票尚未触发的概念请求', async t => {
  t.mock.timers.enable({ apis: ['setTimeout'] })
  const requests = []
  const state = createState((code, section) => {
    const pending = deferred()
    requests.push({ ...pending, section })
    return pending.promise
  })
  state.loadOverview('600519')
  advanceToProfileBasic(t)
  state.invalidateStock('sh600519')
  requests[2].resolve(snapshot('600519', 'profile-basic', 'SUCCESS', {}))
  await flush()
  assert.equal(requests.some(request => request.section === 'profile-concepts'), false)
})

test('手动刷新公司画像同时前台刷新基础和概念，迟到的后台响应不覆盖', async t => {
  t.mock.timers.enable({ apis: ['setTimeout'] })
  const requests = []
  const state = createState((code, section, signal, refresh, background) => {
    const pending = deferred()
    requests.push({ ...pending, section, signal, refresh, background })
    return pending.promise
  })
  const stop = state.loadOverview('600519')
  advanceToProfileBasic(t)
  requests[2].resolve(snapshot('600519', 'profile-basic', 'SUCCESS', { basic: { industry: '白酒' } }))
  await flush()
  const backgroundConcepts = requests[3]
  assert.equal(backgroundConcepts.section, 'profile-concepts')

  const refreshing = state.refreshProfile('600519')
  assert.equal(backgroundConcepts.signal.aborted, true)
  assert.deepEqual(
    requests.slice(4).map(request => [request.section, request.refresh, request.background]),
    [['profile-basic', true, false], ['profile-concepts', true, false]]
  )

  backgroundConcepts.resolve(
    snapshot('600519', 'profile-concepts', 'SUCCESS', { concepts: { conceptTags: ['旧数据'] } })
  )
  await flush()
  assert.equal(state.getEntry('600519', 'profile-concepts').data, null)

  requests[4].resolve(snapshot('600519', 'profile-basic', 'SUCCESS', { basic: { industry: '白酒' } }))
  requests[5].resolve(
    snapshot('600519', 'profile-concepts', 'SUCCESS', { concepts: { conceptTags: ['新能源'] } })
  )
  const [basicEntry, conceptEntry] = await refreshing
  assert.equal(basicEntry.data.basic.industry, '白酒')
  assert.deepEqual(conceptEntry.data.concepts.conceptTags, ['新能源'])
  stop()
})

test('概念板块失败、重试、空态和降级都不影响已展示的基础资料', async () => {
  const responses = [
    snapshot('600519', 'profile-basic', 'SUCCESS', { basic: { industry: '白酒' } }),
    snapshot('600519', 'profile-concepts', 'FAILED', null,
      [{ name: 'concepts', status: 'FAILED', message: '上游限流' }]),
    snapshot('600519', 'profile-concepts', 'EMPTY', { concepts: {} }),
    snapshot('600519', 'profile-concepts', 'DEGRADED', { concepts: { conceptTags: ['白酒'] } }, [
      { name: 'concepts-cache', status: 'SUCCESS', stale: true, fetchedAt: '2026-07-11T10:00:00+08:00' }
    ])
  ]
  let calls = 0
  const state = createState(() => Promise.resolve(responses[calls++]))
  await state.loadSection('600519', 'profile-basic')
  const basicEntry = state.getEntry('600519', 'profile-basic')

  await state.loadSection('600519', 'profile-concepts')
  const conceptEntry = state.getEntry('600519', 'profile-concepts')
  assert.equal(conceptEntry.status, 'FAILED')
  assert.equal(conceptEntry.errorMessage, '上游限流')

  await state.refreshSection('600519', 'profile-concepts')
  assert.equal(conceptEntry.status, 'EMPTY')

  await state.refreshSection('600519', 'profile-concepts')
  assert.equal(conceptEntry.status, 'DEGRADED')
  assert.deepEqual(conceptEntry.data.concepts.conceptTags, ['白酒'])
  assert.equal(conceptEntry.sources[0].stale, true)
  assert.equal(conceptEntry.sources[0].fetchedAt, '2026-07-11T10:00:00+08:00')

  // 只重试概念板块，不重发基础资料。
  assert.equal(calls, 4)
  assert.equal(basicEntry.status, 'SUCCESS')
  assert.equal(basicEntry.data.basic.industry, '白酒')
})

test('财务标签和手动刷新均可接管后台请求，迟到结果不覆盖前台', async () => {
  for (const refresh of [false, true]) {
    const requests = []
    const state = createState((code, section, signal, force, background) => {
      const pending = deferred()
      requests.push({ ...pending, signal, force, background })
      return pending.promise
    })
    const preload = () => state.loadSection('sh600519', 'financials', { background: true })
    const background = preload()
    assert.equal(preload(), background)
    const foreground = refresh
      ? state.refreshSection('600519', 'financials')
      : state.loadSection('600519', 'financials')
    assert.notEqual(background, foreground)
    assert.equal(requests[0].signal.aborted, true)
    assert.equal(preload(), foreground)
    assert.equal(state.loadSection('600519', 'financials'), foreground)
    assert.deepEqual(requests.map(r => [r.force, r.background]), [[false, true], [refresh, false]])

    requests[1].resolve(snapshot('600519', 'financials', 'SUCCESS', [{ reportDate: '2026-09-30' }]))
    const entry = await foreground
    requests[0].resolve(snapshot('600519', 'financials', 'FAILED', null))
    await background
    assert.equal(entry.status, 'SUCCESS')
    assert.equal(entry.data[0].reportDate, '2026-09-30')
  }
})

test('切股失效后旧响应不会写回', async () => {
  const pending = deferred()
  const state = createState(() => pending.promise)
  const request = state.loadSection('600519', 'quote')

  state.invalidateStock('sh600519')
  pending.resolve(snapshot('600519', 'quote', 'SUCCESS', { price: 1200 }))
  await request

  assert.equal(state.getEntry('600519', 'quote').data, null)
  assert.equal(state.getEntry('600519', 'quote').status, 'loading')
})

test('刷新资金流时快速切回同一股票会重新请求，旧请求不能清除或覆盖新请求', async () => {
  const requests = []
  const state = createState((code, section, signal, refresh) => {
    const pending = deferred()
    requests.push({ ...pending, signal, refresh })
    return pending.promise
  })
  const load = () => state.loadSection('sh600519', 'fund-flow')
  const data = mainNet => snapshot('600519', 'fund-flow', 'SUCCESS', { daily: [{ mainNet }] })
  const initial = load()
  requests[0].resolve(data(1))
  const entry = await initial

  const old = state.refreshSection('600519', 'fund-flow')
  state.invalidateStock('sh600519')
  const current = load()
  assert.notEqual(current, old)
  assert.deepEqual(requests.map(request => request.refresh), [false, true, false])
  assert.equal(requests[1].signal.aborted, true)
  assert.equal(entry.status, 'refreshing')
  assert.equal(entry.data.daily[0].mainNet, 1)

  requests[1].resolve(data(2))
  await old
  assert.equal(load(), current)
  assert.equal(entry.data.daily[0].mainNet, 1)
  requests[2].resolve(data(3))
  await current
  assert.equal(entry.status, 'SUCCESS')
  assert.equal(entry.data.daily[0].mainNet, 3)
})

test('快照股票代码不匹配时结束加载并允许重试', async () => {
  const responses = [
    snapshot('600000', 'quote', 'SUCCESS', { price: 10 }),
    snapshot('600519', 'quote', 'SUCCESS', { price: 1200 })
  ]
  const state = createState(() => responses.shift())
  const entry = await state.loadSection('600519', 'quote')
  assert.equal(entry.status, 'FAILED')
  assert.equal(entry.data, null)
  await state.loadSection('600519', 'quote')
  assert.equal(entry.data.price, 1200)
})

test('有效缓存跨股票代码格式复用且失败结果立即重试', async () => {
  let calls = 0
  const responses = [
    snapshot('600519', 'quote', 'SUCCESS', { price: 1200 }),
    snapshot('600519', 'events', 'FAILED', null),
    snapshot('600519', 'events', 'SUCCESS', [{ title: '恢复' }])
  ]
  const state = createState(() => Promise.resolve(responses[calls++]))

  await state.loadSection('600519', 'quote')
  await state.loadSection('sh600519', 'quote')
  assert.equal(calls, 1)

  await state.loadSection('600519', 'events')
  await state.loadSection('600519', 'events')
  assert.equal(calls, 3)
  assert.equal(state.getEntry('600519', 'events').status, 'SUCCESS')
})

function advanceToProfileBasic(t) {
  t.mock.timers.tick(350)
}

function createState(getResearchSnapshot) {
  return createResearchWorkbenchState({
    entries: {},
    getResearchSnapshot,
    now: () => Date.parse('2026-07-11T10:30:00+08:00')
  })
}

function deferred() {
  let resolve
  const promise = new Promise(done => { resolve = done })
  return { promise, resolve }
}

// 等待已返回请求的微任务链跑完；定时器由各用例的 mock timers 控制。
const flush = () => new Promise(resolve => setImmediate(resolve))

function snapshot(stockCode, section, status, data, sources = []) {
  return {
    data: {
      stockCode,
      sections: { [section]: { status, data, sources } }
    }
  }
}
