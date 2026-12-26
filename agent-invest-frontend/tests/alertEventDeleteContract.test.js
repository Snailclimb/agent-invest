import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'
import test from 'node:test'

const source = await readFile(new URL('../src/views/Alerts.vue', import.meta.url), 'utf8')
const deleteEventFlow = source
  .split('const deleteEvent = async (event) => {')[1]
  .split('const openBacktest = async (rule) => {')[0]

test('event deletion refreshes only the affected notification list', () => {
  assert.match(deleteEventFlow, /await loadEvents\(\)/)
  assert.doesNotMatch(deleteEventFlow, /loadScheduledNotifications\(\)/)
})
