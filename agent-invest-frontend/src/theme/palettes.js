// 品牌色与中性色可选；行情、预警与 Agent 角色色继续由 style.css 管理。
const cool = {
  light: ['#f6f7f9', '#f7f8fa', '#ffffff', '#f6f7f9', '#ffffff', '#f0f2f5', '#e9edf1', '#e5e8ed', '#eff1f4', '#cbd1d9', '#232830', '#5d6572', '#626b77'],
  dark: ['#141618', '#141618', '#1b1e22', '#23272c', '#292e34', '#292e34', '#30363d', '#353b43', '#2b3036', '#505964', '#eceef2', '#b6bdc8', '#a0a8b5'],
}
const graphite = {
  light: ['#f5f5f5', '#f7f7f7', '#ffffff', '#f5f5f5', '#ffffff', '#efefef', '#e7e7e7', '#e4e4e4', '#eeeeee', '#c9c9c9', '#242424', '#606060', '#6b6b6b'],
  dark: ['#161616', '#161616', '#1e1e1e', '#272727', '#2d2d2d', '#303030', '#373737', '#3b3b3b', '#303030', '#575757', '#eeeeee', '#bebebe', '#a5a5a5'],
}
const sand = {
  light: ['#f4f1eb', '#f8f6f2', '#fffefa', '#f6f3ed', '#fffefa', '#f0ece4', '#e9e2d7', '#e4ddd2', '#eee8df', '#cfc3b2', '#302b25', '#665e53', '#756c60'],
  dark: ['#191714', '#191714', '#211e1a', '#2a2621', '#312c25', '#332d26', '#3b342b', '#443b30', '#342e26', '#625442', '#f0ebe3', '#c5baaa', '#b0a391'],
}

export const PALETTES = [
  { id: 'jade', name: '青瓷绿', description: '清爽中性 · 柔和青绿', neutrals: cool,
    light: { accent: '#177b69', hover: '#116553', ink: '#ffffff' },
    dark: { accent: '#73cbb8', hover: '#9bdfd0', ink: '#102b25' } },
  { id: 'ocean', name: '深海蓝', description: '冷灰底色 · 清晰蓝调', neutrals: cool,
    light: { accent: '#245fc7', hover: '#194da7', ink: '#ffffff' },
    dark: { accent: '#8ab4f8', hover: '#accbfa', ink: '#152944' } },
  { id: 'graphite', name: '石墨灰', description: '黑白灰阶 · 克制专注', neutrals: graphite,
    light: { accent: '#454545', hover: '#282828', ink: '#ffffff' },
    dark: { accent: '#d4d4d4', hover: '#eeeeee', ink: '#242424' } },
  { id: 'sand', name: '暖砂棕', description: '暖白底色 · 沉静棕调', neutrals: sand,
    light: { accent: '#87602f', hover: '#6d4821', ink: '#ffffff' },
    dark: { accent: '#d6b17c', hover: '#e8caa0', ink: '#2e2315' } },
]
export const DEFAULT_PALETTE = 'jade'
export function normalizePalette(value) {
  return PALETTES.some(p => p.id === value) ? value : DEFAULT_PALETTE
}
export function normalizeTheme(value) {
  return ['light', 'dark', 'system'].includes(value) ? value : 'system'
}
const neutralNames = ['bg-frame', 'bg-primary', 'bg-secondary', 'bg-tertiary', 'bg-elevated', 'bg-hover', 'bg-active', 'border-primary', 'border-secondary', 'border-hover', 'text-primary', 'text-secondary', 'text-tertiary']
function mix(a, b, amount) {
  const channels = color => color.match(/[\da-f]{2}/gi).map(c => parseInt(c, 16))
  const to = channels(b)
  return '#' + channels(a).map((c, i) => Math.round(c * (1 - amount) + to[i] * amount).toString(16).padStart(2, '0')).join('')
}
export function paletteTokens(id, mode) {
  const palette = PALETTES.find(p => p.id === normalizePalette(id))
  const effectiveMode = mode === 'dark' ? 'dark' : 'light'
  const { accent, hover, ink } = palette[effectiveMode]
  const tokens = Object.fromEntries(neutralNames.map((key, i) => [`--${key}`, palette.neutrals[effectiveMode][i]]))
  const surface = tokens['--bg-secondary']
  Object.assign(tokens, {
    '--primary': accent, '--primary-hover': hover,
    '--primary-strong': accent, '--primary-strong-hover': hover,
    '--primary-text': accent, '--primary-contrast': ink,
    '--primary-light': mix(accent, surface, 0.92),
    '--primary-lighter': mix(accent, surface, 0.96),
    '--text-inverse': ink,
    '--chat-bg': surface, '--chat-bubble-bg': tokens['--bg-tertiary'],
    '--chat-bubble-border': tokens['--border-primary'], '--chat-user-bg': accent,
    '--el-color-primary': accent, '--el-color-primary-dark-2': hover,
    '--el-color-info-light-9': tokens['--bg-tertiary'],
    '--el-color-info-light-8': tokens['--border-primary'],
  })
  for (const step of [3, 5, 7, 8, 9]) tokens[`--el-color-primary-light-${step}`] = mix(accent, surface, step / 10)
  return tokens
}
