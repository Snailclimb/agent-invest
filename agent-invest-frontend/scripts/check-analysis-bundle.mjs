import { readFileSync } from 'node:fs'
import { gzipSync } from 'node:zlib'
import path from 'node:path'
import { fileURLToPath } from 'node:url'

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..')
const dist = path.join(root, 'dist')
const manifest = JSON.parse(readFileSync(path.join(dist, '.vite', 'manifest.json'), 'utf8'))
const routeRoots = ['index.html', 'src/views/Layout.vue', 'src/views/Analysis.vue']
const forbidden = [/markstream/i, /lightweight-charts/i, /StockResearchWorkbenchPanel/i]
const visitedEntries = new Set()
const files = new Set()

function visit(key) {
  if (visitedEntries.has(key)) return
  const entry = manifest[key]
  if (!entry) throw new Error(`Missing analysis manifest entry: ${key}`)
  visitedEntries.add(key)
  files.add(entry.file)
  for (const css of entry.css || []) files.add(css)
  for (const imported of entry.imports || []) visit(imported)
}

for (const rootEntry of routeRoots) visit(rootEntry)

const leakedEntry = [...visitedEntries].find(key => forbidden.some(pattern => pattern.test(key)))
const leakedFile = [...files].find(file => forbidden.some(pattern => pattern.test(file)))
if (leakedEntry || leakedFile) {
  throw new Error(`Analysis eagerly loads a deferred dependency: ${leakedEntry || leakedFile}`)
}

const gzipBytes = [...files].reduce((total, file) => {
  const content = readFileSync(path.join(dist, file))
  return total + gzipSync(content).byteLength
}, 0)
const budgetBytes = 350 * 1024
if (gzipBytes > budgetBytes) {
  throw new Error(`Analysis initial bundle is ${(gzipBytes / 1024).toFixed(1)}KB gzip; budget is 350KB`)
}

console.log(`Analysis initial bundle: ${(gzipBytes / 1024).toFixed(1)}KB gzip (${files.size} files)`)
