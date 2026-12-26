import assert from 'node:assert/strict'
import test from 'node:test'

import {
  isAutoFilledAlertTarget,
  shouldAutofillAlertTarget,
  shouldResetAlertTarget,
  toPositivePrice
} from '../src/utils/alertTarget.js'

test('autofills an empty absolute-price target for a new rule', () => {
  assert.equal(shouldAutofillAlertTarget({
    editing: false,
    ruleType: 'PRICE',
    conditionType: 'ABOVE',
    targetValue: null
  }), true)
})

test('never overwrites a target while editing a rule', () => {
  assert.equal(shouldAutofillAlertTarget({
    editing: true,
    ruleType: 'PRICE',
    conditionType: 'ABOVE',
    targetValue: 85
  }), false)
})

test('does not use stock price for percentage, volume, or technical targets', () => {
  for (const [ruleType, conditionType] of [
    ['PRICE', 'CHANGE_PERCENT_UP'],
    ['PRICE', 'VOLUME_SURGE'],
    ['TECHNICAL', 'RSI_OVERBOUGHT']
  ]) {
    assert.equal(shouldAutofillAlertTarget({
      editing: false,
      ruleType,
      conditionType,
      targetValue: null
    }), false)
  }
})

test('keeps an existing new-rule target and normalizes positive prices', () => {
  assert.equal(shouldAutofillAlertTarget({
    editing: false,
    ruleType: 'PRICE',
    conditionType: 'BELOW',
    targetValue: 100
  }), false)
  assert.equal(toPositivePrice('1468.888'), 1468.89)
  assert.equal(toPositivePrice(0), 0)
  assert.equal(toPositivePrice(null), 0)
})

test('distinguishes an auto-filled target from a manually changed target', () => {
  assert.equal(isAutoFilledAlertTarget(1500, 1500), true)
  assert.equal(isAutoFilledAlertTarget(1480, 1500), false)
  assert.equal(isAutoFilledAlertTarget(1500, null), false)
})

test('resets targets only when the condition changes target semantics', () => {
  assert.equal(shouldResetAlertTarget('PRICE', 'CHANGE_PERCENT_UP', 'ABOVE'), true)
  assert.equal(shouldResetAlertTarget('PRICE', 'VOLUME_SURGE', 'BELOW'), true)
  assert.equal(shouldResetAlertTarget('PRICE', 'ABOVE', 'BELOW'), false)
  assert.equal(shouldResetAlertTarget('TECHNICAL', 'RSI_OVERBOUGHT', 'RSI_OVERSOLD'), false)
})
