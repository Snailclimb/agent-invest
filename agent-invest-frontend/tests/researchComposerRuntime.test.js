import test from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { parse, compileScript } from '@vue/compiler-sfc'
import * as Vue from 'vue'

function mountComposer() {
  const source = readFileSync(new URL('../src/components/research/chat/ResearchComposer.vue', import.meta.url), 'utf8')
  const script = compileScript(parse(source).descriptor, { id: 'composer-test' }).content
    .replace(/^import[\s\S]*?from ['"][^'"\n]+['"];?\s*$/gm, '')
    .replace('export default', 'return')
  const textarea = { selectionStart: 0, focus() {}, setSelectionRange(start) { this.selectionStart = start } }
  const bindings = { ...Vue, useTemplateRef: () => Vue.ref({ textarea }) }
  const names = Object.keys(bindings).filter(key => /^[a-zA-Z_$][\w$]*$/.test(key) && key !== 'default')
  const component = new Function(...names, script)(...names.map(key => bindings[key]))
  const props = Vue.reactive({ modelValue: '', stockSelected: true, sessionBusy: false })
  const emitted = []
  let state
  const renderer = Vue.createRenderer({ createElement: () => ({}), insert() {}, remove() {}, setElementText() {}, patchProp() {}, createText: () => ({}), createComment: () => ({}), setText() {}, setComment() {}, parentNode() {}, nextSibling() {} })
  const app = renderer.createApp({ setup() {
    state = component.setup(props, { expose() {}, emit: (name, value) => {
      emitted.push([name, value])
      if (name === 'update:modelValue') props.modelValue = value
    } })
    return () => null
  } })
  app.mount({})
  return { state, props, textarea, emitted, stop: () => app.unmount() }
}

const key = (extra = {}) => ({ key: 'Enter', preventDefault() {}, ...extra })

test('输入法组词与普通 Enter 不发起分析，Cmd/Ctrl+Enter 发起，忙碌时阻止重复', () => {
  const h = mountComposer()
  try {
    h.state.onKeydown(key())
    h.state.onKeydown(key({ metaKey: true, isComposing: true }))
    h.state.onKeydown(key({ ctrlKey: true, keyCode: 229 }))
    assert.equal(h.emitted.length, 0)
    h.state.onKeydown(key({ metaKey: true }))
    h.state.onKeydown(key({ ctrlKey: true }))
    assert.equal(h.emitted.filter(([name]) => name === 'submit').length, 2)
    h.state.onKeydown(key({ ctrlKey: true, repeat: true }))
    h.state.onKeydown(key({ metaKey: true, repeat: true }))
    assert.equal(h.emitted.filter(([name]) => name === 'submit').length, 2)
    h.props.sessionBusy = true
    h.state.onKeydown(key({ ctrlKey: true }))
    assert.equal(h.emitted.length, 2)
  } finally { h.stop() }
})

test('@ 候选优先消费 Enter，选中角色后保留光标后面的问题', async () => {
  const h = mountComposer()
  try {
    h.props.modelValue = '@技术 分析风险'
    h.textarea.selectionStart = 3
    h.state.updateMentionState()
    h.state.onKeydown(key({ metaKey: true, isComposing: true }))
    assert.equal(h.props.modelValue, '@技术 分析风险')
    h.state.onKeydown(key({ metaKey: true }))
    await Vue.nextTick()
    assert.equal(h.props.modelValue, '@技术分析师  分析风险')
    assert.equal(h.emitted.some(([name]) => name === 'submit'), false)
    assert.equal(h.state.mentionState.value.visible, false)
  } finally { h.stop() }
})
