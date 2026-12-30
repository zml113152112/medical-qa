<template>
  <div class="mqa-page">
    <PageHeader title="切片管理" description="按章节切分的 500~800 Token 知识块，控制启用状态与向量化前的内容质量">
      <template #actions>
        <el-button :icon="Refresh" @click="load">刷新</el-button>
        <el-button v-if="userStore.isAdmin" type="primary" :icon="RefreshRight" :disabled="!documentId" @click="rebuildVisible = true">
          重新切片
        </el-button>
      </template>
    </PageHeader>

    <SearchForm :model="query" label-width="90px" :show-reset="false" @search="search">
      <el-form-item label="所属文档">
        <el-select v-model="documentId" filterable clearable placeholder="选择文档" style="width: 320px" @change="onDocChange">
          <el-option v-for="d in documents" :key="d.id" :label="`${d.title}（${d.version}）`" :value="d.id" />
        </el-select>
      </el-form-item>
      <el-form-item label="启用状态">
        <el-select v-model="query.status" clearable placeholder="全部" style="width: 140px" @change="search">
          <el-option v-for="o in ENABLE_OPTIONS" :key="o.value" :label="o.label" :value="o.value" />
        </el-select>
      </el-form-item>
    </SearchForm>

    <DataTableCard :data="rows" :loading="loading" :total="total"
                   v-model:page-num="query.pageNum" v-model:page-size="query.pageSize"
                   :page-sizes="[10, 20, 50, 100]" layout="total, sizes, prev, pager, next, jumper"
                   empty-text="请选择文档或该文档暂无切片" @change="load">
      <template #toolbar>
        <span v-if="currentDoc" class="mqa-muted">
          当前文档：{{ currentDoc.title }} · 共 {{ total }} 个切片 · 文档切片数 {{ currentDoc.chunkCount ?? 0 }}
        </span>
        <span v-else class="mqa-muted">请先选择一个文档</span>
      </template>
      <template #toolbar-extra>
        <el-button v-if="documentId" link type="primary" size="small" @click="router.push(`/document/${documentId}`)">
          查看文档详情
        </el-button>
      </template>
      <el-table-column type="expand">
        <template #default="{ row }">
          <div style="padding: 12px 20px">
            <h4 class="mqa-section-title">切片正文</h4>
            <div class="mqa-hint mqa-pre">{{ row.content || row.contentPreview }}</div>
            <h4 class="mqa-section-title" style="margin-top: 16px">上下文元数据 context_meta</h4>
            <pre class="mqa-hint mqa-mono">{{ formatJson(row.contextMeta) }}</pre>
            <div class="mqa-muted" style="margin-top: 8px">
              内容指纹：{{ row.contentHash || '-' }} · 来源页码：{{ row.sourcePage || '-' }} · 重叠 Token：{{ row.overlapTokenCount ?? 0 }}
            </div>
          </div>
        </template>
      </el-table-column>
      <el-table-column prop="chunkIndex" label="#" width="60" />
      <el-table-column prop="title" label="切片标题" min-width="170" show-overflow-tooltip />
      <el-table-column prop="contentPreview" label="内容摘要" min-width="260" show-overflow-tooltip />
      <el-table-column prop="tokenCount" label="Token" width="80" align="center" />
      <el-table-column prop="sectionPath" label="章节路径" min-width="150" show-overflow-tooltip />
      <el-table-column prop="sourcePage" label="页码" width="80" align="center" />
      <el-table-column label="启用" width="90" align="center">
        <template #default="{ row }"><StatusTag group="enable" :value="row.status" /></template>
      </el-table-column>
      <el-table-column label="向量化" width="110" align="center">
        <template #default="{ row }"><StatusTag group="embedding" :value="row.embeddingStatus" /></template>
      </el-table-column>
      <el-table-column label="操作" width="150" fixed="right">
        <template #default="{ row }">
          <el-button v-if="userStore.isAdmin" link type="primary" size="small" @click="openEdit(row)">编辑</el-button>
          <el-button v-if="userStore.isAdmin" link :type="row.status === 'ENABLED' ? 'warning' : 'success'" size="small"
                     @click="toggleStatus(row)">
            {{ row.status === 'ENABLED' ? '停用' : '启用' }}
          </el-button>
        </template>
      </el-table-column>
    </DataTableCard>

    <!-- 编辑切片 -->
    <FormDialog v-model="editVisible" title="编辑切片" width="720px" :loading="submitting" @confirm="submitEdit">
      <el-form label-width="100px">
        <el-form-item label="切片标题"><el-input v-model="editForm.title" /></el-form-item>
        <el-form-item label="切片正文"><el-input v-model="editForm.content" type="textarea" :rows="8" /></el-form-item>
        <el-form-item label="来源页码"><el-input v-model="editForm.sourcePage" placeholder="如：P12 / 第 3 章" /></el-form-item>
        <el-form-item label="上下文元数据">
          <el-input v-model="contextMetaText" type="textarea" :rows="6"
                    placeholder='JSON 对象，如 {"scope":"成人高血压","contraindication":"","evidenceLevel":"A","keywords":["血压"]}' />
        </el-form-item>
      </el-form>
      <template #hint>编辑后 content_hash 重算、embedding_status 重置为 NOT_INDEXED；已发布文档的切片需先下线才能编辑（3007）。</template>
    </FormDialog>

    <!-- 重新切片 -->
    <FormDialog v-model="rebuildVisible" title="重新切片" width="480px" :loading="submitting"
                confirm-text="确认重建" @confirm="submitRebuild">
      <el-form label-width="130px">
        <el-form-item label="最小 Token"><el-input-number v-model="rebuildForm.minTokens" :min="500" :max="800" /></el-form-item>
        <el-form-item label="最大 Token"><el-input-number v-model="rebuildForm.maxTokens" :min="500" :max="800" /></el-form-item>
        <el-form-item label="重叠 Token"><el-input-number v-model="rebuildForm.overlapTokens" :min="80" :max="120" /></el-form-item>
        <el-form-item label="按章节切分"><el-switch v-model="rebuildForm.splitBySection" /></el-form-item>
      </el-form>
      <template #hint>章节边界优先于长度、不跨医学主题合并；重建会删除旧切片并重置向量化状态（第三阶段需重跑向量化）。已发布文档禁止重建（3007）。</template>
    </FormDialog>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { Refresh, RefreshRight } from '@element-plus/icons-vue'
