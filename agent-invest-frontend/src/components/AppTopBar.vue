<template>
  <header class="app-topbar">
    <div class="topbar-left">
      <button v-if="!isDesktop" type="button" class="icon-btn mobile-menu-btn" aria-label="打开导航菜单" @click="$emit('toggle-sidebar')">
        <el-icon><Menu /></el-icon>
      </button>
      <nav class="topbar-crumbs" aria-label="位置">
        <router-link to="/" class="crumb-home" aria-label="返回首页">
          <el-icon><House /></el-icon>
        </router-link>
        <span class="sep">/</span>
        <span class="crumb-current">{{ currentTitle }}</span>
      </nav>
    </div>

    <div class="topbar-search">
      <el-icon class="search-icon"><Search /></el-icon>
      <input
        ref="searchInputRef"
        v-model="keyword"
        class="search-input"
        type="text"
        spellcheck="false"
        aria-label="搜索股票代码"
        :placeholder="isDesktop ? '搜索股票代码' : '搜索股票代码'"
        @keyup.enter="onSearch"
        @keyup.esc="searchInputRef && searchInputRef.blur()"
      />
      <kbd v-if="isDesktop" class="search-kbd">⌘K</kbd>
    </div>

    <div class="topbar-right">
      <div class="market-pill" :class="{ open: isTrading }" :title="`市场数据 · ${marketTime || '--'}`">
        <span class="dot" />
        <span class="label">{{ marketStatus }}</span>
        <span v-if="isDesktop && marketTime" class="clock">{{ marketTime }}</span>
      </div>

      <el-tooltip content="预警中心" placement="bottom" :show-after="400">
        <button type="button" class="icon-btn" aria-label="预警中心" @click="goAlerts">
          <el-icon><Bell /></el-icon>
        </button>
      </el-tooltip>
      <el-tooltip content="全局设置" placement="bottom" :show-after="400">
        <button type="button" class="icon-btn" aria-label="全局设置" @click="$emit('open-settings')">
          <el-icon><Tools /></el-icon>
        </button>
      </el-tooltip>
      <el-popover
        v-model:visible="paletteVisible"
        trigger="click"
        role="dialog"
        title="界面配色"
        placement="bottom-end"
        :width="360"
        :show-arrow="false"
        :popper-options="{ modifiers: [{ name: 'preventOverflow', options: { padding: 12 } }] }"
        popper-class="palette-popover"
        @after-enter="palettePickerRef?.focusSelected()"
      >
        <template #reference>
          <button ref="paletteButtonRef" type="button" class="icon-btn palette-trigger"
            aria-label="切换界面配色" title="切换界面配色">
            <el-icon><Brush /></el-icon>
            <span class="palette-indicator" aria-hidden="true" />
          </button>
        </template>
        <section @keydown.esc.stop.prevent="closePalette">
          <PalettePicker ref="palettePickerRef" />
        </section>
      </el-popover>
      <el-tooltip :content="isDark ? '切换浅色模式' : '切换深色模式'" placement="bottom" :show-after="400">
        <button
          type="button"
          class="icon-btn"
          :aria-label="isDark ? '切换浅色模式' : '切换深色模式'"
          @click="toggleTheme"
        >
          <el-icon><Sunny v-if="isDark" /><Moon v-else /></el-icon>
        </button>
      </el-tooltip>

      <el-dropdown trigger="click" @command="onCommand">
        <div class="user-chip" role="button" tabindex="0">
          <span class="avatar">{{ initial }}</span>
          <span v-if="isDesktop" class="user-name">{{ username }}</span>
          <el-icon class="caret"><ArrowDown /></el-icon>
        </div>
        <template #dropdown>
          <el-dropdown-menu>
            <el-dropdown-item disabled>{{ username }}</el-dropdown-item>
            <el-dropdown-item divided command="logout">退出登录</el-dropdown-item>
          </el-dropdown-menu>
        </template>
      </el-dropdown>
    </div>
  </header>
</template>

<script setup>
import { createMarketQuotePoller } from '@/utils/marketQuotePoller'
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ArrowDown, Bell, Brush, House, Menu, Moon, Search, Sunny, Tools } from '@element-plus/icons-vue'
import { useTheme } from '@/composables/useTheme'
import PalettePicker from './PalettePicker.vue'
import { revalidateSWR } from '@/utils/passiveSWR'
import { marketApi } from '@/api/market'
import { isMobileViewport } from '@/utils/breakpoint'

