<template>
  <div class="mqa-page-header">
    <div>
      <h2>{{ title }}</h2>
      <p v-if="description">{{ description }}</p>
    </div>
    <div class="mqa-page-header-actions">
      <slot name="actions" />
    </div>
  </div>
</template>

<script setup lang="ts">
defineProps({
  title: { type: String, required: true },
  description: { type: String, default: '' }
})
</script>

<style scoped>
.mqa-page-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  margin-bottom: 16px;
  flex-wrap: wrap;
}
.mqa-page-header h2 { margin: 0; font-size: 20px; font-weight: 600; }
.mqa-page-header p { margin: 4px 0 0; color: var(--mqa-muted); font-size: 13px; }
</style>
