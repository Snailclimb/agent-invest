<template>
  <div class="compact-row-actions">
    <el-button
      text
      size="small"
      type="primary"
      :disabled="primaryAction.disabled"
      @click="$emit('select', primaryAction.command)"
    >
      {{ primaryAction.label }}
    </el-button>
    <el-dropdown
      trigger="click"
      popper-class="compact-row-action-menu"
      @command="$emit('select', $event)"
    >
      <el-button text size="small">更多</el-button>
      <template #dropdown>
        <el-dropdown-menu>
          <el-dropdown-item
            v-for="action in menuActions"
            :key="action.command"
            :command="action.command"
            :disabled="action.disabled"
            :divided="action.divided"
            :class="{ 'is-danger-action': action.danger }"
          >
            {{ action.label }}
          </el-dropdown-item>
        </el-dropdown-menu>
      </template>
    </el-dropdown>
  </div>
</template>

<script setup>
defineProps({
  primaryAction: {
    type: Object,
    required: true
  },
  menuActions: {
    type: Array,
    default: () => []
  }
})

defineEmits(['select'])
</script>

<style scoped>
.compact-row-actions {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  white-space: nowrap;
}

.compact-row-actions :deep(.el-button) {
  margin-left: 0;
}

:global(.compact-row-action-menu .is-danger-action) {
  color: var(--el-color-danger);
}

:global(.compact-row-action-menu .is-danger-action:not(.is-disabled):hover) {
  color: var(--el-color-danger);
  background: var(--el-color-danger-light-9);
}
</style>
