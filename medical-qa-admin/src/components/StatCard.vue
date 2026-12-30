<template>
  <div class="mqa-stat" :class="tone">
    <div class="mqa-stat-label">{{ label }}</div>
    <div class="mqa-stat-value">
      <slot>{{ value }}</slot>
    </div>
  </div>
</template>

<script setup lang="ts">
/**
 * 统计卡片（共用体）：
 * 首页看板、向量化状态、Token 统计等页面共用，通过 label/value/tone 入参区分指标与配色。
 */
withDefaults(
  defineProps<{
    label: string
    value?: string | number
    tone?: '' | 'primary' | 'success' | 'warning' | 'danger'
  }>(),
  { value: 0, tone: '' }
)
</script>
