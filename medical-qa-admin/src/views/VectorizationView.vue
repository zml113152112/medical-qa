<template>
  <div class="mqa-page">
    <PageHeader title="向量化与 RAG 检索" description="第三阶段：Embedding 回填覆盖率、混合检索调试（词法 + pgvector 余弦）与白名单过滤核对">
      <template #actions>
        <el-button :icon="Refresh" @click="loadStatus">刷新状态</el-button>
        <el-button v-if="userStore.isAdmin" type="primary" :icon="MagicStick" :loading="backfilling" @click="doBackfill">
          增量回填
        </el-button>
        <el-button v-if="userStore.isAdmin" type="warning" :icon="RefreshRight" :loading="backfilling" @click="doReindex">
          全量重建
        </el-button>
      </template>
    </PageHeader>

    <div v-loading="statusLoading" class="mqa-stat-grid">
      <StatCard tone="primary" label="启用切片总数" :value="status.total" />
      <StatCard tone="success" label="已向量化 INDEXED" :value="status.indexed" />
      <StatCard tone="warning" label="待向量化" :value="status.pending" />
      <StatCard tone="danger" label="失败 FAILED" :value="status.failed" />
      <StatCard label="RAG 白名单切片" :value="status.eligible" />
    </div>

    <el-row :gutter="16" style="margin-top: 16px">
      <el-col :xs="24" :md="10">
        <div class="mqa-card mqa-table-card">
          <h3 class="mqa-section-title">回填配置与进度</h3>
          <div class="progress-item">
            <span>向量化覆盖率（{{ status.indexed }} / {{ status.total }}）</span>
            <el-progress :percentage="Number(status.coverage) || 0" :stroke-width="16" />
          </div>
          <el-descriptions :column="1" size="small" border>
            <el-descriptions-item label="Embedding 供应商">{{ status.provider || '-' }}</el-descriptions-item>
            <el-descriptions-item label="向量维度 / 库列类型">
              {{ status.dimension || '-' }} / {{ status.dbVectorType || '-' }}
              <el-tag v-if="status.dbVectorType && status.dbVectorType !== 'vector(' + status.dimension + ')'"
                      type="danger" size="small" effect="plain" style="margin-left: 6px">维度不一致，请先执行迁移</el-tag>
            </el-descriptions-item>
            <el-descriptions-item label="检索实现">{{ status.retriever === 'pgvector' ? 'pgvector 混合检索' : status.retriever || '-' }}</el-descriptions-item>
            <el-descriptions-item label="任务状态">
              <el-tag :type="status.running ? 'warning' : 'success'" size="small">
                {{ status.running ? '回填执行中' : '空闲' }}
              </el-tag>
            </el-descriptions-item>
          </el-descriptions>
          <div v-if="status.lastResult" style="margin-top: 14px">
            <h3 class="mqa-section-title">最近一次回填</h3>
            <el-descriptions :column="2" size="small" border>
              <el-descriptions-item label="扫描">{{ status.lastResult.scanned }}</el-descriptions-item>
              <el-descriptions-item label="成功">{{ status.lastResult.indexed }}</el-descriptions-item>
              <el-descriptions-item label="失败">{{ status.lastResult.failed }}</el-descriptions-item>
              <el-descriptions-item label="跳过（重试超限）">{{ status.lastResult.skipped }}</el-descriptions-item>
              <el-descriptions-item label="耗时">{{ status.lastResult.durationMs }} ms</el-descriptions-item>
              <el-descriptions-item label="模式">{{ status.lastResult.force ? '全量重建' : '增量' }}</el-descriptions-item>
            </el-descriptions>
          </div>
          <div class="mqa-hint" style="margin-top: 14px">
            回填扫描启用切片中 <span class="mqa-mono">embedding_status != 'INDEXED'</span> 或向量为空的行；
            编辑切片 / 重新切片 / 替换文件 / 版本回滚都会重置状态进入增量队列。切换 Embedding 模型后请用「全量重建」。
          </div>
        </div>
      </el-col>

      <el-col :xs="24" :md="14">
        <div class="mqa-card mqa-table-card">
          <h3 class="mqa-section-title">混合检索调试（/knowledge/rag/search）</h3>
          <el-form inline @submit.prevent>
            <el-input v-model="question" placeholder="输入问题，如：什么是高血压" clearable style="width: 300px"
                      @keyup.enter="doSearch" />
            <el-input-number v-model="topK" :min="1" :max="20" style="width: 110px" />
            <el-button type="primary" :icon="Search" :loading="searching" @click="doSearch">检索</el-button>
          </el-form>
          <div class="mqa-hint" style="margin: 4px 0 12px">
            词法分（pg_trgm / ILIKE）、向量分（1 - 余弦距离）与融合分 = {{ '0.45 × 词法 + 0.55 × 向量' }}；
            候选全部来自白名单视图，低于 min-score 的碎片会被丢弃。
          </div>
          <el-table :data="hits" border stripe size="small" v-loading="searching"
                    empty-text="暂无命中：请确认已有已发布文档并完成向量化回填">
            <el-table-column prop="chunkTitle" label="切片标题" min-width="160" show-overflow-tooltip />
            <el-table-column prop="documentTitle" label="资料" min-width="160" show-overflow-tooltip />
            <el-table-column prop="contentPreview" label="内容摘要" min-width="220" show-overflow-tooltip />
            <el-table-column label="词法分" width="100" align="center">
              <template #default="{ row }"><el-tag size="small" effect="plain">{{ row.lexicalScore }}</el-tag></template>
            </el-table-column>
            <el-table-column label="向量分" width="100" align="center">
              <template #default="{ row }"><el-tag size="small" type="success" effect="plain">{{ row.vectorScore }}</el-tag></template>
            </el-table-column>
            <el-table-column label="融合分" width="100" align="center">
              <template #default="{ row }"><b>{{ row.score }}</b></template>
            </el-table-column>
            <el-table-column prop="sourcePage" label="页码" width="80" align="center" />
            <el-table-column prop="publisher" label="发布机构" width="140" show-overflow-tooltip />
          </el-table>
        </div>
      </el-col>
    </el-row>
  </div>
