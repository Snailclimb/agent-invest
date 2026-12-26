<template>
  <header class="page-header">
    <div class="page-header-main">
      <nav v-if="breadcrumb?.length" class="page-breadcrumb" aria-label="面包屑">
        <router-link to="/" class="crumb crumb-home" aria-label="返回首页">
          <el-icon><House /></el-icon>
        </router-link>
        <template v-for="(crumb, i) in breadcrumb" :key="i">
          <span class="sep">/</span>
          <span class="crumb" :class="{ active: i === breadcrumb.length - 1 }">{{ crumb }}</span>
        </template>
      </nav>
      <h1 class="page-title">{{ title }}</h1>
      <p v-if="subtitle" class="page-subtitle">{{ subtitle }}</p>
    </div>

    <div v-if="$slots.actions || $slots.status" class="page-header-aside">
      <slot name="status" />
      <slot name="actions" />
    </div>
  </header>
</template>

<script setup>
import { House } from '@element-plus/icons-vue'

defineProps({
  title: { type: String, required: true },
  subtitle: { type: String, default: '' },
  breadcrumb: { type: Array, default: () => [] }
})
</script>

<style scoped>
.page-header {
  position: sticky;
  top: 0;
  z-index: 20;
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  gap: 12px;
  padding: 0 0 20px;
  background: var(--bg-secondary);
  border-bottom: 0;
}

.page-header-main {
  min-width: 0;
}

.page-breadcrumb {
  display: flex;
  align-items: center;
  gap: 6px;
  margin-bottom: 6px;
  font-size: 12px;
  color: var(--text-tertiary);
}

.page-breadcrumb .crumb {
  color: var(--text-tertiary);
  white-space: nowrap;
}

.page-breadcrumb .crumb.active {
  color: var(--text-secondary);
  font-weight: 500;
}

.page-breadcrumb .crumb-home {
  display: inline-flex;
  align-items: center;
}

.page-breadcrumb .crumb-home:hover {
  color: var(--primary);
}

.page-breadcrumb .sep {
  opacity: 0.45;
}

.page-title {
  margin: 0;
  color: var(--text-primary);
  font-size: var(--fs-page-title);
  font-weight: 600;
  line-height: 1.3;
  letter-spacing: -0.01em;
}

.page-subtitle {
  margin: 8px 0 0;
  color: var(--text-secondary);
  font-size: 13px;
  line-height: 1.7;
  max-width: 72ch;
}

.page-header-aside {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-shrink: 0;
}

@media (max-width: 768px) {
  .page-header {
    flex-direction: column;
    align-items: flex-start;
    padding: 0 0 12px;
  }

  .page-title {
    font-size: var(--fs-page-title-mobile);
  }

  .page-header-aside {
    width: 100%;
    flex-wrap: wrap;
  }
}
</style>
