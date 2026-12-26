<template>
  <fieldset ref="pickerRef" class="palette-picker" aria-label="配色方案">
    <p class="palette-description">点击预览，即时切换。</p>
    <div class="palette-options">
      <label v-for="option in palettes" :key="option.id" class="palette-option" :class="{ selected: palette === option.id }">
        <input type="radio" name="interface-palette" :value="option.id" :checked="palette === option.id"
          :aria-label="option.name" @change="setPalette(option.id)" />
        <span class="palette-preview" :style="previewStyle(option.id)" aria-hidden="true">
          <span class="preview-surface"><span class="preview-ink">Aa</span><span class="preview-accent"></span></span>
          <span class="preview-swatches"><i></i><i></i><i></i><i></i></span>
        </span>
        <span class="palette-caption"><span class="palette-name">{{ option.name }}</span><span class="palette-check" aria-hidden="true"><el-icon v-if="palette === option.id"><Check /></el-icon></span></span>
        <span class="palette-detail">{{ option.description }}</span>
      </label>
    </div>
    <p class="palette-status" role="status">当前：{{ selectedName }} · {{ isDark ? '深色' : '浅色' }}模式</p>
    <p class="palette-note">自动保存，行情仍为红涨绿跌。</p>
  </fieldset>
</template>

<script setup>
import { computed, ref } from 'vue'
import { Check } from '@element-plus/icons-vue'
import { useTheme } from '@/composables/useTheme'
import { paletteTokens } from '@/theme/palettes'
const { palette, palettes, setPalette, isDark } = useTheme()
const pickerRef = ref(null)
defineExpose({ focusSelected: () => pickerRef.value?.querySelector('input:checked')?.focus() })
const selectedName = computed(() => palettes.find(option => option.id === palette.value).name)
function previewStyle(id) {
  const tokens = paletteTokens(id, isDark.value ? 'dark' : 'light')
  return {
    '--preview-ground': tokens['--bg-frame'], '--preview-surface': tokens['--bg-secondary'],
    '--preview-ink': tokens['--text-primary'], '--preview-accent': tokens['--primary'],
    '--preview-soft': tokens['--primary-light'], '--preview-border': tokens['--border-primary'],
  }
}
</script>

<style scoped>
.palette-picker { border: 0; min-width: 0; margin: 0; padding: 0; }
.palette-description, .palette-note { color: var(--text-secondary); font-size: 13px; line-height: 1.7; }
.palette-description { margin: 4px 0 14px; }
.palette-options { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 10px; }
.palette-option { position: relative; min-width: 0; padding: 8px 8px 12px; border: 1px solid var(--border-primary); border-radius: 10px; cursor: pointer; background: var(--bg-secondary); transition: border-color .15s ease; }
.palette-option:hover { border-color: var(--border-hover); }
.palette-option.selected { border-color: var(--primary-strong); }
.palette-option:has(input:focus-visible) { outline: 2px solid var(--primary-strong); outline-offset: 3px; }
.palette-option input { position: absolute; width: 1px; height: 1px; opacity: 0; }
.palette-preview { display: flex; flex-direction: column; gap: 8px; padding: 10px; border: 1px solid var(--preview-border); border-radius: 5px; background: var(--preview-ground); }
.preview-surface { display: flex; align-items: center; justify-content: space-between; padding: 8px; background: var(--preview-surface); border: 1px solid var(--preview-border); border-radius: 4px; }
.preview-ink { font-size: 18px; line-height: 1.1; font-weight: 600; letter-spacing: -1px; color: var(--preview-ink); }
.preview-accent { width: 18px; height: 18px; border-radius: 50%; background: var(--preview-accent); }
.preview-swatches { display: flex; gap: 5px; }
.preview-swatches i { flex: 1; height: 7px; border-radius: 2px; background: var(--preview-ink); }
.preview-swatches i:nth-child(2) { background: var(--preview-accent); }
.preview-swatches i:nth-child(3) { background: var(--preview-soft); }
.preview-swatches i:nth-child(4) { background: var(--preview-border); }
.palette-caption { display: flex; align-items: center; justify-content: space-between; gap: 4px; margin: 10px 4px 4px; }
.palette-name { font-size: 14px; font-weight: 600; color: var(--text-primary); }
.palette-check { width: 18px; color: var(--primary-text); font-size: 14px; }
.palette-detail { display: block; margin: 0 4px; color: var(--text-secondary); font-size: 12px; line-height: 1.6; }
.palette-status { margin: 16px 0 4px; color: var(--text-primary); font-size: 13px; }
</style>
