import assert from 'node:assert/strict'
import test from 'node:test'

import { createMarketQuotePoller } from '../src/utils/marketQuotePoller.js'


const createHarness = ({ trading = true } = {}) => {
  let intervalCallback = null
  let intervalDelay = null
  let hidden = false
  let refreshCount = 0
  let tickCount = 0
  let visibilityHandler = null
  let clearedTimer = null
  const timer = { id: 'quote-refresh' }

  const poller = createMarketQuotePoller({
    refresh: () => { refreshCount += 1 },
    onTick: () => { tickCount += 1 },
    isTrading: () => trading,
    isHidden: () => hidden,
    addVisibilityListener: handler => { visibilityHandler = handler },
    removeVisibilityListener: handler => {
      if (visibilityHandler === handler) visibilityHandler = null
    },
    setIntervalFn: (callback, delay) => {
      intervalCallback = callback
      intervalDelay = delay
      return timer
    },
    clearIntervalFn: value => { clearedTimer = value }
  })

  return {
    poller,
    interval: () => intervalCallback?.(),
    visibility: () => visibilityHandler?.(),
    setHidden: value => { hidden = value },
    setTrading: value => { trading = value },
    snapshot: () => ({
      clearedTimer,
      intervalDelay,
      refreshCount,
      tickCount,
      visibilityHandler
    })
  }
}

test('selected quote refreshes immediately and every 30 seconds during trading', () => {
  const harness = createHarness()

  harness.poller.start()
  assert.equal(harness.snapshot().refreshCount, 1)
  assert.equal(harness.snapshot().tickCount, 1)
  assert.equal(harness.snapshot().intervalDelay, 30_000)

  harness.interval()
  assert.equal(harness.snapshot().refreshCount, 2)
  assert.equal(harness.snapshot().tickCount, 2)

  harness.poller.stop()
  assert.equal(harness.snapshot().clearedTimer?.id, 'quote-refresh')
  assert.equal(harness.snapshot().visibilityHandler, null)
})

test('off-hours polling updates status without network calls and resumes at market open', () => {
  const harness = createHarness({ trading: false })

  harness.poller.start()
  assert.equal(harness.snapshot().refreshCount, 1)

  harness.interval()
  assert.equal(harness.snapshot().refreshCount, 1)
  assert.equal(harness.snapshot().tickCount, 2)

  harness.setTrading(true)
  harness.interval()
  assert.equal(harness.snapshot().refreshCount, 2)
  assert.equal(harness.snapshot().tickCount, 3)
})

test('hidden pages pause quote work and refresh immediately when visible again', () => {
  const harness = createHarness()
  harness.poller.start()

  harness.setHidden(true)
  harness.visibility()
  harness.interval()
  assert.equal(harness.snapshot().refreshCount, 1)

  harness.setHidden(false)
  harness.visibility()
  assert.equal(harness.snapshot().refreshCount, 2)
  assert.equal(harness.snapshot().tickCount, 2)
})

test('status polling can remain active outside trading hours and stops cleanly', () => {
  let refreshes = 0
  let tick
  let removed = 0
  const poller = createMarketQuotePoller({
    refresh: () => refreshes++, isTrading: () => true, isHidden: () => false,
    addVisibilityListener: () => {}, removeVisibilityListener: () => removed++,
    setIntervalFn: callback => { tick = callback; return 1 }, clearIntervalFn: () => {}
  })
  poller.start()
  tick()
  assert.equal(refreshes, 2)
  poller.stop()
  tick()
  assert.equal(refreshes, 2)
  assert.equal(removed, 1)
})
