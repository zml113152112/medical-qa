<template>
  <el-dialog
    :model-value="modelValue"
    :title="title"
    :width="width"
    @update:model-value="$emit('update:modelValue', $event)"
  >
    <slot />
    <div v-if="$slots.hint" class="mqa-hint" style="margin-top: 8px">
      <slot name="hint" />
    </div>
    <template #footer>
      <slot name="footer">
        <el-button @click="close">{{ cancelText }}</el-button>
        <el-button :type="confirmType" :loading="loading" @click="$emit('confirm')">{{ confirmText }}</el-button>
      </slot>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
/**
 * 表单弹窗（共用体）：
 * 统一 el-dialog + 表单内容插槽 + 底部「取消 / 确认」按钮；
 * 页面通过 props 配置标题、宽度、按钮文案/类型/loading，通过插槽传入表单与提示说明。
 */
withDefaults(
  defineProps<{
    modelValue: boolean
    title: string
    width?: string
    loading?: boolean
    confirmText?: string
    cancelText?: string
    confirmType?: 'primary' | 'success' | 'warning' | 'danger' | 'info'
  }>(),
  {
    width: '520px',
    loading: false,
    confirmText: '保存',
    cancelText: '取消',
    confirmType: 'primary'
  }
)

const emit = defineEmits<{
  (e: 'update:modelValue', value: boolean): void
  (e: 'confirm'): void
}>()

function close(): void {
  emit('update:modelValue', false)
}
</script>
