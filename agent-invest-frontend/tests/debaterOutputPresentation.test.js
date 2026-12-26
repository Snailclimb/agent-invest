import test from 'node:test'
import assert from 'node:assert/strict'

import { formatDebaterOutputForDisplay } from '../src/utils/debaterOutputPresentation.js'

test('辩手结构化输出转换为可读的中文 Markdown', () => {
  const raw = `
<stance>BULLISH</stance>
<confidence>0.55</confidence>
<core_argument>估值回落且新车周期带来催化。</core_argument>

- **估值修复**：动态 PE 约 21 倍。
- **成长催化**：出口量创新高。
`

  assert.equal(formatDebaterOutputForDisplay(raw), `**立场：看多（BULLISH） · 置信度：55%**

**核心观点**

估值回落且新车周期带来催化。

- **估值修复**：动态 PE 约 21 倍。
- **成长催化**：出口量创新高。`)
})

test('兼容模型输出的反斜杠转义标签和标签内列表', () => {
  const raw = String.raw`<stance>BEARISH</stance>
<confidence>0.65</confidence>
\<core_argument>
- Q1 净利腰斩，盈利承压。
- 箱体震荡且量能不足。
\</core_argument>`

  assert.equal(formatDebaterOutputForDisplay(raw), `**立场：看空（BEARISH） · 置信度：65%**

**核心观点**

- Q1 净利腰斩，盈利承压。
- 箱体震荡且量能不足。`)
})

test('普通 Markdown 不包含辩论协议时保持原文', () => {
  assert.equal(formatDebaterOutputForDisplay('  - 普通观点  '), '- 普通观点')
})