const emit = defineEmits(['open-settings', 'logout', 'toggle-sidebar'])

const STATUS_TTL = 30000
const TITLES = {
  '/': '市场总览',
  '/research': '个股研究',
  '/portfolio': '持仓看板',
  '/history': '分析记录',
  '/alerts': '预警中心',
  '/news': '市场动态',
  '/strategy': '分析策略',
  '/skill': 'Agent 能力'
}

const route = useRoute()
const router = useRouter()
const { isDark, toggleTheme } = useTheme()
const paletteVisible = ref(false)
const palettePickerRef = ref(null)
const paletteButtonRef = ref(null)
const closePalette = () => {
  paletteVisible.value = false
  paletteButtonRef.value?.focus()
}

const username = computed(() => localStorage.getItem('username') || '用户')
const initial = computed(() => (username.value || '?').slice(0, 1).toUpperCase())
const keyword = ref('')
const searchInputRef = ref(null)

const onShortcutKey = (event) => {
  if ((event.metaKey || event.ctrlKey) && event.key.toLowerCase() === 'k') {
    event.preventDefault()
    if (searchInputRef.value) {
      searchInputRef.value.focus()
      searchInputRef.value.select?.()
    }
  }
}

const formatDateTime = (value) => {
  if (!value) return ''
  const date = new Date(value)
  if (Number.isNaN(date.getTime())) return String(value).replace('T', ' ').slice(0, 16)
  return date.toLocaleString('zh-CN', {
    hour12: false,
    month: '2-digit',
    day: '2-digit',
    hour: '2-digit',
    minute: '2-digit'
  })
}

const isDesktop = ref(typeof window !== 'undefined' ? !isMobileViewport(window.innerWidth) : true)
const onResize = () => { isDesktop.value = !isMobileViewport(window.innerWidth) }

const marketStatus = ref('休市')
const marketTime = ref('')
const isTrading = computed(() => marketStatus.value === '交易中')

const currentTitle = computed(() => {
  if (route.path.startsWith('/analysis-review')) return '分析复盘'
  return TITLES[route.path] || route.meta?.title || '工作台'
})

let statusPoller = null
const refreshStatus = async () => {
  try {
    const value = await revalidateSWR({
      key: 'market:status',
      ttl: STATUS_TTL,
      loader: async () => (await marketApi.getStatus()).data || {}
    })
    if (value && Object.keys(value).length) {
      marketStatus.value = value.status || marketStatus.value
      marketTime.value = formatDateTime(value.time)
    }
  } catch {
    /* keep last known status */
  }
}

onMounted(() => {
  // 状态端点必须跨开收盘持续刷新，隐藏页面时暂停。
  statusPoller = createMarketQuotePoller({ refresh: refreshStatus, intervalMs: STATUS_TTL, isTrading: () => true })
  statusPoller.start()
  window.addEventListener('resize', onResize)
  window.addEventListener('keydown', onShortcutKey)
})

onBeforeUnmount(() => {
  statusPoller?.stop()
  window.removeEventListener('resize', onResize)
  window.removeEventListener('keydown', onShortcutKey)
})

const onSearch = () => {
  const q = keyword.value.trim()
  if (!q) return
  router.push({ path: '/research', query: { stockCode: q } })
  keyword.value = ''
}

const goAlerts = () => router.push('/alerts')
const onCommand = (command) => {
  if (command === 'logout') emit('logout')
}
</script>

<style scoped>
.app-topbar {
  flex-shrink: 0;
  height: 56px;
  display: flex;
  align-items: center;
  gap: 16px;
  padding: 0 16px;
  background: var(--bg-frame);
  border-bottom: none;
}

.topbar-left {
  display: flex;
  align-items: center;
  min-width: 0;
}

.topbar-crumbs {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: 13px;
  color: var(--text-secondary);
}

.crumb-home {
  display: inline-flex;
  align-items: center;
  color: var(--text-tertiary);
}

.crumb-home:hover {
  color: var(--primary);
}

.sep {
  color: var(--text-tertiary);
  opacity: 0.45;
}

