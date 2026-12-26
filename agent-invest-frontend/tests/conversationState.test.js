import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'
import test from 'node:test'

import {
  clearConversationStorage,
  removeSessionCache,
  conversationCacheKey,
  conversationClearKey,
  createLatestRequestGuard
} from '../src/utils/conversationState.js'

const chatSource = await readFile(
  new URL('../src/components/AgentChatPanel.vue', import.meta.url),
  'utf8'
)
const historySource = await readFile(new URL('../src/views/History.vue', import.meta.url), 'utf8')
const layoutSource = await readFile(new URL('../src/views/Layout.vue', import.meta.url), 'utf8')

const fakeStorage = (entries) => {
  const values = new Map(entries)
  return {
    get length() {
      return values.size
    },
    key(index) {
      return [...values.keys()][index] ?? null
    },
    getItem(key) { return values.get(key) ?? null },
    removeItem(key) {
      values.delete(key)
    },
    has(key) {
      return values.has(key)
    }
  }
}

test('conversation storage keys isolate the same stock by user', () => {
  assert.equal(conversationCacheKey('7', 'sh600511'), 'agentinvest:chat-cache:7:sh600511')
  assert.equal(conversationCacheKey('8', 'sh600511'), 'agentinvest:chat-cache:8:sh600511')
  assert.equal(conversationClearKey('7', 'sh600511'), 'agentinvest:chat-cleared:7:sh600511')
  assert.equal(conversationCacheKey('', 'sh600511'), null)
  assert.equal(conversationCacheKey('7', ''), null)
})

test('logout cleanup removes only app-owned conversation entries', () => {
  const storage = fakeStorage([
    ['agentinvest:chat-cache:7:sh600511', 'cached'],
    ['agentinvest:chat-cleared:7:sh600511', 'marker'],
    ['agentinvest:chat-cache:sh600519', 'legacy'],
    ['token', 'keep-for-caller'],
    ['unrelated', 'keep']
  ])

  clearConversationStorage(storage)

  assert.equal(storage.has('agentinvest:chat-cache:7:sh600511'), false)
  assert.equal(storage.has('agentinvest:chat-cleared:7:sh600511'), false)
  assert.equal(storage.has('agentinvest:chat-cache:sh600519'), false)
  assert.equal(storage.has('token'), true)
  assert.equal(storage.has('unrelated'), true)
})

test('deleting a session preserves another tab’s active cache for the same stock', () => {
  const key = conversationCacheKey('7', '600000')
  const storage = fakeStorage([[key, JSON.stringify({ sessionId: 'live', phase: 'running' })]])
  removeSessionCache(storage, key, 'older')
  assert.equal(storage.has(key), true)
  removeSessionCache(storage, key, 'live')
  assert.equal(storage.has(key), false)
})

test('latest request guard rejects a stale restore response', () => {
  const guard = createLatestRequestGuard()
  const oldRequest = guard.next()
  const latestRequest = guard.next()

  assert.equal(guard.isCurrent(oldRequest), false)
  assert.equal(guard.isCurrent(latestRequest), true)
})

test('conversation restore and history deletion use the shared user-scoped keys', () => {
  assert.match(chatSource, /conversationCacheKey\(boundUserId\.value, stockCode\)/)
  assert.match(chatSource, /conversationRestoreGuard\.isCurrent\(restoreRequestId\)/)
  assert.match(historySource, /conversationCacheKey\(localStorage\.getItem\('userId'\), row\.stockCode\)/)
})

test('history reanalysis targets the current stock research route', () => {
  assert.match(historySource, /router\.push\(\{ name: 'StockResearch', query: \{ stockCode: row\.stockCode \} \}\)/)
})

test('logout clears conversation storage before removing auth state', () => {
  assert.match(layoutSource, /clearConversationStorage\(localStorage\)[\s\S]*localStorage\.removeItem\('userId'\)/)
})
