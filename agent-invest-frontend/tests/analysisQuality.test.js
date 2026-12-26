import test from 'node:test'
import assert from 'node:assert/strict'
import { qualityPresentation, qualityCheckLabel, qualityFieldLabel } from '../src/utils/analysisQuality.js'
test('legacy and unknown states never appear verified', () => {
  for (const quality of [null, {}, { status: 'UNKNOWN' }]) {
    assert.deepEqual(qualityPresentation(quality), { title: '尚未核验', type: 'info' })
  }
})
test('conflicts and missing evidence stay distinct from matched declared fields', () => {
  assert.equal(qualityPresentation({ status: 'CONFLICT' }).type, 'error')
  assert.equal(qualityPresentation({ status: 'INCOMPLETE' }).type, 'warning')
  assert.equal(qualityPresentation({ status: 'MATCHED' }).title, '声明的行情字段一致')
  assert.equal(qualityCheckLabel('UNSUPPORTED'), '无法核对')
  assert.equal(qualityFieldLabel('targetPrice'), '不支持的声明')
})
