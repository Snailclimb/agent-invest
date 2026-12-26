import test from 'node:test'
import assert from 'node:assert/strict'
import { buildReviewMarkers, selectReviewDayEvents } from '../src/utils/reviewChartEvents.js'

const events = [
  { time: '2026-10-01', sessionId: 'a', stance: 'BULLISH' },
  { time: '2026-09-30', sessionId: 'b', stance: 'BEARISH' },
  { time: '2026-10-01', sessionId: 'c', stance: 'NEUTRAL' }
]

test('同日分析聚合一个标记并保留每条记录，标记按时间排序', () => {
  const markers = buildReviewMarkers(events)
  assert.equal(markers.length, 2)
  assert.equal(markers[0].time, '2026-09-30')
  assert.equal(markers[1].text, '2条')
  assert.deepEqual(selectReviewDayEvents(events, { time: { year: 2026, month: 10, day: 1 } }).map(e => e.sessionId), ['a', 'c'])
})

test('休市日标记落在邻近 K 线上，点击仍选择标记对应日期的全部分析', () => {
  assert.deepEqual(selectReviewDayEvents(events, { time: '2026-09-30', hoveredObjectId: 'a' }).map(e => e.sessionId), ['a', 'c'])
  assert.deepEqual(selectReviewDayEvents(events, {}), [])
  assert.deepEqual(buildReviewMarkers([{ sessionId: 'missing-date' }]), [])
})
