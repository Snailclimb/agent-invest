<template>
  <div class="layout-container">
    <aside :class="['sidebar', { collapsed: effectiveCollapsed, open: mobileSidebarOpen }]">
      <div class="logo">
        <div class="logo-icon">
          <svg width="28" height="28" viewBox="0 0 28 28" fill="none" xmlns="http://www.w3.org/2000/svg">
            <rect width="28" height="28" rx="8" fill="var(--primary-strong)"/>
            <path d="M8 18L12 10L16 15L20 8" stroke="var(--primary-contrast)" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round"/>
            <circle cx="20" cy="8" r="2" fill="var(--primary-contrast)"/>
          </svg>
        </div>
        <div class="logo-text">
          <h2>AgentInvest</h2>
          <p>AI 投研工作台</p>
        </div>
      </div>

      <el-menu
        :default-active="activeMenu"
        class="main-menu"
        :collapse="effectiveCollapsed"
        router
        @select="onMenuSelect"
      >
        <el-menu-item index="/">
          <el-icon><DataBoard /></el-icon>
          <span>市场总览</span>
        </el-menu-item>

        <div class="menu-group-label">投研</div>
        <el-menu-item index="/research">
          <el-icon><TrendCharts /></el-icon>
          <span>个股研究</span>
        </el-menu-item>
        <el-menu-item index="/portfolio">
          <el-icon><Wallet /></el-icon>
          <span>持仓看板</span>
        </el-menu-item>
        <el-menu-item index="/history">
          <el-icon><Clock /></el-icon>
          <span>分析记录</span>
        </el-menu-item>

        <div class="menu-group-label">市场与监控</div>
        <el-menu-item index="/alerts">
          <el-icon><Warning /></el-icon>
          <span>预警中心</span>
        </el-menu-item>
        <el-menu-item index="/news">
          <el-icon><Bell /></el-icon>
          <span>市场动态</span>
        </el-menu-item>

        <el-menu-item v-if="adminVisible" index="/system/monitor">
          <el-icon><DataBoard /></el-icon>
          <span>系统监控</span>
        </el-menu-item>

        <div class="menu-group-label">Agent 配置</div>
        <el-menu-item index="/strategy">
          <el-icon><Setting /></el-icon>
          <span>分析策略</span>
        </el-menu-item>
        <el-menu-item index="/skill">
          <el-icon><Collection /></el-icon>
          <span>Agent 能力</span>
        </el-menu-item>
      </el-menu>

      <el-tooltip :content="effectiveCollapsed ? '展开导航' : '收起导航'" placement="right" :show-after="300">
        <button
          type="button"
          class="sidebar-collapse-btn"
          :aria-label="effectiveCollapsed ? '展开导航' : '收起导航'"
          :aria-expanded="!effectiveCollapsed"
          @click="toggleSidebar"
        >
          <el-icon><ArrowRight v-if="effectiveCollapsed" /><ArrowLeft v-else /></el-icon>
        </button>
      </el-tooltip>
    </aside>

    <div v-if="showBackdrop" class="sidebar-backdrop" @click="closeMobileSidebar" />

    <div class="main-content">
      <AppTopBar @open-settings="settingsDialogVisible = true" @logout="logout" @toggle-sidebar="toggleMobileSidebar" />
      <div class="workspace-sheet">
        <ResearchUseNotice />
        <main class="content-scroll">
          <router-view />
        </main>
      </div>
    </div>

    <GlobalSettingsDialog v-if="settingsDialogVisible" v-model="settingsDialogVisible" />
  </div>
</template>

