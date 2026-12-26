import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'
import test from 'node:test'

const source = await readFile(new URL('../src/views/Strategy.vue', import.meta.url), 'utf8')

test('strategy prompt manager exposes every operational debate template', () => {
  for (const key of [
    'PORTFOLIO_JUDGE',
    'DEBATER_INITIAL',
    'DEBATER_REBUTTAL',
    'DEBATER_STANCE_BULLISH',
    'DEBATER_STANCE_BEARISH',
    'DEBATER_STANCE_NEUTRAL',
    'DEBATER_FRAMEWORK_FUNDAMENTAL',
    'DEBATER_FRAMEWORK_MACRO',
    'DEBATER_FRAMEWORK_TECHNICAL'
  ]) {
    assert.match(source, new RegExp(`value: '${key}'`))
  }
})
