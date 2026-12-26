import test from 'node:test'
import assert from 'node:assert/strict'

import { mergeToolCallsFromHistory, upsertToolCall } from '../src/utils/toolCalls.js'

test('failed tool result merges into the matching call by id', () => {
  const message = {
    toolCalls: [
      { id: 'call-1', name: 'search', status: 'calling' },
      { id: 'call-2', name: 'search', status: 'calling' }
    ]
  }

  upsertToolCall(message, { id: 'call-1', name: 'search', status: 'failed', error: 'timeout' })

  assert.deepEqual(message.toolCalls, [
    { id: 'call-1', name: 'search', status: 'failed', error: 'timeout' },
    { id: 'call-2', name: 'search', status: 'calling' }
  ])
})

test('legacy terminal result falls back to the latest calling entry with the same name', () => {
  const message = {
    toolCalls: [
      { name: 'search', status: 'calling', input: 'old' },
      { name: 'search', status: 'calling', input: 'new' }
    ]
  }

  upsertToolCall(message, { name: 'search', status: 'done', result: 'ok' })

  assert.equal(message.toolCalls.length, 2)
  assert.equal(message.toolCalls[0].status, 'calling')
  assert.deepEqual(message.toolCalls[1], {
    name: 'search', status: 'done', input: 'new', result: 'ok'
  })
})

test('string payloads, invalid payloads, and unnamed calls remain backward compatible', () => {
  const message = { toolCalls: [] }

  upsertToolCall(message, '{"name":"lookup","status":"calling"}')
  upsertToolCall(message, 'lookup')
  upsertToolCall(message, { status: 'done', result: 'unnamed' })
  upsertToolCall(message, null)

  assert.deepEqual(message.toolCalls, [
    { name: 'lookup', status: 'done' },
    { status: 'done', result: 'unnamed' }
  ])
})

test('calling updates merge by id while distinct identified calls append', () => {
  const message = { toolCalls: [{ id: 'call-1', name: 'lookup', status: 'calling', step: 1 }] }

  upsertToolCall(message, { id: 'call-1', name: 'lookup', status: 'calling', step: 2 })
  upsertToolCall(message, { id: 'call-2', name: 'lookup', status: 'calling' })

  assert.deepEqual(message.toolCalls, [
    { id: 'call-1', name: 'lookup', status: 'calling', step: 2 },
    { id: 'call-2', name: 'lookup', status: 'calling' }
  ])
})

test('history merging handles empty lists and replays legacy entries', () => {
  assert.deepEqual(mergeToolCallsFromHistory(), [])
  assert.deepEqual(mergeToolCallsFromHistory([]), [])
  assert.deepEqual(mergeToolCallsFromHistory([
    { name: 'lookup', status: 'calling' },
    { name: 'lookup', status: 'failed', error: 'offline' }
  ]), [
    { name: 'lookup', status: 'failed', error: 'offline' }
  ])
})