<script setup>
import { computed, defineAsyncComponent, onBeforeUnmount, onMounted, provide, readonly, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { authApi } from '@/api/auth'
import ResearchUseNotice from '@/components/ResearchUseNotice.vue'
import {
  ArrowLeft,
  ArrowRight,
  Bell,
  Clock,
  Collection,
  DataBoard,
  Setting,
  TrendCharts,
  Wallet,
  Warning
} from '@element-plus/icons-vue'
import { clearSWRCache } from '@/utils/passiveSWR'
import { clearConversationStorage } from '@/utils/conversationState'
import { isMobileViewport } from '@/utils/breakpoint'
import AppTopBar from '@/components/AppTopBar.vue'

const GlobalSettingsDialog = defineAsyncComponent(() => import('@/components/GlobalSettingsDialog.vue'))

const route = useRoute()
const router = useRouter()

const activeMenu = computed(() => route.path.startsWith('/analysis-review') ? '/history' : route.path)
const settingsDialogVisible = ref(false)
const SIDEBAR_KEY = 'agentinvest-sidebar-collapsed'
const sidebarCollapsed = ref(localStorage.getItem(SIDEBAR_KEY) === '1')
const isMobile = ref(isMobileViewport(window.innerWidth))
const effectiveCollapsed = computed(() => !isMobile.value && sidebarCollapsed.value)
const mobileSidebarOpen = ref(false)
const showBackdrop = computed(() => isMobile.value && mobileSidebarOpen.value)

const toggleMobileSidebar = () => {
  if (isMobile.value) mobileSidebarOpen.value = !mobileSidebarOpen.value
}
const closeMobileSidebar = () => {
  mobileSidebarOpen.value = false
}
const onMenuSelect = () => {
  if (isMobile.value) mobileSidebarOpen.value = false
}

const onResize = () => {
  isMobile.value = isMobileViewport(window.innerWidth)
  if (!isMobile.value) mobileSidebarOpen.value = false
}

const toggleSidebar = () => {
  sidebarCollapsed.value = !sidebarCollapsed.value
  localStorage.setItem(SIDEBAR_KEY, sidebarCollapsed.value ? '1' : '0')
}

const adminVisible = ref(false)
provide('isAdmin', readonly(adminVisible))
let layoutMounted = true
const loggingOut = ref(false)
const logout = async () => {
  if (loggingOut.value) return
  loggingOut.value = true
  try {
    await authApi.logout()
  } catch (error) {
    ElMessage.error(error.message || '退出失败，请重试')
    return
  } finally {
    loggingOut.value = false
  }
  clearSWRCache()
  clearConversationStorage(localStorage)
  localStorage.removeItem('token')
  localStorage.removeItem('userId')
  localStorage.removeItem('username')
  ElMessage.success('已退出登录')
  router.push('/login')
}

const onKeydown = (event) => {
  if (event.key === 'Escape' && mobileSidebarOpen.value) mobileSidebarOpen.value = false
}

onMounted(() => {
  authApi.getCurrentUser().then(res => { if (layoutMounted) adminVisible.value = res.data?.role === 'ADMIN' }).catch(() => {})
  window.addEventListener('resize', onResize)
  window.addEventListener('keydown', onKeydown)
})
onBeforeUnmount(() => {
  layoutMounted = false
  window.removeEventListener('resize', onResize)
  window.removeEventListener('keydown', onKeydown)
})
</script>

<style scoped>
.layout-container {
  display: flex;
  height: 100vh;
  height: 100dvh;
  background: var(--bg-frame);
}

.sidebar {
  position: relative;
  width: 208px;
  padding: 0;
  background: var(--bg-frame);
  border-right: none;
  display: flex;
  flex-direction: column;
  flex-shrink: 0;
  transition: width 0.22s ease;
}

.sidebar.collapsed {
  width: 64px;
}


/* Logo */
.logo {
  height: 72px;
  display: flex;
  flex-direction: row;
  gap: 10px;
  align-items: center;
  justify-content: flex-start;
  padding: 0 20px;
  border-bottom: none;
}

.logo-icon {
  flex-shrink: 0;
  display: flex;
  align-items: center;
  justify-content: center;
}

.logo-text {
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.logo h2 {
  font-size: 17px;
  font-weight: 600;
  letter-spacing: -0.4px;
  color: var(--text-primary);
}

.logo p {
  color: var(--text-secondary);
  font-size: 12px;
  letter-spacing: 0;
}

.sidebar.collapsed .logo-text {
  display: none;
}

.sidebar.collapsed .logo {
  justify-content: center;
  padding: 0 8px;
}

/* Navigation */
.main-menu {
  border-right: none;
  flex: 1;
  background: transparent;
  padding: 4px 12px;
  overflow-x: hidden;
  overflow-y: auto;
}

.sidebar.collapsed .main-menu {
  padding: 8px 4px;
}

.sidebar.collapsed .main-menu :deep(.el-menu-item > span) {
  display: none;
}

.menu-group-label {
  margin: 24px 12px 8px;
  color: var(--text-tertiary);
  font-size: 12px;
  font-weight: 400;
  letter-spacing: 0;
  line-height: 1.2;
}

.sidebar.collapsed .menu-group-label {
  height: 1px;
  margin: 10px 8px;
  overflow: hidden;
  background: var(--border-primary);
  color: transparent;
  font-size: 0;
}

.main-menu :deep(.el-menu-item) {
  margin: 2px 0;
  border-radius: 8px;
  color: var(--text-secondary);
  font-size: 14px;
  height: 40px;
  line-height: 40px;
  position: relative;
  transition: background-color 0.2s ease, color 0.2s ease;
}

.main-menu :deep(.el-menu-item .el-icon) {
  font-size: 17px;
}

.main-menu :deep(.el-menu-item:hover) {
  background: var(--bg-hover);
  color: var(--text-primary);
}

.main-menu :deep(.el-menu-item.is-active) {
  background: var(--bg-active);
  color: var(--text-primary);
  font-weight: 500;
}


.main-menu :deep(.el-menu-item.is-active .el-icon) {
  color: var(--text-primary);
}

.sidebar-collapse-btn {
  display: flex;
  align-items: center;
  justify-content: center;
  flex-shrink: 0;
  align-self: flex-end;
  width: 36px;
  height: 36px;
  margin: 12px 14px;
  border: 1px solid var(--border-primary);
  border-radius: var(--radius-sm);
  background: transparent;
  color: var(--text-secondary);
  cursor: pointer;
}
.sidebar-collapse-btn:hover { background: var(--bg-active); color: var(--text-primary); }

/* Main Content */
.main-content {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  background: var(--bg-frame);
  transition: var(--transition-theme);
}

.workspace-sheet {
  display: flex;
  flex: 1;
  flex-direction: column;
  min-height: 0;
  margin: 0 8px 8px 0;
  overflow: hidden;
  border: 1px solid var(--border-primary);
  border-radius: 12px;
  background: var(--bg-secondary);
}

/* Width = 208px navigation + flexible sheet + 8px inset; inner gutters are 28px. */
.content-scroll {
  flex: 1;
  min-height: 0;
  overflow: auto;
  padding: 24px 28px 28px;
}

.sidebar-backdrop {
  position: fixed;
  inset: 0;
  background: rgba(0, 0, 0, 0.45);
  z-index: 99;
  display: none;
}

@media (max-width: 768px) {
  .sidebar {
    position: fixed;
    left: 0;
    top: 0;
    bottom: 0;
    z-index: 100;
    width: 220px;
    transform: translateX(-100%);
    transition: transform 0.22s ease;
  }

  .sidebar.open {
    transform: translateX(0);
    box-shadow: 4px 0 24px rgba(0, 0, 0, 0.28);
  }

  .sidebar-collapse-btn {
    display: none;
  }

  .sidebar-backdrop {
    display: block;
  }

  .workspace-sheet { margin: 0; border: 0; border-radius: 0; }
  .content-scroll { padding: 12px 16px; }
  .main-menu :deep(.el-menu-item) { height: 44px; line-height: 44px; }
}
</style>
