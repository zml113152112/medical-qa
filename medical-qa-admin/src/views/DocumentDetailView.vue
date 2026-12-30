<template>
  <div class="mqa-page" v-loading="loading">
    <PageHeader :title="detail.title || '文档详情'" :description="`文档 ID：${id}`">
      <template #actions>
        <el-button :icon="Back" @click="router.push('/document')">返回列表</el-button>
        <el-button v-if="userStore.isAdmin && detail.status !== 'PUBLISHED'" :icon="UploadFilled" @click="replaceVisible = true">
          替换文件
        </el-button>
        <el-button v-if="userStore.isAdmin && detail.reviewStatus === 'APPROVED' && detail.status !== 'PUBLISHED'"
                   type="success" :icon="Promotion" @click="publish">发布</el-button>
        <el-button v-if="userStore.isAdmin && detail.status === 'PUBLISHED'"
                   type="warning" :icon="Bottom" @click="offline">下线</el-button>
        <el-button v-if="userStore.isAdmin" type="danger" plain :icon="Delete" @click="removeDoc">删除</el-button>
      </template>
    </PageHeader>

    <div class="mqa-card mqa-table-card" style="margin-bottom: 16px">
      <div class="mqa-flex" style="flex-wrap: wrap">
        <StatusTag group="parse" :value="detail.parseStatus" />
        <StatusTag group="review" :value="detail.reviewStatus" />
        <StatusTag group="doc" :value="detail.status" />
        <el-tag size="small" effect="plain">版本 {{ detail.version }}</el-tag>
        <el-tag size="small" effect="plain">{{ detail.chunkCount ?? 0 }} 个切片</el-tag>
        <el-tag size="small" effect="plain">{{ formatFileSize(detail.fileSize) }}</el-tag>
        <span class="mqa-grow" />
        <span class="mqa-muted">创建：{{ detail.createTime }} · {{ detail.createdBy }}</span>
      </div>
    </div>

    <div class="mqa-card mqa-table-card">
      <el-tabs v-model="tab">
        <el-tab-pane label="概览" name="overview">
          <el-descriptions :column="2" border size="small">
            <el-descriptions-item label="文档标题">{{ detail.title }}</el-descriptions-item>
            <el-descriptions-item label="所属分类">{{ detail.categoryName }}</el-descriptions-item>
            <el-descriptions-item label="文档来源">{{ detail.source || '-' }}</el-descriptions-item>
            <el-descriptions-item label="发布机构">{{ detail.publisher || '-' }}</el-descriptions-item>
            <el-descriptions-item label="来源地址">{{ detail.sourceUrl || '-' }}</el-descriptions-item>
            <el-descriptions-item label="原始文件">{{ detail.fileName || '-' }}（{{ detail.fileType || '-' }}）</el-descriptions-item>
            <el-descriptions-item label="发布日期">{{ detail.publishDate || '-' }}</el-descriptions-item>
            <el-descriptions-item label="生效 / 失效">{{ detail.effectiveDate || '-' }} ~ {{ detail.expireDate || '长期' }}</el-descriptions-item>
            <el-descriptions-item label="最近审核">{{ detail.reviewBy || '-' }} · {{ detail.reviewTime || '-' }}</el-descriptions-item>
            <el-descriptions-item label="更新时间">{{ detail.updateTime || '-' }}</el-descriptions-item>
          </el-descriptions>
          <h3 class="mqa-section-title" style="margin-top: 20px">标签</h3>
          <el-tag v-for="t in detail.tags || []" :key="t.id" size="small" effect="light" style="margin-right: 6px">{{ t.tagName }}</el-tag>
          <span v-if="!detail.tags?.length" class="mqa-muted">未设置标签</span>
          <h3 class="mqa-section-title" style="margin-top: 20px">正文预览（前 500 字）</h3>
          <div class="mqa-hint mqa-pre">{{ detail.contentPreview || '暂无解析正文' }}</div>
          <el-alert v-if="detail.parseError" type="error" :title="`解析错误：${detail.parseError}`" :closable="false" style="margin-top: 12px" />
        </el-tab-pane>

        <el-tab-pane label="编辑元数据" name="edit">
          <div class="mqa-hint" style="margin-bottom: 14px">
            修改即生成新版本（v1.0 → v1.1 …）并写版本快照与审计日志；审核状态重置为 PENDING。已发布文档必须先下线（3007）。
          </div>
          <el-form ref="editRef" :model="edit" label-width="110px" style="max-width: 760px">
            <el-form-item label="文档标题"><el-input v-model="edit.title" maxlength="512" /></el-form-item>
            <el-form-item label="所属分类">
              <el-select v-model="edit.categoryId" filterable style="width: 100%">
                <el-option v-for="c in categories" :key="c.id" :label="c.label" :value="c.id" />
              </el-select>
            </el-form-item>
            <el-form-item label="文档来源"><el-input v-model="edit.source" /></el-form-item>
            <el-form-item label="发布机构"><el-input v-model="edit.publisher" /></el-form-item>
            <el-form-item label="来源地址"><el-input v-model="edit.sourceUrl" /></el-form-item>
            <el-row :gutter="12">
              <el-col :span="8">
                <el-form-item label="发布日期" label-width="90px">
                  <el-date-picker v-model="edit.publishDate" type="date" value-format="YYYY-MM-DD" style="width: 100%" />
                </el-form-item>
              </el-col>
              <el-col :span="8">
                <el-form-item label="生效日期" label-width="90px">
                  <el-date-picker v-model="edit.effectiveDate" type="date" value-format="YYYY-MM-DD" style="width: 100%" />
                </el-form-item>
              </el-col>
              <el-col :span="8">
                <el-form-item label="失效日期" label-width="90px">
                  <el-date-picker v-model="edit.expireDate" type="date" value-format="YYYY-MM-DD" style="width: 100%" />
                </el-form-item>
              </el-col>
            </el-row>
            <el-form-item label="标签">
              <el-select v-model="edit.tagIds" multiple filterable remote reserve-keyword
                         :remote-method="searchTagOptions" :loading="tagLoading"
                         placeholder="输入标签名称前缀搜索（可多选）" style="width: 100%">
                <el-option v-for="t in tags" :key="t.id" :label="t.tagName" :value="t.id" />
              </el-select>
            </el-form-item>
            <el-form-item label="变更说明"><el-input v-model="edit.changeNote" type="textarea" :rows="2" maxlength="1024" show-word-limit /></el-form-item>
            <el-form-item>
              <el-button v-if="userStore.isAdmin" type="primary" :loading="submitting" @click="saveEdit">保存并生成新版本</el-button>
              <el-button v-if="userStore.isAdmin" @click="saveTagsOnly">仅覆盖标签</el-button>
            </el-form-item>
          </el-form>
        </el-tab-pane>

        <el-tab-pane label="版本与回滚" name="versions">
          <div class="mqa-toolbar">
            <span class="mqa-muted">共 {{ versions.length }} 个版本，回滚会生成新版本号而不覆盖历史</span>
            <el-button size="small" :icon="Refresh" @click="loadVersions">刷新</el-button>
          </div>
          <el-table :data="versions" size="small" border empty-text="暂无版本">
            <el-table-column prop="versionNo" label="版本" width="100" />
            <el-table-column prop="title" label="标题" min-width="180" show-overflow-tooltip />
            <el-table-column label="文件指纹" width="150">
              <template #default="{ row }"><span class="mqa-mono">{{ truncate(row.fileHash, 16) }}</span></template>
            </el-table-column>
            <el-table-column prop="chunkCount" label="切片数" width="80" align="center" />
            <el-table-column prop="changeNote" label="变更说明" min-width="160" show-overflow-tooltip />
            <el-table-column prop="createdBy" label="创建人" width="110" />
            <el-table-column prop="createTime" label="创建时间" width="160" />
            <el-table-column label="操作" width="130" fixed="right">
              <template #default="{ row }">
                <el-tag v-if="row.current" type="success" size="small">当前版本</el-tag>
                <el-button v-else-if="userStore.isAdmin" link type="primary" size="small" @click="rollback(row)">回滚到此版本</el-button>
              </template>
            </el-table-column>
          </el-table>
        </el-tab-pane>

        <el-tab-pane label="审核记录" name="reviews">
          <div class="mqa-toolbar">
            <span class="mqa-muted">解析完成且切片数 &gt; 0 才可提交审核</span>
            <el-button v-if="userStore.hasRole('ADMIN', 'REVIEWER') && detail.parseStatus === 'PARSED' && detail.reviewStatus === 'PENDING'"
                       type="primary" size="small" :icon="Stamp" @click="openReview">提交审核结论</el-button>
          </div>
          <el-table :data="reviews" size="small" border empty-text="暂无审核记录">
            <el-table-column prop="versionNo" label="版本" width="90" />
            <el-table-column label="结论" width="100">
              <template #default="{ row }">
                <el-tag :type="row.result === 'APPROVED' ? 'success' : 'danger'" size="small">
                  {{ row.result === 'APPROVED' ? '通过' : '驳回' }}
                </el-tag>
              </template>
            </el-table-column>
            <el-table-column prop="opinion" label="审核意见" min-width="220" show-overflow-tooltip />
            <el-table-column prop="reviewer" label="审核人" width="110" />
            <el-table-column prop="reviewTime" label="审核时间" width="170" />
          </el-table>
        </el-tab-pane>

        <el-tab-pane label="解析任务" name="tasks">
          <div class="mqa-toolbar">
            <span class="mqa-muted">对应需求第 8 章的异步解析流程</span>
            <el-button size="small" :icon="Refresh" @click="loadTasks">刷新</el-button>
          </div>
          <el-table :data="tasks" size="small" border empty-text="暂无解析任务">
            <el-table-column prop="id" label="任务 ID" width="200" />
            <el-table-column label="状态" width="100"><template #default="{ row }"><StatusTag group="task" :value="row.status" /></template></el-table-column>
            <el-table-column label="阶段" width="140"><template #default="{ row }">{{ PARSE_STAGE_TEXT[row.stage] || row.stage }}</template></el-table-column>
            <el-table-column label="进度" width="140"><template #default="{ row }"><el-progress :percentage="row.progress || 0" :stroke-width="10" /></template></el-table-column>
            <el-table-column label="重试" width="80"><template #default="{ row }">{{ row.retryCount }} / {{ row.maxRetry }}</template></el-table-column>
            <el-table-column prop="errorMessage" label="失败原因" min-width="160" show-overflow-tooltip />
            <el-table-column prop="createTime" label="创建时间" width="160" />
            <el-table-column label="操作" width="90" fixed="right">
              <template #default="{ row }">
                <el-button v-if="userStore.isAdmin && row.status === 'FAILED'" link type="primary" size="small" @click="retryTask(row)">重试</el-button>
              </template>
            </el-table-column>
          </el-table>
        </el-tab-pane>

        <el-tab-pane label="切片" name="chunks">
          <div class="mqa-toolbar">
            <span class="mqa-muted">切片正文、章节路径、适用范围/禁忌/证据等级与向量化状态</span>
            <div class="mqa-flex">
              <el-button v-if="userStore.isAdmin" size="small" :icon="RefreshRight" @click="openRebuild">重新切片</el-button>
              <el-button size="small" type="primary" :icon="Grid" @click="router.push({ path: '/chunk', query: { documentId: id } })">
                进入切片管理
              </el-button>
            </div>
          </div>
          <el-table :data="chunks" size="small" border empty-text="暂无切片">
            <el-table-column prop="chunkIndex" label="#" width="60" />
            <el-table-column prop="title" label="切片标题" min-width="160" show-overflow-tooltip />
            <el-table-column prop="contentPreview" label="内容摘要" min-width="260" show-overflow-tooltip />
            <el-table-column prop="tokenCount" label="Token" width="80" />
            <el-table-column prop="sectionPath" label="章节路径" min-width="140" show-overflow-tooltip />
            <el-table-column label="启用" width="90"><template #default="{ row }"><StatusTag group="chunk" :value="row.status" /></template></el-table-column>
            <el-table-column label="向量化" width="110"><template #default="{ row }"><StatusTag group="embedding" :value="row.embeddingStatus" /></template></el-table-column>
          </el-table>
        </el-tab-pane>
      </el-tabs>
    </div>

    <!-- 审核 -->
    <FormDialog v-model="reviewVisible" title="提交审核结论" width="500px" confirm-text="提交"
                :loading="submitting" @confirm="submitReview">
      <el-form label-width="90px">
        <el-form-item label="审核结论">
          <el-radio-group v-model="reviewForm.result">
            <el-radio value="APPROVED">通过</el-radio>
            <el-radio value="REJECTED">驳回</el-radio>
          </el-radio-group>
        </el-form-item>
        <el-form-item label="审核意见" :required="reviewForm.result === 'REJECTED'">
          <el-input v-model="reviewForm.opinion" type="textarea" :rows="3" maxlength="1024" show-word-limit
                    placeholder="驳回时必填，最长 1024 字符" />
        </el-form-item>
        <el-form-item label="针对版本"><span class="mqa-mono">{{ detail.version }}</span></el-form-item>
      </el-form>
    </FormDialog>

    <!-- 替换文件 -->
    <FormDialog v-model="replaceVisible" title="替换文件" width="520px" confirm-text="确认替换"
                :loading="submitting" @confirm="submitReplace">
      <div class="mqa-hint" style="margin-bottom: 12px">
        仅草稿 / 已下线状态可替换；生成新版本、重置审核状态并重新触发解析。
      </div>
      <el-upload :auto-upload="false" :limit="1" :on-change="onReplaceFileChange" drag :accept="acceptString">
        <el-icon class="el-icon--upload" :size="36"><UploadFilled /></el-icon>
        <div class="el-upload__text">拖拽或 <em>点击选择</em> 新文件</div>
      </el-upload>
      <el-input v-model="replaceNote" placeholder="变更说明（可选）" style="margin-top: 12px" />
    </FormDialog>

    <!-- 重新切片 -->
    <FormDialog v-model="rebuildVisible" title="重新切片" width="480px" confirm-text="确认重建"
                :loading="submitting" @confirm="submitRebuild">
      <el-form label-width="130px">
        <el-form-item label="最小 Token"><el-input-number v-model="rebuildForm.minTokens" :min="500" :max="800" /></el-form-item>
        <el-form-item label="最大 Token"><el-input-number v-model="rebuildForm.maxTokens" :min="500" :max="800" /></el-form-item>
        <el-form-item label="重叠 Token"><el-input-number v-model="rebuildForm.overlapTokens" :min="80" :max="120" /></el-form-item>
        <el-form-item label="按章节切分"><el-switch v-model="rebuildForm.splitBySection" /></el-form-item>
      </el-form>
      <template #hint>参数须满足 min/max ∈ [500,800] 且 max ≥ min、overlap ∈ [80,120]，否则返回 3009。重建会删除旧切片并重置向量化状态。</template>
    </FormDialog>
  </div>
