<template>
  <div class="mqa-page">
    <PageHeader title="操作日志" description="平台所有增删改、审核、发布、下线、回滚操作全部进入 ES 独立索引 medical_audit_event-*，detail 已脱敏；PG 历史仅作只读归档">
      <template #actions><el-button :icon="Refresh" @click="load">刷新</el-button></template>
    </PageHeader>

    <div class="mqa-toolbar">
      <el-radio-group v-model="source" @change="search">
        <el-radio-button value="es">ES 操作日志（新）</el-radio-button>
        <el-radio-button value="pg">PG 历史归档（只读）</el-radio-button>
      </el-radio-group>
      <el-select v-if="source === 'es'" v-model="days" style="width: 130px" @change="search">
        <el-option :value="7" label="近 7 天" />
        <el-option :value="30" label="近 30 天" />
        <el-option :value="90" label="近 90 天" />
        <el-option :value="0" label="全部时间" />
      </el-select>
    </div>

    <SearchForm :model="query" label-width="80px" @search="search" @reset="reset">
      <el-form-item v-if="source === 'es'" label="关键词">
        <el-input v-model="query.keyword" clearable placeholder="详情/操作人/操作类型" style="width: 200px" />
      </el-form-item>
      <el-form-item label="操作人"><el-input v-model="query.operator" clearable placeholder="用户名" style="width: 160px" /></el-form-item>
      <el-form-item label="操作类型">
        <el-input v-model="query.operation" clearable placeholder="如 DOCUMENT_PUBLISH" style="width: 200px" />
      </el-form-item>
      <el-form-item v-if="source === 'pg'" label="目标类型">
        <el-input v-model="query.targetType" clearable placeholder="如 DOCUMENT" style="width: 150px" />
      </el-form-item>
      <el-form-item v-if="source === 'pg'" label="时间范围">
        <el-date-picker v-model="dateRange" type="datetimerange" value-format="YYYY-MM-DD HH:mm:ss"
                        start-placeholder="开始" end-placeholder="结束" style="width: 360px" />
      </el-form-item>
    </SearchForm>

    <DataTableCard :data="rows" :loading="loading" :total="total"
                   v-model:page-num="query.pageNum" v-model:page-size="query.pageSize"
                   :page-sizes="[10, 20, 50, 100]" layout="total, sizes, prev, pager, next"
                   :empty-text="source === 'es' ? '暂无 ES 操作日志' : '暂无历史归档'" @change="load">
      <template #toolbar><span class="mqa-muted">共 {{ total }} 条{{ source === 'es' ? ' ES ' : '历史' }}审计记录</span></template>
      <el-table-column prop="createTime" label="操作时间" width="175" />
      <el-table-column prop="operator" label="操作人" width="120" />
      <el-table-column prop="operation" label="操作类型" width="200" show-overflow-tooltip />
      <el-table-column prop="targetType" label="目标类型" width="130" />
      <el-table-column prop="targetId" label="目标 ID" width="210" />
      <el-table-column prop="ip" label="IP" width="130" />
      <el-table-column label="详情" min-width="220">
        <template #default="{ row }">
          <el-link type="primary" :underline="false" @click="showDetail(row)">{{ truncate(row.detail, 60) }}</el-link>
        </template>
      </el-table-column>
    </DataTableCard>

    <el-dialog v-model="detailVisible" title="审计详情（已脱敏）" width="640px">
      <pre class="mqa-hint mqa-pre mqa-mono">{{ currentDetail }}</pre>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { ref } from 'vue'
import { Refresh } from '@element-plus/icons-vue'
import PageHeader from '@/components/PageHeader.vue'
import SearchForm from '@/components/SearchForm.vue'
import DataTableCard from '@/components/DataTableCard.vue'
import { dashboardApi } from '@/api/dashboard'
import { eventAnalyticsApi } from '@/api/eventAnalytics'
import { usePagedList } from '@/composables/usePagedList'
import { truncate } from '@/utils/format'
import type { AuditLogVO } from '@/types/models'

const source = ref<'es' | 'pg'>('es')
const days = ref(30)
const dateRange = ref<string[]>([])

const { loading, rows, total, query, load, search, reset: baseReset } = usePagedList<AuditLogVO, {
  pageNum: number
  pageSize: number
  operator: string
  operation: string
  targetType: string
  keyword: string
}>({
  fetcher: (params) => source.value === 'es'
    ? eventAnalyticsApi.auditPage({
        pageNum: params.pageNum,
        pageSize: params.pageSize,
        operator: params.operator || undefined,
        operation: params.operation || undefined,
        keyword: params.keyword || undefined,
        days: days.value
      })
    : dashboardApi.auditLog({
        ...params,
        startTime: dateRange.value?.[0] || '',
        endTime: dateRange.value?.[1] || ''
      }),
  initialQuery: { pageNum: 1, pageSize: 20, operator: '', operation: '', targetType: '', keyword: '' },
  buildParams: (q) => q,
  onReset: () => { dateRange.value = [] }
})

function reset() {
  baseReset()
}

const detailVisible = ref(false)
const currentDetail = ref('')

function showDetail(row: AuditLogVO) {
  currentDetail.value = String(row.detail ?? '-')
  detailVisible.value = true
}
</script>
