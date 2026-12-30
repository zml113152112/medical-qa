<template>
  <div class="mqa-page">
    <PageHeader title="首页看板" description="知识库整体规模、审核与解析进度一览（数据来自 /knowledge/dashboard/overview）">
      <template #actions>
        <el-button :icon="Refresh" @click="load">刷新</el-button>
        <el-button v-if="userStore.isAdmin" type="primary" :icon="Upload" @click="router.push('/document/upload')">
          上传文档
        </el-button>
      </template>
    </PageHeader>

    <div v-loading="loading" class="mqa-stat-grid">
      <StatCard tone="primary" label="文档总数" :value="data.documentTotal" />
      <StatCard tone="success" label="已发布" :value="data.publishedTotal" />
      <StatCard tone="warning" label="待审核" :value="data.pendingReviewTotal" />
      <StatCard label="解析中" :value="data.parsingTotal" />
      <StatCard tone="danger" label="解析失败" :value="data.parseFailedTotal" />
      <StatCard label="知识切片" :value="data.chunkTotal" />
      <StatCard tone="warning" label="30 天内到期" :value="data.expiringSoonTotal" />
      <StatCard label="分类 / 标签" :value="`${data.categoryTotal} / ${data.tagTotal}`" />
    </div>

    <el-row :gutter="16" style="margin-top: 16px">
      <el-col :xs="24" :md="10">
        <div class="mqa-card mqa-table-card">
          <h3 class="mqa-section-title">发布进度</h3>
          <div class="progress-item">
            <span>已发布 / 文档总数</span>
            <el-progress :percentage="percent(data.publishedTotal, data.documentTotal)" :stroke-width="14" />
          </div>
          <div class="progress-item">
            <span>已审核 / 文档总数</span>
            <el-progress :percentage="percent(data.documentTotal - data.pendingReviewTotal, data.documentTotal)"
                         status="success" :stroke-width="14" />
          </div>
          <div class="progress-item">
            <span>解析成功 / 文档总数</span>
            <el-progress :percentage="percent(data.documentTotal - data.parseFailedTotal, data.documentTotal)"
                         status="warning" :stroke-width="14" />
          </div>
          <el-divider />
          <div class="mqa-flex" style="flex-wrap: wrap">
            <el-button :icon="Stamp" @click="router.push('/review')">审核中心</el-button>
            <el-button :icon="Operation" @click="router.push('/parse-task')">解析任务</el-button>
            <el-button :icon="View" @click="router.push('/public-preview')">C 端预览</el-button>
          </div>
        </div>
      </el-col>
      <el-col :xs="24" :md="14">
        <div class="mqa-card mqa-table-card">
          <h3 class="mqa-section-title">最近 10 条文档</h3>
          <el-table :data="data.recentDocuments || []" size="small" empty-text="暂无文档">
            <el-table-column prop="title" label="文档标题" min-width="200" show-overflow-tooltip />
            <el-table-column label="状态" width="100">
              <template #default="{ row }"><StatusTag group="doc" :value="row.status" /></template>
            </el-table-column>
            <el-table-column prop="createTime" label="创建时间" width="170" />
            <el-table-column label="操作" width="70" fixed="right">
              <template #default="{ row }">
                <el-button link type="primary" size="small" @click="router.push(`/document/${row.id}`)">查看</el-button>
              </template>
            </el-table-column>
          </el-table>
        </div>
      </el-col>
    </el-row>
  </div>
</template>

<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { Refresh, Upload, Stamp, Operation, View } from '@element-plus/icons-vue'
import PageHeader from '@/components/PageHeader.vue'
import StatCard from '@/components/StatCard.vue'
import StatusTag from '@/components/StatusTag.vue'
import { dashboardApi } from '@/api/dashboard'
import { useUserStore } from '@/stores/user'
import { percent } from '@/utils/format'

const router = useRouter()
const userStore = useUserStore()
const loading = ref(false)
const data = reactive<Record<string, any>>({
  documentTotal: 0, publishedTotal: 0, pendingReviewTotal: 0, parsingTotal: 0,
  parseFailedTotal: 0, chunkTotal: 0, expiringSoonTotal: 0, categoryTotal: 0,
  tagTotal: 0, recentDocuments: []
})

async function load() {
  loading.value = true
  try {
    Object.assign(data, await dashboardApi.overview())
  } finally {
    loading.value = false
  }
}
onMounted(load)
</script>

<style scoped>
.progress-item { margin-bottom: 18px; font-size: 13px; color: #5a6b7b; }
.progress-item span { display: block; margin-bottom: 6px; }
</style>
