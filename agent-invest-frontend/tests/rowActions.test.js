import assert from 'node:assert/strict'
import test from 'node:test'

import {
  editRowAction,
  alertRuleMenuActions,
  ruleMonitorStateText,
  skillMenuActions,
  revertRuleEnabled
} from '../src/utils/rowActions.js'

test('editRowAction is the shared, frozen primary action', () => {
  assert.deepEqual(editRowAction, { command: 'edit', label: '编辑' })
  assert.ok(Object.isFrozen(editRowAction))
})

test('alert reset is disabled until the rule has triggered', () => {
  const enabled = alertRuleMenuActions({ triggered: true }).find(a => a.command === 'reset')
  assert.equal(enabled.disabled, false)

  const fresh = alertRuleMenuActions({ triggered: false }).find(a => a.command === 'reset')
  assert.equal(fresh.disabled, true)
})

test('alert delete is always divided + danger and backtest is never disabled', () => {
  for (const row of [{ triggered: true }, { triggered: false }]) {
    const actions = alertRuleMenuActions(row)
    const del = actions.find(a => a.command === 'delete')
    assert.equal(del.divided, true)
    assert.equal(del.danger, true)
    assert.equal(actions.find(a => a.command === 'backtest').disabled, undefined)
  }
})

test('alert menu keeps safe actions first and delete last', () => {
  const commands = alertRuleMenuActions({ triggered: true }).map(a => a.command)
  assert.deepEqual(commands, ['backtest', 'reset', 'delete'])
})

test('one-time triggered rule is completed instead of monitoring', () => {
  assert.equal(ruleMonitorStateText({ enabled: true, repeatable: false, triggered: true }), '已完成')
  assert.equal(ruleMonitorStateText({ enabled: true, repeatable: false, triggered: false }), '监控中')
  assert.equal(ruleMonitorStateText({ enabled: false, repeatable: false, triggered: true }), '已停用')
})

test('skill menu is frozen, static, and delete is divided + danger', () => {
  assert.ok(Object.isFrozen(skillMenuActions))
  assert.deepEqual(skillMenuActions.map(a => a.command), ['history', 'stats', 'delete'])
  const del = skillMenuActions.find(a => a.command === 'delete')
  assert.equal(del.divided, true)
  assert.equal(del.danger, true)
})

test('revertRuleEnabled reverts the live row by id, ignoring a stale capture', () => {
  // The live list was reloaded after the optimistic flip, so the row object
  // captured in the toggle closure is detached from `rules`.
  const rules = [{ id: 1, enabled: true }, { id: 2, enabled: false }]
  const stale = { id: 1, enabled: false }

  const reverted = revertRuleEnabled(rules, stale.id, false)

  assert.equal(reverted, true)
  assert.equal(rules[0].enabled, true)   // live row flipped back to authoritative state
  assert.equal(stale.enabled, false)     // stale capture never mutated (the original bug)
})

test('revertRuleEnabled returns false and leaves the list untouched when the row is gone', () => {
  const rules = [{ id: 1, enabled: true }]
  assert.equal(revertRuleEnabled(rules, 999, false), false)
  assert.equal(rules[0].enabled, true)
})