import PageHeader from '@/components/PageHeader.vue'
import SearchForm from '@/components/SearchForm.vue'
import DataTableCard from '@/components/DataTableCard.vue'
import FormDialog from '@/components/FormDialog.vue'
import StatusTag from '@/components/StatusTag.vue'
import { documentApi } from '@/api/document'
import { chunkApi } from '@/api/chunk'
import { useUserStore } from '@/stores/user'
import { ENABLE_OPTIONS } from '@/utils/constants'
import { formatJson } from '@/utils/format'
import type { ChunkVO, DocumentVO } from '@/types/models'

const route = useRoute()
const router = useRouter()
const userStore = useUserStore()
const loading = ref(false)
const submitting = ref(false)
const documents = ref<DocumentVO[]>([])
const documentId = ref(route.query.documentId ? String(route.query.documentId) : '')
const rows = ref<ChunkVO[]>([])
const total = ref(0)
const query = reactive({ pageNum: 1, pageSize: 20, status: '' })
const currentDoc = computed(() => documents.value.find((d) => String(d.id) === documentId.value))

const editVisible = ref(false)
const rebuildVisible = ref(false)
const editForm = reactive<Record<string, any>>({ id: '', title: '', content: '', sourcePage: '', contextMeta: {} })
const contextMetaText = ref('')
const rebuildForm = reactive({ minTokens: 500, maxTokens: 800, overlapTokens: 100, splitBySection: true })

async function loadDocs() {
  const data = await documentApi.page({ pageNum: 1, pageSize: 100 })
  documents.value = data.records || []
  if (!documentId.value && documents.value.length) documentId.value = String(documents.value[0].id)
}
async function load() {
  if (!documentId.value) { rows.value = []; total.value = 0; return }
  loading.value = true
  try {
    const data = await chunkApi.page(documentId.value, query)
    rows.value = data.records || []
    total.value = Number(data.total || 0)
  } finally { loading.value = false }
}
function search() { query.pageNum = 1; load() }
function onDocChange() { search() }

function openEdit(row: ChunkVO) {
  Object.assign(editForm, {
    id: row.id, title: row.title || '', content: row.content || row.contentPreview || '',
    sourcePage: row.sourcePage || '', contextMeta: row.contextMeta || {}
  })
  contextMetaText.value = JSON.stringify(row.contextMeta || {}, null, 2)
  editVisible.value = true
}
async function submitEdit() {
  let meta: Record<string, any> = {}
  if (contextMetaText.value.trim()) {
    try { meta = JSON.parse(contextMetaText.value) } catch { ElMessage.error('上下文元数据不是合法 JSON'); return }
  }
  submitting.value = true
  try {
    await chunkApi.update(editForm.id, { ...editForm, contextMeta: meta })
    ElMessage.success('切片已更新，向量化状态已重置')
    editVisible.value = false
    load()
  } finally { submitting.value = false }
}
async function toggleStatus(row: ChunkVO) {
  await chunkApi.changeStatus(row.id, row.status === 'ENABLED' ? 'DISABLED' : 'ENABLED')
  ElMessage.success('状态已更新')
  load()
}
async function submitRebuild() {
  if (rebuildForm.maxTokens < rebuildForm.minTokens) { ElMessage.warning('最大 Token 不能小于最小 Token'); return }
  submitting.value = true
  try {
    const res = await chunkApi.rebuild(documentId.value, rebuildForm)
    ElMessage.success(`重建完成，生成 ${res.chunkCount ?? 0} 个切片`)
    rebuildVisible.value = false
    load()
  } finally { submitting.value = false }
}

onMounted(async () => {
  await loadDocs()
  load()
})
</script>
