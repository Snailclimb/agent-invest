import test from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'

const apiSource = readFileSync(new URL('../src/api/analysis.js', import.meta.url), 'utf8')
const historySource = readFileSync(new URL('../src/views/History.vue', import.meta.url), 'utf8')

test('history detail loads and renders the owned session evidence snapshot', () => {
  assert.match(apiSource, /getEvidence: \(sessionId\)/)
  assert.match(apiSource, /\/analysis\/session\/\$\{sessionId\}\/evidence/)
  assert.match(historySource, /loadEvidence\(row\.id\)/)
  assert.match(historySource, /analysisApi\.getEvidence\(sessionId\)/)
  assert.match(historySource, /工具证据快照/)
  assert.match(historySource, /evidenceSnapshot\.items/)
  assert.match(historySource, /回放就绪/)
})

test('history detail lets mobile role summaries shrink without widening the dialog', () => {
  assert.match(historySource, /\.agent-output-list\s+:deep\(\.el-collapse-item__title\)\s*\{[^}]*min-width:\s*0;[^}]*overflow:\s*hidden;/s)
  assert.match(historySource, /\.output-title\s*\{[^}]*min-width:\s*0;[^}]*flex:\s*1;/s)
  assert.match(historySource, /\.output-preview\s*\{[^}]*min-width:\s*0;[^}]*flex:\s*1;/s)
})

test('history detail formats persisted debater protocol output before rendering', () => {
  assert.match(historySource, /import \{ formatDebaterOutputForDisplay \} from '@\/utils\/debaterOutputPresentation'/)
  assert.match(historySource, /isDebaterRole\(role\)[\s\S]*formatDebaterOutputForDisplay\(rawContent\)/)
  assert.match(historySource, /'SENTIMENT_ANALYST',[\s\S]*'DEBATER_1',[\s\S]*'PORTFOLIO_MANAGER'/)
})
