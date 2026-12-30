<template>
  <div class="mqa-page">
    <PageHeader title="文档管理" description="上传 → 解析 → 切片 → 审核 → 发布 → 下线全生命周期管理">
      <template #actions>
        <el-button :icon="Refresh" @click="load">刷新</el-button>
        <el-button v-if="userStore.isAdmin" type="primary" :icon="Upload" @click="router.push('/document/upload')">
          上传文档
        </el-button>
      </template>
    </PageHeader>

    <el-form :model="query" class="mqa-card mqa-search" label-width="90px" @submit.prevent>
      <el-row :gutter="12">
        <el-col :xs="24" :sm="12" :md="8" :lg="6">
          <el-form-item label="文档标题"><el-input v-model="query.title" placeholder="标题模糊查询" clearable /></el-form-item>
        </el-col>
        <el-col :xs="24" :sm="12" :md="8" :lg="6">
          <el-form-item label="所属分类">
            <el-select v-model="query.categoryId" clearable filterable placeholder="全部分类" style="width: 100%">
              <el-option v-for="c in categories" :key="c.id" :label="c.label" :value="c.id" />
            </el-select>
          </el-form-item>
        </el-col>
        <el-col :xs="24" :sm="12" :md="8" :lg="6">
          <el-form-item label="分类类型">
            <el-select v-model="query.categoryType" clearable placeholder="全部类型" style="width: 100%">
              <el-option v-for="t in CATEGORY_TYPES" :key="t.value" :label="t.label" :value="t.value" />
            </el-select>
          </el-form-item>
        </el-col>
        <el-col :xs="24" :sm="12" :md="8" :lg="6">
          <el-form-item label="审核状态">
            <el-select v-model="query.reviewStatus" clearable placeholder="全部" style="width: 100%">
              <el-option v-for="(v, k) in REVIEW_STATUS" :key="k" :label="v.label" :value="k" />
            </el-select>
          </el-form-item>
        </el-col>
        <el-col :xs="24" :sm="12" :md="8" :lg="6">
          <el-form-item label="文档状态">
            <el-select v-model="query.status" clearable placeholder="全部" style="width: 100%">
              <el-option v-for="(v, k) in DOC_STATUS" :key="k" :label="v.label" :value="k" />
            </el-select>
          </el-form-item>
        </el-col>
        <el-col :xs="24" :sm="12" :md="8" :lg="6">
          <el-form-item label="解析状态">
            <el-select v-model="query.parseStatus" clearable placeholder="全部" style="width: 100%">
              <el-option v-for="(v, k) in PARSE_STATUS" :key="k" :label="v.label" :value="k" />
            </el-select>
          </el-form-item>
        </el-col>
        <el-col :xs="24" :sm="12" :md="8" :lg="6">
          <el-form-item label="发布机构"><el-input v-model="query.publisher" placeholder="模糊查询" clearable /></el-form-item>
        </el-col>
        <el-col :xs="24" :sm="12" :md="8" :lg="6">
          <el-form-item label="创建时间">
            <el-date-picker v-model="dateRange" type="daterange" value-format="YYYY-MM-DD"
                            start-placeholder="开始" end-placeholder="结束" style="width: 100%" />
          </el-form-item>
        </el-col>
        <el-col :xs="24" :sm="12" :md="8" :lg="6">
          <el-form-item label="即将到期">
            <el-switch v-model="query.expireSoon" active-text="30 天内" />
          </el-form-item>
        </el-col>
        <el-col :xs="24" :sm="12" :md="8" :lg="6">
          <el-form-item label-width="0" style="text-align: right">
            <el-button type="primary" :icon="Search" @click="search">查询</el-button>
            <el-button :icon="RefreshLeft" @click="reset">重置</el-button>
          </el-form-item>
        </el-col>
      </el-row>
    </el-form>

    <DataTableCard :data="rows" :loading="loading" :total="total"
                   v-model:page-num="query.pageNum" v-model:page-size="query.pageSize"
                   :page-sizes="[10, 20, 50, 100]" layout="total, sizes, prev, pager, next, jumper"
                   empty-text="暂无文档，点击右上角上传" @change="load">
      <template #toolbar>
        <span class="mqa-muted">共 {{ total }} 条文档</span>
        <el-tag v-if="query.expireSoon" type="warning" size="small">已筛选 30 天内到期</el-tag>
      </template>
      <el-table-column prop="title" label="文档标题" min-width="220" show-overflow-tooltip>
        <template #default="{ row }">
          <el-link type="primary" :underline="false" @click="router.push(`/document/${row.id}`)">{{ row.title }}</el-link>
          <div class="mqa-muted">{{ row.fileName || '-' }} · {{ row.version }}</div>
        </template>
      </el-table-column>
      <el-table-column prop="categoryName" label="分类" width="130" show-overflow-tooltip />
      <el-table-column label="解析" width="100" align="center">
        <template #default="{ row }"><StatusTag group="parse" :value="row.parseStatus" /></template>
      </el-table-column>
      <el-table-column label="审核" width="100" align="center">
        <template #default="{ row }"><StatusTag group="review" :value="row.reviewStatus" /></template>
      </el-table-column>
      <el-table-column label="状态" width="100" align="center">
        <template #default="{ row }"><StatusTag group="doc" :value="row.status" /></template>
      </el-table-column>
      <el-table-column label="切片数" width="80" align="center">
        <template #default="{ row }">{{ row.chunkCount ?? 0 }}</template>
      </el-table-column>
      <el-table-column label="文件大小" width="100" align="center">
        <template #default="{ row }">{{ formatFileSize(row.fileSize) }}</template>
      </el-table-column>
      <el-table-column prop="publisher" label="发布机构" width="140" show-overflow-tooltip />
      <el-table-column label="有效期" width="130">
        <template #default="{ row }">
          <span v-if="row.expireDate">{{ row.expireDate }}</span>
          <span v-else class="mqa-muted">长期有效</span>
        </template>
      </el-table-column>
      <el-table-column prop="createTime" label="创建时间" width="160" />
      <el-table-column label="操作" width="230" fixed="right">
        <template #default="{ row }">
          <el-button link type="primary" size="small" @click="router.push(`/document/${row.id}`)">详情</el-button>
          <el-button link type="primary" size="small" @click="router.push({ path: '/chunk', query: { documentId: row.id } })">切片</el-button>
          <el-dropdown @command="(cmd: string | number | object) => onCommand(String(cmd), row)">
            <el-button link type="primary" size="small">更多<el-icon><ArrowDown /></el-icon></el-button>
            <template #dropdown>
              <el-dropdown-menu>
                <el-dropdown-item v-if="userStore.isAdmin && row.reviewStatus === 'APPROVED' && row.status !== 'PUBLISHED'"
                                  command="publish">发布</el-dropdown-item>
                <el-dropdown-item v-if="userStore.isAdmin && row.status === 'PUBLISHED'" command="offline">下线</el-dropdown-item>
                <el-dropdown-item command="reviewRecords">审核记录</el-dropdown-item>
                <el-dropdown-item command="publicView">C 端可见性</el-dropdown-item>
                <el-dropdown-item v-if="userStore.isAdmin" command="delete" divided>删除</el-dropdown-item>
              </el-dropdown-menu>
            </template>
          </el-dropdown>
        </template>
      </el-table-column>
    </DataTableCard>

    <!-- 发布弹窗 -->
    <FormDialog v-model="publishVisible" title="发布文档" width="460px" :loading="submitting"
                confirm-text="确认发布" @confirm="doPublish">
      <el-form label-width="100px">
        <el-form-item label="文档"><b>{{ current?.title }}</b></el-form-item>
        <el-form-item label="生效日期">
          <el-date-picker v-model="publishForm.effectiveDate" type="date" value-format="YYYY-MM-DD" style="width: 100%" />
        </el-form-item>
        <el-form-item label="失效日期">
          <el-date-picker v-model="publishForm.expireDate" type="date" value-format="YYYY-MM-DD" style="width: 100%" />
        </el-form-item>
      </el-form>
      <template #hint>发布要求：审核通过（APPROVED）、已解析且切片数 &gt; 0、状态为草稿或已下线。发布后切片进入 RAG 检索白名单并对 C 端可见。</template>
    </FormDialog>

    <!-- 审核记录 -->
    <el-dialog v-model="recordsVisible" title="审核记录" width="680px">
      <el-table :data="reviewRecords" size="small" empty-text="暂无审核记录">
        <el-table-column prop="versionNo" label="版本" width="90" />
        <el-table-column label="结论" width="100">
          <template #default="{ row }">
            <el-tag :type="row.result === 'APPROVED' ? 'success' : 'danger'" size="small">
              {{ row.result === 'APPROVED' ? '通过' : '驳回' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="opinion" label="审核意见" min-width="200" show-overflow-tooltip />
        <el-table-column prop="reviewer" label="审核人" width="110" />
        <el-table-column prop="reviewTime" label="审核时间" width="160" />
      </el-table>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Refresh, Upload, Search, RefreshLeft } from '@element-plus/icons-vue'
import PageHeader from '@/components/PageHeader.vue'
import DataTableCard from '@/components/DataTableCard.vue'
import FormDialog from '@/components/FormDialog.vue'
import StatusTag from '@/components/StatusTag.vue'
import { documentApi } from '@/api/document'
import { categoryApi } from '@/api/category'
import { reviewApi } from '@/api/review'
import { publicKnowledgeApi } from '@/api/publicKnowledge'
import { useUserStore } from '@/stores/user'
import { CATEGORY_TYPES, REVIEW_STATUS, DOC_STATUS, PARSE_STATUS, flattenCategoryTree } from '@/utils/constants'
import { formatFileSize } from '@/utils/format'
import { confirmAction } from '@/utils/confirm'
import type { CategoryOption, DocumentVO } from '@/types/models'

const router = useRouter()
const userStore = useUserStore()
const loading = ref(false)
const submitting = ref(false)
const rows = ref<DocumentVO[]>([])
const total = ref(0)
const categories = ref<CategoryOption[]>([])
const dateRange = ref<string[]>([])
const query = reactive({
  pageNum: 1, pageSize: 20, title: '', categoryId: '', categoryType: '',
  reviewStatus: '', status: '', parseStatus: '', publisher: '', expireSoon: false
})
const publishVisible = ref(false)
const recordsVisible = ref(false)
const reviewRecords = ref<Record<string, any>[]>([])
const current = ref<DocumentVO | null>(null)
const publishForm = reactive({ effectiveDate: '', expireDate: '' })

function buildParams() {
  return {
    ...query,
    createTimeStart: dateRange.value?.[0] || '',
    createTimeEnd: dateRange.value?.[1] ? `${dateRange.value[1]} 23:59:59` : ''
  }
}

async function load() {
  loading.value = true
  try {
    const data = await documentApi.page(buildParams())
    rows.value = data.records || []
    total.value = Number(data.total || 0)
  } finally {
    loading.value = false
  }
}
function search() { query.pageNum = 1; load() }
function reset() {
  Object.assign(query, {
    pageNum: 1, pageSize: 20, title: '', categoryId: '', categoryType: '',
    reviewStatus: '', status: '', parseStatus: '', publisher: '', expireSoon: false
  })
  dateRange.value = []
  load()
}

async function loadOptions() {
  try {
    categories.value = flattenCategoryTree(await categoryApi.tree())
  } catch { /* 拦截器已提示 */ }
}

async function onCommand(cmd: string, row: DocumentVO) {
  current.value = row
  if (cmd === 'publish') {
    publishForm.effectiveDate = row.effectiveDate || ''
    publishForm.expireDate = row.expireDate || ''
    publishVisible.value = true
  } else if (cmd === 'offline') {
    try {
      const { value } = await ElMessageBox.prompt('请输入下线原因（写入审计日志）', '下线文档', {
        inputPlaceholder: '例如：内容需要更新', inputValidator: (v) => (v && v.length <= 1024 ? true : '请输入 1~1024 字符')
      })
      await documentApi.offline(row.id, { reason: value })
      ElMessage.success('已下线，切片已从检索白名单移除')
      load()
    } catch (e) { if (e !== 'cancel' && e !== 'close') {} }
  } else if (cmd === 'delete') {
    const ok = await confirmAction(`确认删除「${row.title}」？关联文件、切片、版本与审核记录将级联删除。`, { title: '危险操作' })
    if (!ok) return
    await documentApi.delete(row.id)
    ElMessage.success('删除成功')
    load()
  } else if (cmd === 'reviewRecords') {
    reviewRecords.value = await reviewApi.records(row.id)
    recordsVisible.value = true
  } else if (cmd === 'publicView') {
    try {
      const doc = await publicKnowledgeApi.document(row.id)
      ElMessageBox.alert(`C 端可见，已返回 ${doc.chunks?.length || 0} 个启用切片。<br>声明：${doc.disclaimer || '-'}`,
        'C 端可见性检查', { dangerouslyUseHTMLString: true })
    } catch { /* 拦截器已提示，例如未发布返回 3003 */ }
  }
}

async function doPublish() {
  const doc = current.value
  if (!doc) return
  submitting.value = true
  try {
    const res = await documentApi.publish(doc.id, {
      effectiveDate: publishForm.effectiveDate || undefined,
      expireDate: publishForm.expireDate || undefined
    })
    ElMessage.success(`发布成功，${res.eligibleChunkCount ?? 0} 个切片进入检索白名单`)
    publishVisible.value = false
    load()
  } finally {
    submitting.value = false
  }
}

onMounted(() => { load(); loadOptions() })
</script>
