import assert from 'node:assert/strict'
import test from 'node:test'

import { createLatestRequestGuard } from '../src/utils/latestRequestGuard.js'

test('invalidates earlier search and quote request tokens', () => {
  const guard = createLatestRequestGuard()
  const firstRequest = guard.issue()
  const secondRequest = guard.issue()

  assert.equal(guard.isCurrent(firstRequest), false)
  assert.equal(guard.isCurrent(secondRequest), true)

  guard.invalidate()
  assert.equal(guard.isCurrent(secondRequest), false)
})