.crumb-current {
  color: var(--text-primary);
  font-weight: 500;
  max-width: 160px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.topbar-search {
  flex: 0 1 360px;
  min-width: 0;
  position: relative;
  display: flex;
  align-items: center;
  height: 34px;
  padding: 0 10px;
  background: var(--bg-secondary);
  border: 1px solid var(--border-primary);
  border-radius: 8px;
  transition: border-color 0.15s ease, background 0.15s ease;
}

.topbar-search:focus-within {
  border-color: var(--primary);
  background: var(--bg-secondary);
}

.search-icon {
  color: var(--text-tertiary);
  font-size: 14px;
  margin-right: 6px;
}

.search-input {
  flex: 1;
  min-width: 0;
  border: 0;
  outline: 0;
  background: transparent;
  color: var(--text-primary);
  font-size: 13px;
  height: 100%;
}

.search-input::placeholder {
  color: var(--text-tertiary);
}

.search-kbd {
  font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
  font-size: var(--fs-aux);
  color: var(--text-tertiary);
  border: 1px solid var(--border-primary);
  border-radius: 4px;
  padding: 1px 5px;
}

.topbar-right {
  margin-left: auto;
  display: flex;
  align-items: center;
  gap: 8px;
}

.market-pill {
  display: flex;
  align-items: center;
  gap: 6px;
  height: 30px;
  padding: 0 10px;
  border-radius: 0;
  background: transparent;
  border: 0;
  font-size: 12px;
  color: var(--text-secondary);
  white-space: nowrap;
}

.market-pill .dot {
  width: 7px;
  height: 7px;
  border-radius: 50%;
  background: var(--text-tertiary);
}

.market-pill.open .dot {
  background: var(--stock-up, #16a34a);

}

.market-pill.open {
  color: var(--text-primary);
}

.market-pill .clock {
  color: var(--text-tertiary);
  font-variant-numeric: tabular-nums;
}

.icon-btn {
  width: 34px;
  height: 34px;
  display: flex;
  align-items: center;
  justify-content: center;
  border-radius: 8px;
  border: 1px solid transparent;
  background: transparent;
  color: var(--text-secondary);
  cursor: pointer;
  font-size: 16px;
  transition: background 0.15s ease, color 0.15s ease;
}

.palette-trigger { position: relative; }
.palette-trigger[aria-expanded="true"] { background: var(--primary-light); color: var(--primary-text); }
.palette-indicator { position: absolute; bottom: 5px; width: 12px; height: 3px; border-radius: 2px; background: var(--primary); }
:global(.palette-popover.el-popper) {
  max-width: calc(100vw - 24px);
  max-height: calc(100dvh - 80px);
  overflow-y: auto;
  padding: 18px;
}

.icon-btn:hover {
  background: var(--bg-hover);
  color: var(--text-primary);
}

.icon-btn:focus-visible,
.user-chip:focus-visible {
  outline: 2px solid var(--primary);
  outline-offset: 2px;
}

.user-chip {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 4px 8px 4px 4px;
  border-radius: 999px;
  cursor: pointer;
  outline: none;
  transition: background 0.15s ease;
}

.user-chip:hover,
.user-chip:focus-visible {
  background: var(--bg-hover);
}

.avatar {
  width: 28px;
  height: 28px;
  border-radius: 50%;
  display: flex;
  align-items: center;
  justify-content: center;
  background: var(--bg-active);
  color: var(--text-primary);
  font-size: 12px;
  font-weight: 600;
}

.user-name {
  font-size: 13px;
  color: var(--text-primary);
  max-width: 96px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.caret {
  font-size: 11px;
  color: var(--text-tertiary);
}



@media (min-width: 769px) and (max-width: 1180px) {
  .market-pill .clock, .user-name { display: none; }
  .app-topbar { gap: 12px; }
}

@media (max-width: 768px) {
  .app-topbar {
    gap: 8px;
    padding: 0 10px;
  }
  .topbar-search {
    display: none;
  }
  .icon-btn { width: 44px; height: 44px; }
  .topbar-right { gap: 0; }
  .market-pill { display: none; }
  .crumb-home, .sep { display: none; }
  .crumb-current {
    max-width: 84px;
  }
}
</style>