</template>

<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Refresh, RefreshRight, MagicStick, Search } from '@element-plus/icons-vue'
import PageHeader from '@/components/PageHeader.vue'
import StatCard from '@/components/StatCard.vue'
import { vectorizationApi, type VectorSearchHit } from '@/api/vectorization'
import { useUserStore } from '@/stores/user'

const userStore = useUserStore()
const statusLoading = ref(false)
const backfilling = ref(false)
const searching = ref(false)
const status = reactive<Record<string, any>>({ total: 0, indexed: 0, pending: 0, failed: 0, eligible: 0, coverage: 0, lastResult: null })
const question = ref('什么是高血压')
const topK = ref(5)
const hits = ref<VectorSearchHit[]>([])

async function loadStatus() {
  statusLoading.value = true
  try { Object.assign(status, await vectorizationApi.status()) }
  finally { statusLoading.value = false }
}
async function doBackfill() {
  backfilling.value = true
  try {
    const res = await vectorizationApi.backfill({ force: false, limit: 100 })
    ElMessage.success(`回填完成：扫描 ${res.scanned}，成功 ${res.indexed}，失败 ${res.failed}`)
    await loadStatus()
  } finally { backfilling.value = false }
}
async function doReindex() {
  try {
    await ElMessageBox.confirm('全量重建会对所有启用切片重新生成向量，切换 Embedding 模型后必须执行。确认继续？',
      '全量重建', { type: 'warning' })
  } catch { return }
  backfilling.value = true
  try {
    const res = await vectorizationApi.reindex({ limit: 1000 })
    ElMessage.success(`重建完成：扫描 ${res.scanned}，成功 ${res.indexed}，失败 ${res.failed}`)
    await loadStatus()
  } finally { backfilling.value = false }
}
async function doSearch() {
  if (!question.value.trim()) { ElMessage.warning('请输入检索问题'); return }
  searching.value = true
  try { hits.value = await vectorizationApi.search(question.value.trim(), topK.value) }
  finally { searching.value = false }
}
onMounted(() => { loadStatus(); doSearch() })
</script>

<style scoped>
.progress-item { font-size: 13px; color: #5a6b7b; margin-bottom: 16px; }
.progress-item span { display: block; margin-bottom: 6px; }
</style>
