<template>
  <div class="mqa-page">
    <PageHeader title="审核中心" description="仅解析完成且生成切片的文档可审核；审核通过后由管理员发布，未审核内容不会进入检索白名单">
      <template #actions>
        <el-button :icon="Refresh" @click="load">刷新</el-button>
      </template>
    </PageHeader>

    <SearchForm :model="query" label-width="80px" search-text="查询待审" :reset-icon="RefreshLeft"
                @search="search" @reset="reset">
      <el-form-item label="所属分类">
        <el-select v-model="query.categoryId" clearable filterable placeholder="全部分类" style="width: 240px" @change="search">
          <el-option v-for="c in categories" :key="c.id" :label="c.label" :value="c.id" />
        </el-select>
      </el-form-item>
    </SearchForm>

    <DataTableCard :data="rows" :loading="loading" :total="total"
                   v-model:page-num="query.pageNum" v-model:page-size="query.pageSize"
                   empty-text="暂无待审文档" @change="load">
      <template #toolbar>
        <span class="mqa-muted">待审文档共 <b>{{ total }}</b> 条（parse_status=PARSED 且 review_status=PENDING）</span>
      </template>
      <el-table-column prop="title" label="文档标题" min-width="220" show-overflow-tooltip />
      <el-table-column prop="categoryName" label="分类" width="130" show-overflow-tooltip />
      <el-table-column prop="version" label="版本" width="90" />
      <el-table-column label="切片数" width="90" align="center">
        <template #default="{ row }">{{ row.chunkCount ?? 0 }}</template>
      </el-table-column>
      <el-table-column prop="publisher" label="发布机构" width="160" show-overflow-tooltip />
      <el-table-column label="解析" width="100" align="center">
        <template #default="{ row }"><StatusTag group="parse" :value="row.parseStatus" /></template>
      </el-table-column>
      <el-table-column prop="createTime" label="创建时间" width="160" />
      <el-table-column label="操作" width="260" fixed="right">
        <template #default="{ row }">
          <el-button link type="primary" size="small" @click="openReview(row, 'APPROVED')">通过</el-button>
          <el-button link type="danger" size="small" @click="openReview(row, 'REJECTED')">驳回</el-button>
          <el-button link type="primary" size="small" @click="router.push({ path: '/chunk', query: { documentId: row.id } })">切片</el-button>
          <el-button link type="primary" size="small" @click="router.push(`/document/${row.id}`)">详情</el-button>
        </template>
      </el-table-column>
    </DataTableCard>

    <FormDialog v-model="reviewVisible" :title="reviewForm.result === 'APPROVED' ? '审核通过' : '审核驳回'" width="520px"
                :confirm-text="`确认${reviewForm.result === 'APPROVED' ? '通过' : '驳回'}`"
                :confirm-type="reviewForm.result === 'REJECTED' ? 'danger' : 'primary'"
                :loading="submitting" @confirm="submitReview">
      <el-form label-width="90px">
        <el-form-item label="文档"><b>{{ current?.title }}</b></el-form-item>
        <el-form-item label="版本"><span class="mqa-mono">{{ current?.version }}</span></el-form-item>
        <el-form-item label="审核意见" :required="reviewForm.result === 'REJECTED'">
          <el-input v-model="reviewForm.opinion" type="textarea" :rows="4" maxlength="1024" show-word-limit
                    :placeholder="reviewForm.result === 'REJECTED' ? '驳回原因必填' : '可填写审核说明'" />
        </el-form-item>
      </el-form>
      <template #hint>审核结论写入 medical_document_review 可多次追溯；驳回后文档回到 PENDING，修改元数据后可再次提交。</template>
    </FormDialog>
  </div>
</template>

<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { Refresh, RefreshLeft } from '@element-plus/icons-vue'
import PageHeader from '@/components/PageHeader.vue'
import SearchForm from '@/components/SearchForm.vue'
import DataTableCard from '@/components/DataTableCard.vue'
import FormDialog from '@/components/FormDialog.vue'
import StatusTag from '@/components/StatusTag.vue'
import { reviewApi } from '@/api/review'
import { documentApi } from '@/api/document'
import { categoryApi } from '@/api/category'
import { usePagedList } from '@/composables/usePagedList'
import { flattenCategoryTree } from '@/utils/constants'
import type { CategoryOption, DocumentVO } from '@/types/models'

const router = useRouter()
const categories = ref<CategoryOption[]>([])
const submitting = ref(false)

const { loading, rows, total, query, load, search, reset } = usePagedList<DocumentVO, {
  pageNum: number
  pageSize: number
  categoryId: string
}>({
  fetcher: (params) => reviewApi.todo(params),
  initialQuery: { pageNum: 1, pageSize: 20, categoryId: '' }
})

const reviewVisible = ref(false)
const current = ref<DocumentVO | null>(null)
const reviewForm = reactive({ result: 'APPROVED', opinion: '' })

function openReview(row: DocumentVO, result: string) {
  current.value = row
  reviewForm.result = result
  reviewForm.opinion = ''
  reviewVisible.value = true
}
async function submitReview() {
  if (reviewForm.result === 'REJECTED' && !reviewForm.opinion.trim()) { ElMessage.warning('驳回时必须填写审核意见'); return }
  submitting.value = true
  try {
    await documentApi.review(current.value!.id, { ...reviewForm, versionNo: current.value!.version })
    ElMessage.success('审核结论已提交')
    reviewVisible.value = false
    load()
  } finally { submitting.value = false }
}
onMounted(async () => {
  try { categories.value = flattenCategoryTree(await categoryApi.tree()) } catch { /* 已提示 */ }
})
</script>
