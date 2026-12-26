import assert from 'node:assert/strict'
import test from 'node:test'

import { createStreamChunkBatcher } from '../src/utils/streamChunkBatcher.js'

const createManualScheduler = () => {
  let callback = null
  let scheduled = 0
  let cancelled = 0
  return {
    schedule(next) {
      callback = next
      scheduled += 1
      return scheduled
    },
    cancel() {
      callback = null
      cancelled += 1
    },
    run() {
      const next = callback
      callback = null
      next?.()
    },
    stats() {
      return { scheduled, cancelled }
    }
  }
}

test('one 50ms window merges 100 chunks into one render update', () => {
  const scheduler = createManualScheduler()
  const flushed = []
  const batcher = createStreamChunkBatcher({
    onFlush: message => flushed.push(message),
    schedule: scheduler.schedule,
    cancelSchedule: scheduler.cancel
  })

  for (let index = 0; index < 100; index += 1) {
    batcher.enqueue({ role: 'TECHNICAL_ANALYST', content: String(index % 10) })
  }

  assert.equal(flushed.length, 0)
  assert.equal(scheduler.stats().scheduled, 1)
  scheduler.run()
  assert.equal(flushed.length, 1)
  assert.equal(flushed[0].length, 1)
  assert.equal(flushed[0][0].role, 'TECHNICAL_ANALYST')
  assert.equal(flushed[0][0].content.length, 100)
})

test('chunks from different roles remain isolated and ordered', () => {
  const scheduler = createManualScheduler()
  const flushed = []
  const batcher = createStreamChunkBatcher({
    onFlush: message => flushed.push(message),
    schedule: scheduler.schedule,
    cancelSchedule: scheduler.cancel
  })

  batcher.enqueue({ role: 'TECHNICAL_ANALYST', content: 'A' })
  batcher.enqueue({ role: 'SENTIMENT_ANALYST', content: 'B' })
  batcher.enqueue({ role: 'TECHNICAL_ANALYST', content: 'C', reasoningContent: 'R' })
  scheduler.run()

  assert.deepEqual(flushed, [[
    { role: 'TECHNICAL_ANALYST', content: 'AC', reasoningContent: 'R' },
    { role: 'SENTIMENT_ANALYST', content: 'B', reasoningContent: '' }
  ]])
})

test('merges overlapping chunks within the same batch window', () => {
  const scheduler = createManualScheduler()
  const flushed = []
  const batcher = createStreamChunkBatcher({
    onFlush: batch => flushed.push(batch),
    schedule: scheduler.schedule,
    cancelSchedule: scheduler.cancel
  })

  batcher.enqueue({ role: 'TECHNICAL_ANALYST', content: '市场情绪正在改善，成交量同步放大，资金持续流入。' })
  batcher.enqueue({ role: 'TECHNICAL_ANALYST', content: '成交量同步放大，资金持续流入。短线仍有支撑。' })
  scheduler.run()

  assert.deepEqual(flushed, [[{
    role: 'TECHNICAL_ANALYST',
    content: '市场情绪正在改善，成交量同步放大，资金持续流入。短线仍有支撑。',
    reasoningContent: ''
  }]])
})

test('flushRole drains pending text before an immediate final event', () => {
  const scheduler = createManualScheduler()
  const flushed = []
  const batcher = createStreamChunkBatcher({
    onFlush: message => flushed.push(message),
    schedule: scheduler.schedule,
    cancelSchedule: scheduler.cancel
  })

  batcher.enqueue({ role: 'TECHNICAL_ANALYST', content: 'partial' })
  batcher.enqueue({ role: 'SENTIMENT_ANALYST', content: 'other' })
  batcher.flushRole('TECHNICAL_ANALYST')

  assert.deepEqual(flushed, [[
    { role: 'TECHNICAL_ANALYST', content: 'partial', reasoningContent: '' }
  ]])
  scheduler.run()
  assert.equal(flushed[1][0].role, 'SENTIMENT_ANALYST')
})

test('dispose flushes all remaining text and rejects later chunks', () => {
  const scheduler = createManualScheduler()
  const flushed = []
  const batcher = createStreamChunkBatcher({
    onFlush: message => flushed.push(message),
    schedule: scheduler.schedule,
    cancelSchedule: scheduler.cancel
  })

  batcher.enqueue({ role: 'TECHNICAL_ANALYST', content: 'last' })
  batcher.dispose()
  batcher.enqueue({ role: 'TECHNICAL_ANALYST', content: 'ignored' })

  assert.deepEqual(flushed, [[
    { role: 'TECHNICAL_ANALYST', content: 'last', reasoningContent: '' }
  ]])
  assert.equal(scheduler.stats().cancelled, 1)
})
