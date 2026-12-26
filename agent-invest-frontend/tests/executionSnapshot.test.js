import test from 'node:test'
import assert from 'node:assert/strict'
import { executionSnapshotSummary } from '../src/utils/executionSnapshot.js'

test('旧快照和未知版本不被推定为完整', () => {
  assert.equal(executionSnapshotSummary(null).status, 'missing')
  assert.equal(executionSnapshotSummary({ schemaVersion: 2, complete: true }).status, 'unsupported')
  assert.equal(executionSnapshotSummary({ schemaVersion: 1, complete: true }).status, 'incomplete')
  assert.equal(executionSnapshotSummary({ schemaVersion: 1, complete: true, incompleteReasons: [{}] }).status, 'incomplete')
})
test('不完整原因优先于完整标志，未知原因仍可见', () => {
  const result = executionSnapshotSummary({ schemaVersion: 1, complete: true, incompleteReasons: ['USAGE_INCOMPLETE', 'NEW_REASON', 'USAGE_INCOMPLETE'] })
  assert.equal(result.status, 'incomplete')
  assert.deepEqual(result.reasons, ['调用用量记录不完整', '其他缺失原因：NEW_REASON'])
})
test('摘要只读取白名单元数据，不向视图传递证据正文或任意连接配置', () => {
  const result = executionSnapshotSummary({ schemaVersion: 1, complete: true, incompleteReasons: [], apiKey: 'not-for-view', evidence: { 'prompt:ROLE': { text: 'private prompt' }, 'skill:one': {}, 'model:one': {} } })
  assert.equal(result.status, 'complete')
  assert.deepEqual([result.prompts, result.skills, result.modelCalls], [1, 1, 1])
  assert.ok(!JSON.stringify(result).includes('private prompt'))
  assert.ok(!JSON.stringify(result).includes('not-for-view'))
})
