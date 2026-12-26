<template>
  <div class="list-empty" role="status" aria-live="polite">
    <el-icon v-if="icon" class="list-empty-icon"><component :is="icon" /></el-icon>
    <span class="list-empty-text">{{ description }}</span>
  </div>
</template>

<script setup>
defineProps({
  description: { type: String, default: '暂无数据' },
  icon: { type: [Object, Function], default: null }
})
</script>

<style scoped>
.list-empty {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 8px;
  padding: 22px 8px;
  text-align: center;
}
.list-empty-icon {
  font-size: 24px;
  color: var(--text-tertiary);
  opacity: 0.45;
}
.list-empty-text {
  color: var(--text-tertiary);
  font-size: 12px;
  line-height: 1.5;
  max-width: 32ch;
}
</style>
