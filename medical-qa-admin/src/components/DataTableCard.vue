<template>
  <div class="mqa-card mqa-table-card" v-loading="loading">
    <div v-if="$slots.toolbar || $slots['toolbar-extra']" class="mqa-toolbar">
      <div class="mqa-toolbar-left">
        <slot name="toolbar" />
      </div>
      <slot name="toolbar-extra" />
    </div>
    <el-table :data="data" border stripe size="small" :empty-text="emptyText" v-bind="$attrs">
      <slot />
    </el-table>
    <div v-if="showPager" class="mqa-pager">
      <el-pagination
        v-model:current-page="pageNum"
        v-model:page-size="pageSize"
        :total="total"
        :page-sizes="pageSizes"
        :layout="layout"
        @size-change="onSizeChange"
        @current-change="emitChange"
      />
    </div>
    <slot name="footer" />
  </div>
</template>

<script setup lang="ts">
/**
 * 表格列表卡片（共用体）：
 * 统一卡片外框 + v-loading + 工具栏插槽 + 带边框斑马纹表格 + 分页；
 * 页面通过 props 传入 data/total/pageSizes/layout/showPager 等配置，表格列通过默认插槽传入，
 * 分页变化统一 emit('change')，由页面绑定 load。
 */
defineOptions({ inheritAttrs: false })

const pageNum = defineModel<number>('pageNum', { default: 1 })
const pageSize = defineModel<number>('pageSize', { default: 20 })

withDefaults(
  defineProps<{
    data: any[]
    total?: number
    loading?: boolean
    emptyText?: string
    pageSizes?: number[]
    layout?: string
    showPager?: boolean
  }>(),
  {
    total: 0,
    loading: false,
    emptyText: '暂无数据',
    pageSizes: () => [10, 20, 50],
    layout: 'total, sizes, prev, pager, next',
    showPager: true
  }
)

const emit = defineEmits<{ (e: 'change'): void }>()

function emitChange(): void {
  emit('change')
}

function onSizeChange(): void {
  // 切换每页条数后回到第一页，再交给页面加载
  pageNum.value = 1
  emit('change')
}
</script>
