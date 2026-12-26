import test from 'node:test'
import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'

const componentUrl = new URL('../src/components/AgentChatPanel.vue', import.meta.url)
const source = await readFile(componentUrl, 'utf8')

test('聊天区是唯一的纵向滚动容器并保留固定输入框', () => {
  assert.match(source, /\.right-panel\s*\{[\s\S]*?min-height:\s*0;/)
  assert.match(source, /\.agent-chat\s*\{[\s\S]*?min-height:\s*0;[\s\S]*?overflow-y:\s*auto;/)
})

test('流式消息仅在用户停留于底部时自动跟随', () => {
  assert.match(source, /@scroll="handleChatScroll"/)
  assert.match(source, /const shouldFollowLatest = chatPinnedToBottom/)
  assert.match(source, /if \(!shouldFollowLatest \|\| !chatRef\.value\) return/)
})
