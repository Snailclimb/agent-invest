import assert from 'node:assert/strict'
import test from 'node:test'
import { hasUnknownUsage, totalUsageCost } from '../src/utils/llmUsage.js'

test('unknown cost cannot be coerced to zero or hidden in a known subtotal', () => {
  assert.equal(totalUsageCost([{ costEstimate: null }]), null)
  assert.equal(totalUsageCost([{ costEstimate: 1.25 }, { costEstimate: null }]), null)
  assert.equal(totalUsageCost([{ costEstimate: 1.25, unknownCostCallCount: 1 }]), null)
})

test('known zero and known numeric costs remain usable', () => {
  assert.equal(totalUsageCost([{ costEstimate: 0 }]), 0)
  assert.equal(totalUsageCost([{ costEstimate: '1.25' }, { costEstimate: 2 }]), 3.25)
})

test('both legacy method and new completeness count identify partial token totals', () => {
  assert.equal(hasUnknownUsage({ usageMethod: 'UNKNOWN_INCOMPLETE' }), true)
  assert.equal(hasUnknownUsage({ unknownUsageCallCount: 1 }), true)
  assert.equal(hasUnknownUsage({ usageMethod: 'CHAR_COUNT_ESTIMATE' }), false)
})
