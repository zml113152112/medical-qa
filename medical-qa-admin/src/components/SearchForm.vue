<template>
  <el-form
    class="mqa-card mqa-search"
    :inline="inline"
    :model="model"
    :label-width="labelWidth"
    @submit.prevent
  >
    <slot />
    <el-form-item v-if="showActions">
      <el-button type="primary" :icon="searchIcon ?? Search" @click="$emit('search')">{{ searchText }}</el-button>
      <el-button v-if="showReset" :icon="resetIcon ?? undefined" @click="$emit('reset')">{{ resetText }}</el-button>
    </el-form-item>
    <slot name="extra" />
  </el-form>
</template>

<script setup lang="ts">
import { Search } from '@element-plus/icons-vue'
import type { Component } from 'vue'

/**
 * 查询筛选表单（共用体）：
 * 统一 mqa-card + mqa-search 容器、查询/重置按钮；
 * 页面通过默认插槽传入筛选项，通过 props 配置按钮文案、图标、label 宽度与是否展示操作按钮。
 */
withDefaults(
  defineProps<{
    model?: Record<string, any>
    inline?: boolean
    labelWidth?: string
    searchText?: string
    resetText?: string
    searchIcon?: Component | null
    resetIcon?: Component | null
    showActions?: boolean
    showReset?: boolean
  }>(),
  {
    inline: true,
    searchText: '查询',
    resetText: '重置',
    showActions: true,
    showReset: true
  }
)

defineEmits<{ (e: 'search'): void; (e: 'reset'): void }>()
</script>
