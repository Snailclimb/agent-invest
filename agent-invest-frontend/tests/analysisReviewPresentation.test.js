import test from 'node:test'
import assert from 'node:assert/strict'

import { formatRate, formatScore, stanceClass } from '../src/utils/analysisReviewPresentation.js'

test('zero-valued verified metrics remain visible', () => {
  assert.equal(formatRate(0, true), '0.0%')
  assert.equal(formatScore(0, true), '0')
})

test('metrics without verified samples use a placeholder', () => {
  assert.equal(formatRate(0, false), '-')
  assert.equal(formatScore(0, false), '-')
})

test('A-share stance colors are consistent across analysis pages', () => {
  assert.equal(stanceClass('BULLISH'), 'text-danger')
  assert.equal(stanceClass('BEARISH'), 'text-success')
  assert.equal(stanceClass('NEUTRAL'), 'text-muted')
})