</template>

<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox, type UploadFile } from 'element-plus'
import { Back, Refresh, RefreshRight, Delete, Promotion, Bottom, Stamp, Grid, UploadFilled } from '@element-plus/icons-vue'
import PageHeader from '@/components/PageHeader.vue'
import StatusTag from '@/components/StatusTag.vue'
import FormDialog from '@/components/FormDialog.vue'
import { documentApi } from '@/api/document'
import { chunkApi } from '@/api/chunk'
import { reviewApi } from '@/api/review'
import { categoryApi } from '@/api/category'
import { tagApi } from '@/api/tag'
import { parseTaskApi, pollParseTask } from '@/api/parseTask'
import { useUserStore } from '@/stores/user'
import { ALLOWED_FILE_TYPES, PARSE_STAGE_TEXT, flattenCategoryTree } from '@/utils/constants'
import { formatFileSize, truncate } from '@/utils/format'
import { confirmAction } from '@/utils/confirm'
import type { CategoryOption, ChunkVO, DocumentVO, ParseTaskVO, TagVO } from '@/types/models'

const route = useRoute()
const router = useRouter()
const userStore = useUserStore()
const id = String(route.params.id ?? '')
const tab = ref('overview')
const loading = ref(false)
const submitting = ref(false)
const detail = reactive<DocumentVO>({ id: '' })
const categories = ref<CategoryOption[]>([])
const tags = ref<TagVO[]>([])
const tagLoading = ref(false)
const versions = ref<Record<string, any>[]>([])
const reviews = ref<Record<string, any>[]>([])
const tasks = ref<ParseTaskVO[]>([])
const chunks = ref<ChunkVO[]>([])
const edit = reactive<Record<string, any>>({})
const acceptString = ALLOWED_FILE_TYPES.map((t) => `.${t}`).join(',')

