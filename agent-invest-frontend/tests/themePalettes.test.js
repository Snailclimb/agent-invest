import test from 'node:test'
import assert from 'node:assert/strict'
import { PALETTES, normalizePalette, normalizeTheme, paletteTokens } from '../src/theme/palettes.js'
const luminance = hex => {
  const [r,g,b] = hex.match(/[\da-f]{2}/gi).map(v => parseInt(v,16)/255).map(v => v <= .04045 ? v/12.92 : ((v+.055)/1.055)**2.4)
  return .2126*r + .7152*g + .0722*b
}
const contrast = (a,b) => { const x=luminance(a),y=luminance(b); return (Math.max(x,y)+.05)/(Math.min(x,y)+.05) }
test('未知、旧版和缺失偏好回退到安全默认值', () => {
  for (const value of [null, undefined, '', 'invalid', '__proto__']) {
    assert.equal(normalizePalette(value), 'jade')
    assert.equal(normalizeTheme(value), 'system')
  }
  for (const mode of ['dark','light','system']) assert.equal(normalizeTheme(mode), mode)
})
for (const palette of PALETTES) for (const mode of ['light','dark']) {
  test(`${palette.id}/${mode}：正文、品牌文字及按钮文字满足 4.5:1`, () => {
    const t=paletteTokens(palette.id,mode)
    for(const fg of ['--text-primary','--text-secondary','--text-tertiary','--primary-text']) {
      for(const bg of ['--bg-secondary','--bg-frame','--primary-light']) {
        assert.ok(contrast(t[fg],t[bg])>=4.5, `${fg}/${bg}: ${contrast(t[fg],t[bg])}`)
      }
    }
    for(const bg of ['--primary-strong','--primary-strong-hover']) assert.ok(contrast(t['--primary-contrast'],t[bg])>=4.5)
    assert.ok(contrast(t['--primary-strong'],t['--bg-secondary'])>=3)
  })
  test(`${palette.id}/${mode}：覆盖完整且不改动行情、状态与角色色`, () => {
    const t=paletteTokens(palette.id,mode)
    assert.deepEqual(Object.keys(t), Object.keys(paletteTokens('jade','light')))
    assert.ok(Object.values(t).every(value=>/^#[\da-f]{6}$/i.test(value)))
    assert.ok(!Object.keys(t).some(key=>/stock|success|danger|warning|agent-/.test(key)))
    assert.equal(t['--el-color-primary'],t['--primary'])
    assert.equal(t['--chat-bg'],t['--bg-secondary'])
  })
}
