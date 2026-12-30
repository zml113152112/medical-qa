<template>
  <div class="mqa-page">
    <PageHeader title="标签管理" description="文档标签用于分类检索与聚合展示，被文档引用的标签不可删除（3014）">
      <template #actions>
        <el-button :icon="Refresh" @click="loadAll">刷新</el-button>
        <el-button v-if="userStore.isAdmin" :icon="Delete" @click="cleanupOrphans">清理孤儿</el-button>
        <el-button v-if="userStore.isAdmin" type="primary" :icon="Plus" @click="openCreate">新增标签</el-button>
      </template>
    </PageHeader>

    <!-- P3 容量概览与热门标签 Top N -->
    <div v-if="stats" class="mqa-tag-overview">
      <div class="mqa-stat-row">
        <StatCard label="标签总量" :value="stats.totalTags"
                  :tone="stats.capacityLevel === 'CRITICAL' ? 'danger' : stats.capacityLevel === 'WARNING' ? 'warning' : 'primary'" />
        <StatCard label="自动标签" :value="stats.autoTags" />
        <StatCard label="孤儿自动标签" :value="stats.orphanAutoTags"
                  :tone="stats.orphanAutoTags > 0 ? 'warning' : 'success'" />
        <StatCard label="已打标文档" :value="stats.taggedDocuments" />
        <StatCard label="单篇标签峰值 / 上限" :value="`${stats.maxTagsPerDocument} / ${stats.maxDocumentTags}`" />
      </div>
      <div v-if="stats.hotTags.length" class="mqa-card mqa-hot-bar">
        <span class="mqa-muted">热门标签 Top {{ stats.hotTags.length }}（点击筛选）：</span>
        <el-tag v-for="hot in stats.hotTags" :key="hot.tagId" size="small" effect="plain"
                class="mqa-hot-tag" @click="filterByTag(hot.tagName)">
          {{ hot.tagName }} · {{ hot.refCount }}
        </el-tag>
      </div>
      <el-alert v-if="stats.alerts.length" :title="stats.alerts.join('；')" type="warning"
                show-icon :closable="false" class="mqa-capacity-alert" />
    </div>

    <SearchForm :model="query" @search="search" @reset="reset">
      <el-form-item>
        <el-input v-model="query.keyword" placeholder="标签名称 / 编码前缀" clearable style="width: 260px" @keyup.enter="search" />
      </el-form-item>
    </SearchForm>

    <!-- 默认分页表格（P0）：小页规模轻量渲染 -->
    <DataTableCard v-if="!useVirtual" :data="rows" :loading="loading" :total="total"
                   v-model:page-num="query.pageNum" v-model:page-size="query.pageSize"
                   :page-sizes="[10, 20, 50, 100, 200]" empty-text="暂无标签" @change="load">
      <template #toolbar><span class="mqa-muted">共 {{ total }} 个标签</span></template>
      <template #toolbar-extra>
        <el-switch v-model="virtualMode" active-text="虚拟表格" />
      </template>
      <el-table-column prop="id" label="标签 ID" width="210" />
      <el-table-column prop="tagName" label="标签名称" min-width="180" />
      <el-table-column prop="tagCode" label="标签编码" min-width="180" />
      <el-table-column prop="createTime" label="创建时间" width="170" />
      <el-table-column prop="updateTime" label="更新时间" width="170" />
      <el-table-column v-if="userStore.isAdmin" label="操作" width="150" fixed="right">
        <template #default="{ row }">
          <el-button link type="primary" size="small" @click="openEdit(row)">编辑</el-button>
          <el-button link type="danger" size="small" @click="remove(row)">删除</el-button>
        </template>
      </el-table-column>
    </DataTableCard>

    <!-- P3 虚拟表格（el-table-v2）：万级标签或 pageSize>=100 时只渲染可视区行 -->
    <div v-else class="mqa-card mqa-table-card" v-loading="loading">
      <div class="mqa-toolbar">
        <span class="mqa-muted">共 {{ total }} 个标签 · 虚拟滚动（可视区渲染）</span>
        <el-switch v-model="virtualMode" active-text="虚拟表格" />
      </div>
      <div class="mqa-virtual-wrap">
        <ElAutoResizer>
          <template #default="{ width, height }">
            <ElTableV2 :columns="virtualColumns" :data="rows" :width="width" :height="height"
                       row-key="id" :header-height="44" :row-height="46" class="mqa-virtual-table" />
          </template>
        </ElAutoResizer>
      </div>
      <div class="mqa-pager">
        <el-pagination v-model:current-page="query.pageNum" v-model:page-size="query.pageSize"
                       :total="total" :page-sizes="[10, 20, 50, 100, 200]"
                       layout="total, sizes, prev, pager, next"
                       @size-change="onSizeChange" @current-change="load" />
      </div>
    </div>

    <FormDialog v-model="dialogVisible" :title="editing ? '编辑标签' : '新增标签'" width="460px"
                :loading="submitting" @confirm="submit">
      <el-form ref="formRef" :model="form" :rules="rules" label-width="90px">
        <el-form-item label="标签名称" prop="tagName"><el-input v-model="form.tagName" placeholder="如：高血压" /></el-form-item>
        <el-form-item label="标签编码" prop="tagCode"><el-input v-model="form.tagCode" placeholder="如：HYPERTENSION" /></el-form-item>
      </el-form>
    </FormDialog>
  </div>
</template>

