import test from 'node:test'
import assert from 'node:assert/strict'

import { normalizeMemoryConfig } from '../src/utils/memoryConfig.js'

test('memory config normalization preserves backend-only fields for round trips', () => {
  assert.deepEqual(normalizeMemoryConfig({
    enabled: false,
    recentRoundsKeep: 8,
    maxKeyFacts: 30,
    summaryMaxLength: 500,
    summaryModel: 'deepseek-chat',
    compressionThreshold: 12
  }), {
    enabled: false,
    recentRoundsKeep: 8,
    maxKeyFacts: 30,
    summaryMaxLength: 500,
    summaryModel: 'deepseek-chat',
    compressionThreshold: 12
  })
})

test('memory config normalization fills defaults without dropping hidden fields', () => {
  assert.deepEqual(normalizeMemoryConfig({}), {
    enabled: true,
    recentRoundsKeep: 4,
    maxKeyFacts: 20,
    summaryMaxLength: 300,
    summaryModel: '',
    compressionThreshold: 5
  })
})
