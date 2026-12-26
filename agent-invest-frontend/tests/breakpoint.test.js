import assert from 'node:assert/strict'
import test from 'node:test'

import { MOBILE_BREAKPOINT, isMobileViewport } from '../src/utils/breakpoint.js'

test('mobile breakpoint predicate is consistent at the 768px boundary', () => {
  assert.equal(MOBILE_BREAKPOINT, 768)
  assert.equal(isMobileViewport(320), true)
  assert.equal(isMobileViewport(767), true)
  assert.equal(isMobileViewport(768), true)
  assert.equal(isMobileViewport(769), false)
  assert.equal(isMobileViewport(1024), false)
})