<script setup lang="ts">
import { computed, h, onMounted, reactive, ref } from 'vue'
import { ElAutoResizer, ElButton, ElTableV2, type Column } from 'element-plus'
import { FixedDir } from 'element-plus/es/components/table-v2/src/constants'
import { ElMessage, type FormInstance, type FormRules } from 'element-plus'
import { Refresh, Plus, Delete } from '@element-plus/icons-vue'
import PageHeader from '@/components/PageHeader.vue'
import SearchForm from '@/components/SearchForm.vue'
import DataTableCard from '@/components/DataTableCard.vue'
import StatCard from '@/components/StatCard.vue'
import FormDialog from '@/components/FormDialog.vue'
import { tagApi } from '@/api/tag'
import { useUserStore } from '@/stores/user'
import { usePagedList } from '@/composables/usePagedList'
import { confirmAction } from '@/utils/confirm'
import type { TagStatsVO, TagVO } from '@/types/models'

const userStore = useUserStore()
const submitting = ref(false)
const dialogVisible = ref(false)
const editing = ref<TagVO | null>(null)
const virtualMode = ref(false)
const stats = ref<TagStatsVO | null>(null)
const formRef = ref<FormInstance>()
const form = reactive({ tagName: '', tagCode: '' })
const rules: FormRules = {
  tagName: [{ required: true, message: '请输入标签名称', trigger: 'blur' }],
  tagCode: [{ required: true, message: '请输入标签编码', trigger: 'blur' }]
}

// 大页（>=100）自动切虚拟表格，避免单页 200 行一次性渲染
const useVirtual = computed(() => virtualMode.value || query.pageSize >= 100)

const { loading, rows, total, query, load, search, reset } = usePagedList<TagVO, {
  pageNum: number
  pageSize: number
  keyword: string
}>({
  fetcher: (params) => tagApi.page(params),
  initialQuery: { pageNum: 1, pageSize: 20, keyword: '' }
})

async function loadStats() {
  try {
    stats.value = await tagApi.stats(10)
  } catch {
    stats.value = null
  }
}

function loadAll() {
  load()
  loadStats()
}

function onSizeChange() {
  query.pageNum = 1
  load()
}

function filterByTag(tagName: string) {
  query.keyword = tagName
  query.pageNum = 1
  search()
}

const virtualColumns: Column<TagVO>[] = [
  { key: 'id', dataKey: 'id', title: '标签 ID', width: 210 },
  { key: 'tagName', dataKey: 'tagName', title: '标签名称', width: 190 },
  { key: 'tagCode', dataKey: 'tagCode', title: '标签编码', width: 190 },
  { key: 'createTime', dataKey: 'createTime', title: '创建时间', width: 170 },
  { key: 'updateTime', dataKey: 'updateTime', title: '更新时间', width: 170 },
  ...(userStore.isAdmin ? [{
    key: 'actions', title: '操作', width: 150, fixed: FixedDir.RIGHT,
    cellRenderer: ({ rowData }: { rowData: TagVO }) => h('div', { style: 'display:flex;gap:8px;padding-top:6px' }, [
      h(ElButton, { link: true, type: 'primary', size: 'small', onClick: () => openEdit(rowData) }, () => '编辑'),
      h(ElButton, { link: true, type: 'danger', size: 'small', onClick: () => remove(rowData) }, () => '删除')
    ])
  }] : [])
]

async function cleanupOrphans() {
  if (!(await confirmAction('确认清理宽限期内已无引用且自动生成的标签？'))) return
  const result = await tagApi.cleanupOrphans({ dryRun: false })
  ElMessage.success(`清理完成：删除 ${result.deleted} 个孤儿自动标签`)
  loadAll()
}

function openCreate() { editing.value = null; form.tagName = ''; form.tagCode = ''; dialogVisible.value = true }
function openEdit(row: TagVO) {
  editing.value = row
  form.tagName = row.tagName ?? ''
  form.tagCode = row.tagCode ?? ''
  dialogVisible.value = true
}
async function submit() {
  const valid = await formRef.value?.validate().catch(() => false) ?? false
  if (!valid) return
  submitting.value = true
  try {
    if (editing.value) await tagApi.update(editing.value.id, form)
    else await tagApi.create(form)
    ElMessage.success('保存成功')
    dialogVisible.value = false
    loadAll()
  } finally { submitting.value = false }
}
async function remove(row: TagVO) {
  if (!(await confirmAction(`确认删除标签「${row.tagName}」？`))) return
  await tagApi.delete(row.id)
  ElMessage.success('删除成功')
  // 删除当前页最后一条时退回上一页，避免停留在空页
  if (rows.value.length === 1 && query.pageNum > 1) query.pageNum -= 1
  loadAll()
}

onMounted(loadStats)
</script>

<style scoped>
.mqa-tag-overview { display: flex; flex-direction: column; gap: 12px; margin-bottom: 16px; }
.mqa-stat-row { display: grid; grid-template-columns: repeat(auto-fit, minmax(170px, 1fr)); gap: 12px; }
.mqa-hot-bar { display: flex; align-items: center; flex-wrap: wrap; gap: 8px; padding: 12px 16px; }
.mqa-hot-tag { cursor: pointer; }
.mqa-capacity-alert { margin-bottom: 0; }
.mqa-virtual-wrap { height: 440px; border: 1px solid var(--mqa-border); border-radius: 4px; overflow: hidden; }
</style>
