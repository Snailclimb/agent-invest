import test from 'node:test'
import assert from 'node:assert/strict'
import { mergeStreamingChunk } from '../src/utils/mergeStreamingChunk.js'

test('stream chunks preserve empty and small repeated deltas', () => {
  assert.equal(mergeStreamingChunk(null, ''), '')
  assert.equal(mergeStreamingChunk('hello', ''), 'hello')
  assert.equal(mergeStreamingChunk('哈', '哈'), '哈哈')
  assert.equal(mergeStreamingChunk('', 'first'), 'first')
})
test('stream replay removes only sufficiently long suffixes and overlaps', () => {
  const overlap = 'abcdefghijkl'
  assert.equal(mergeStreamingChunk('prefix' + overlap, overlap), 'prefix' + overlap)
  assert.equal(mergeStreamingChunk('prefix' + overlap, overlap + 'next'), 'prefix' + overlap + 'next')
  assert.equal(mergeStreamingChunk('abcdefghijk', 'abcdefghijk'), 'abcdefghijkabcdefghijk')
  assert.equal(mergeStreamingChunk('甲乙丙丁戊己庚辛壬癸子丑', '甲乙丙丁戊己庚辛壬癸子丑尾'), '甲乙丙丁戊己庚辛壬癸子丑尾')
})
test('stream overlap search is bounded and unrelated chunks append', () => {
  assert.equal(mergeStreamingChunk('abc', 'def'), 'abcdef')
  const large = 'a'.repeat(2001)
  assert.equal(mergeStreamingChunk(large, large + 'b'), large + 'ab')
})