const reviewVisible = ref(false)
const replaceVisible = ref(false)
const rebuildVisible = ref(false)

function onReplaceFileChange(f: UploadFile): void {
  replaceFileRaw.value = f.raw ?? null
}
const replaceFileRaw = ref<File | null>(null)
const replaceNote = ref('')
const reviewForm = reactive({ result: 'APPROVED', opinion: '' })
const rebuildForm = reactive({ minTokens: 500, maxTokens: 800, overlapTokens: 100, splitBySection: true })

async function loadDetail() {
  loading.value = true
  try {
    const d = await documentApi.detail(id)
    Object.assign(detail, d)
    Object.assign(edit, {
      title: d.title, categoryId: d.categoryId, source: d.source || '', publisher: d.publisher || '',
      sourceUrl: d.sourceUrl || '', publishDate: d.publishDate || '', effectiveDate: d.effectiveDate || '',
      expireDate: d.expireDate || '', tagIds: (d.tags || []).map((t) => t.id), changeNote: ''
    })
    versions.value = d.versions || []
    // 已选标签作为下拉初始选项（远程搜索时再合并检索结果）
    tags.value = d.tags || []
  } finally {
    loading.value = false
  }
}

/** 标签下拉远程搜索（最多 50 条）；已选标签保留在选项中避免只显示 ID */
async function searchTagOptions(keyword: string) {
  tagLoading.value = true
  try {
    const found = (await tagApi.options({ keyword: keyword || '', limit: 50 })) || []
    const selectedIds = new Set((edit.tagIds || []).map(String))
    const selected = (detail.tags || []).filter((t) => selectedIds.has(String(t.id)))
    const seen = new Set<string>()
    tags.value = [...selected, ...found].filter((t) => {
      const k = String(t.id)
      if (seen.has(k)) return false
      seen.add(k)
      return true
    })
  } catch { /* 保留当前选项 */ } finally { tagLoading.value = false }
}
async function loadVersions() { versions.value = await documentApi.versions(id) }
async function loadReviews() { reviews.value = await reviewApi.records(id) }
async function loadTasks() { tasks.value = (await parseTaskApi.list({ documentId: id, pageSize: 50 })).records || [] }
async function loadChunks() { chunks.value = (await chunkApi.page(id, { pageSize: 20 })).records || [] }

