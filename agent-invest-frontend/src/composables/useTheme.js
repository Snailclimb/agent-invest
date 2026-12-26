import { ref, readonly, onMounted, onBeforeUnmount } from 'vue'
import { PALETTES, normalizePalette, normalizeTheme, paletteTokens } from '../theme/palettes'

const THEME_KEY = 'agentinvest-theme'
const PALETTE_KEY = 'agentinvest-palette'
const mediaQuery = window.matchMedia('(prefers-color-scheme: dark)')
function readPreference(key) {
  try { return localStorage.getItem(key) } catch { return null }
}
function savePreference(key, value) {
  // 浏览器禁用本地存储时，本次会话仍可切换外观。
  try { localStorage.setItem(key, value) } catch { /* session-only preference */ }
}
const theme = ref(normalizeTheme(readPreference(THEME_KEY)))
const palette = ref(normalizePalette(readPreference(PALETTE_KEY)))
const isDark = ref(false)
let subscribers = 0

function apply() {
  const mode = theme.value === 'system' ? (mediaQuery.matches ? 'dark' : 'light') : theme.value
  const root = document.documentElement
  for (const [key, value] of Object.entries(paletteTokens(palette.value, mode))) root.style.setProperty(key, value)
  root.style.colorScheme = mode
  root.setAttribute('data-palette', palette.value)
  root.setAttribute('data-theme', mode)
  isDark.value = mode === 'dark'
}
function onMediaChange() {
  if (theme.value === 'system') apply()
}
function onStorage(event) {
  if (![THEME_KEY, PALETTE_KEY, null].includes(event.key)) return
  theme.value = normalizeTheme(readPreference(THEME_KEY))
  palette.value = normalizePalette(readPreference(PALETTE_KEY))
  apply()
}
function setTheme(value) {
  theme.value = normalizeTheme(value)
  savePreference(THEME_KEY, theme.value)
  apply()
}
function setPalette(value) {
  palette.value = normalizePalette(value)
  savePreference(PALETTE_KEY, palette.value)
  apply()
}
// 在首个组件渲染前恢复偏好，避免刷新后先显示默认配色。
apply()

export function useTheme() {
  onMounted(() => {
    if (subscribers++ === 0) {
      mediaQuery.addEventListener('change', onMediaChange)
      window.addEventListener('storage', onStorage)
      apply()
    }
  })
  onBeforeUnmount(() => {
    if (--subscribers === 0) {
      mediaQuery.removeEventListener('change', onMediaChange)
      window.removeEventListener('storage', onStorage)
    }
  })
  return {
    theme: readonly(theme), isDark: readonly(isDark), palette: readonly(palette), palettes: PALETTES,
    setTheme, setPalette, toggleTheme: () => setTheme(isDark.value ? 'light' : 'dark'),
  }
}
