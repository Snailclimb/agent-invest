import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import test from 'node:test'
import { fileURLToPath } from 'node:url'

import { parse } from '@vue/compiler-sfc'

const componentPath = fileURLToPath(new URL('../src/components/CompactRowActions.vue', import.meta.url))

test('keeps the compact row actions component contract intentionally small', () => {
  const source = readFileSync(componentPath, 'utf8')
  const { descriptor, errors } = parse(source, { filename: componentPath })

  assert.deepEqual(errors, [])
  assert.ok(descriptor.scriptSetup)
  assert.ok(descriptor.template)

  const script = descriptor.scriptSetup.content
  const template = descriptor.template.content

  assert.match(script, /primaryAction\s*:/)
  assert.match(script, /menuActions\s*:/)
  assert.match(script, /defineEmits\(\['select'\]\)/)
  assert.match(template, /primaryAction\.label/)
  assert.match(template, /v-for="action in menuActions"/)
  assert.match(template, /action\.disabled/)
  assert.match(template, /action\.divided/)
  assert.match(template, /action\.danger/)

  assert.doesNotMatch(source, /<slot\b/)
  assert.doesNotMatch(script, /\bloading\b/)
  assert.doesNotMatch(script, /\bicon\b/i)
})
