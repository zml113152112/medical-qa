<template>
  <div class="mqa-page">
    <PageHeader title="解析任务" description="需求第 8 章异步流程：类型检查 → 解析 → 清洗 → 结构化提取 → 知识切片，失败可重试（最多 maxRetry 次）">
      <template #actions>
        <el-switch v-model="autoRefresh" active-text="自动刷新" style="margin-right: 12px" @change="toggleAuto" />
        <el-button :icon="Refresh" @click="load">刷新</el-button>
      </template>
    </PageHeader>

    <SearchForm :model="query" label-width="80px" @search="search" @reset="reset">
      <el-form-item label="文档 ID">
        <el-input v-model="query.documentId" placeholder="雪花 ID" clearable style="width: 240px" />
      </el-form-item>
      <el-form-item label="任务状态">
        <el-select v-model="query.status" clearable placeholder="全部" style="width: 150px">
          <el-option v-for="(v, k) in TASK_STATUS" :key="k" :label="v.label" :value="k" />
        </el-select>
      </el-form-item>
    </SearchForm>

    <DataTableCard :data="rows" :loading="loading" :total="total"
                   v-model:page-num="query.pageNum" v-model:page-size="query.pageSize"
                   empty-text="暂无解析任务" @change="load">
      <template #toolbar><span class="mqa-muted">共 {{ total }} 个解析任务</span></template>
      <el-table-column prop="id" label="任务 ID" width="210" />
      <el-table-column prop="documentId" label="文档 ID" width="210" />
      <el-table-column label="状态" width="100" align="center">
        <template #default="{ row }"><StatusTag group="task" :value="row.status" /></template>
      </el-table-column>
      <el-table-column label="阶段" width="140">
        <template #default="{ row }">{{ PARSE_STAGE_TEXT[row.stage] || row.stage || '-' }}</template>
      </el-table-column>
      <el-table-column label="进度" width="150">
        <template #default="{ row }"><el-progress :percentage="row.progress || 0" :stroke-width="10"
          :status="row.status === 'FAILED' ? 'exception' : row.status === 'PARSED' ? 'success' : undefined" /></template>
      </el-table-column>
      <el-table-column label="重试" width="80" align="center">
        <template #default="{ row }">{{ row.retryCount ?? 0 }} / {{ row.maxRetry ?? 3 }}</template>
      </el-table-column>
      <el-table-column label="切片 / Token" width="120" align="center">
        <template #default="{ row }">{{ row.chunkCount ?? 0 }} / {{ row.tokenTotal ?? 0 }}</template>
      </el-table-column>
      <el-table-column prop="errorMessage" label="失败原因" min-width="180" show-overflow-tooltip />
      <el-table-column prop="startTime" label="开始时间" width="160" />
      <el-table-column prop="finishTime" label="结束时间" width="160" />
      <el-table-column label="操作" width="140" fixed="right">
        <template #default="{ row }">
          <el-button v-if="userStore.isAdmin && row.status === 'FAILED'" link type="primary" size="small" @click="retry(row)">重试</el-button>
          <el-button link type="primary" size="small" @click="router.push(`/document/${row.documentId}`)">文档</el-button>
        </template>
      </el-table-column>
    </DataTableCard>
  </div>
</template>

<script setup lang="ts">
import { onBeforeUnmount, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { Refresh } from '@element-plus/icons-vue'
import PageHeader from '@/components/PageHeader.vue'
import SearchForm from '@/components/SearchForm.vue'
import DataTableCard from '@/components/DataTableCard.vue'
import StatusTag from '@/components/StatusTag.vue'
import { parseTaskApi } from '@/api/parseTask'
import { useUserStore } from '@/stores/user'
import { usePagedList } from '@/composables/usePagedList'
import { TASK_STATUS, PARSE_STAGE_TEXT } from '@/utils/constants'
import type { ParseTaskVO } from '@/types/models'

const router = useRouter()
const userStore = useUserStore()

const { loading, rows, total, query, load, search, reset } = usePagedList<ParseTaskVO, {
  pageNum: number
  pageSize: number
  documentId: string
  status: string
}>({
  fetcher: (params) => parseTaskApi.list(params),
  initialQuery: { pageNum: 1, pageSize: 20, documentId: '', status: '' }
})

const autoRefresh = ref(false)
let timer: ReturnType<typeof setInterval> | null = null

function toggleAuto(val: boolean) {
  if (timer) clearInterval(timer)
  timer = val ? setInterval(load, 5000) : null
}
async function retry(row: ParseTaskVO) {
  await parseTaskApi.retry(row.id)
  ElMessage.success('任务已重新提交')
  load()
}
onBeforeUnmount(() => { if (timer) clearInterval(timer) })
</script>