async function reloadAll() {
  await Promise.all([loadDetail(), loadVersions(), loadReviews(), loadTasks(), loadChunks()])
}

async function saveEdit() {
  if (edit.effectiveDate && edit.expireDate && edit.expireDate < edit.effectiveDate) {
    ElMessage.warning('失效日期必须不早于生效日期'); return
  }
  submitting.value = true
  try {
    await documentApi.update(id, edit)
    ElMessage.success('已保存并生成新版本')
    await reloadAll()
  } finally { submitting.value = false }
}
async function saveTagsOnly() {
  await documentApi.setTags(id, edit.tagIds)
  ElMessage.success('标签已覆盖更新')
  loadDetail()
}
async function publish() {
  await documentApi.publish(id, {})
  ElMessage.success('发布成功')
  loadDetail()
}
async function offline() {
  try {
    const { value } = await ElMessageBox.prompt('请输入下线原因', '下线文档', { inputPlaceholder: '内容需要更新' })
    await documentApi.offline(id, { reason: value })
    ElMessage.success('已下线')
    loadDetail()
  } catch { /* 取消 */ }
}
async function removeDoc() {
  const ok = await confirmAction('确认删除该文档？关联文件、切片、版本与审核记录将级联删除。', {
    title: '危险操作', confirmText: '删除', danger: true
  })
  if (!ok) return
  await documentApi.delete(id)
  ElMessage.success('删除成功')
  router.push('/document')
}
function openReview() { reviewForm.result = 'APPROVED'; reviewForm.opinion = ''; reviewVisible.value = true }
async function submitReview() {
  if (reviewForm.result === 'REJECTED' && !reviewForm.opinion.trim()) { ElMessage.warning('驳回时必须填写审核意见'); return }
  submitting.value = true
  try {
    await documentApi.review(id, { ...reviewForm, versionNo: detail.version })
    ElMessage.success('审核结论已提交')
    reviewVisible.value = false
    await reloadAll()
  } finally { submitting.value = false }
}
async function rollback(row: Record<string, any>) {
  try {
    const { value } = await ElMessageBox.prompt(`回滚到 ${row.versionNo} 将生成新版本号`, '版本回滚', { inputPlaceholder: '变更说明（可选）' })
    await documentApi.rollback(id, row.versionNo, { changeNote: value || '' })
    ElMessage.success('回滚成功，已重新触发解析')
    await reloadAll()
  } catch { /* 取消 */ }
}
async function retryTask(row: ParseTaskVO) {
  await parseTaskApi.retry(row.id)
  ElMessage.success('已重新提交解析任务')
  loadTasks()
}
async function submitReplace() {
  const rawFile = replaceFileRaw.value
  if (!rawFile) { ElMessage.warning('请选择新文件'); return }
  submitting.value = true
  try {
    const res = await documentApi.replaceFile(id, rawFile, replaceNote.value)
    replaceVisible.value = false
    ElMessage.success('文件已替换，正在重新解析')
    await pollParseTask(res.parseTaskId)
    await reloadAll()
  } finally { submitting.value = false }
}
function openRebuild() { rebuildVisible.value = true }
async function submitRebuild() {
  const { minTokens, maxTokens, overlapTokens } = rebuildForm
  if (maxTokens < minTokens) { ElMessage.warning('最大 Token 不能小于最小 Token'); return }
  submitting.value = true
  try {
    const res = await chunkApi.rebuild(id, rebuildForm)
    ElMessage.success(`重建完成，生成 ${res.chunkCount ?? 0} 个切片`)
    rebuildVisible.value = false
    await reloadAll()
  } finally { submitting.value = false }
}

onMounted(async () => {
  await reloadAll()
  try {
    const tree = await categoryApi.tree()
    categories.value = flattenCategoryTree(tree)
  } catch { /* 拦截器已提示 */ }
})
</script>
