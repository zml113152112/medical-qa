<template>
  <div class="mqa-page">
    <PageHeader title="知识分类" description="疾病 / 药品 / 检查 / 科普文章四类树形分类，停用分类不会出现在 C 端分类接口">
      <template #actions>
        <el-button :icon="Refresh" @click="load">刷新</el-button>
        <el-button v-if="userStore.isAdmin" type="primary" :icon="Plus" @click="openCreate(null)">新增分类</el-button>
      </template>
    </PageHeader>

    <SearchForm :show-actions="false" label-width="80px">
      <el-form-item label="分类类型">
        <el-select v-model="categoryType" clearable placeholder="全部类型" style="width: 180px" @change="load">
          <el-option v-for="t in CATEGORY_TYPES" :key="t.value" :label="t.label" :value="t.value" />
        </el-select>
      </el-form-item>
    </SearchForm>

    <DataTableCard :data="tree" :loading="loading" :show-pager="false" row-key="id"
                   :tree-props="{ children: 'children' }" default-expand-all empty-text="暂无分类">
      <el-table-column prop="categoryName" label="分类名称" min-width="220" />
      <el-table-column prop="categoryCode" label="分类编码" width="170" />
      <el-table-column label="类型" width="110">
        <template #default="{ row }">{{ categoryTypeLabel(row.categoryType) }}</template>
      </el-table-column>
      <el-table-column prop="sortOrder" label="排序" width="80" align="center" />
      <el-table-column label="文档数" width="90" align="center">
        <template #default="{ row }">{{ row.documentCount }}</template>
      </el-table-column>
      <el-table-column label="状态" width="100" align="center">
        <template #default="{ row }"><StatusTag group="enable" :value="row.status" /></template>
      </el-table-column>
      <el-table-column label="操作" width="260" fixed="right">
        <template #default="{ row }">
          <el-button v-if="userStore.isAdmin" link type="primary" size="small" @click="openCreate(row)">新增子分类</el-button>
          <el-button v-if="userStore.isAdmin" link type="primary" size="small" @click="openEdit(row)">编辑</el-button>
          <el-button v-if="userStore.isAdmin" link type="warning" size="small" @click="toggleStatus(row)">
            {{ row.status === 'ENABLED' ? '停用' : '启用' }}
          </el-button>
          <el-button v-if="userStore.isAdmin" link type="danger" size="small" @click="remove(row)">删除</el-button>
        </template>
      </el-table-column>
      <template #footer>
        <div class="mqa-hint" style="margin-top: 14px">
          删除前置：存在子分类或已关联文档时返回 3010；分类编码唯一，分类类型受数据库 CHECK 约束。
        </div>
      </template>
    </DataTableCard>

    <FormDialog v-model="dialogVisible" :title="editing ? '编辑分类' : '新增分类'" width="520px"
                :loading="submitting" @confirm="submit">
      <el-form ref="formRef" :model="form" :rules="rules" label-width="100px">
        <el-form-item label="上级分类">
          <el-select v-model="form.parentId" filterable style="width: 100%">
            <el-option label="顶级分类" value="0" />
            <el-option v-for="c in flat" :key="c.id" :label="c.label" :value="c.id" />
          </el-select>
        </el-form-item>
        <el-form-item label="分类编码" prop="categoryCode">
          <el-input v-model="form.categoryCode" placeholder="如 DISEASE_CARDIO" />
        </el-form-item>
        <el-form-item label="分类名称" prop="categoryName"><el-input v-model="form.categoryName" /></el-form-item>
        <el-form-item label="分类类型" prop="categoryType">
          <el-select v-model="form.categoryType" style="width: 100%">
            <el-option v-for="t in CATEGORY_TYPES" :key="t.value" :label="t.label" :value="t.value" />
          </el-select>
        </el-form-item>
        <el-form-item label="排序"><el-input-number v-model="form.sortOrder" :min="0" :max="9999" /></el-form-item>
      </el-form>
    </FormDialog>
  </div>
</template>

<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { ElMessage, type FormInstance, type FormRules } from 'element-plus'
import { Refresh, Plus } from '@element-plus/icons-vue'
import PageHeader from '@/components/PageHeader.vue'
import SearchForm from '@/components/SearchForm.vue'
import DataTableCard from '@/components/DataTableCard.vue'
import FormDialog from '@/components/FormDialog.vue'
import StatusTag from '@/components/StatusTag.vue'
import { categoryApi } from '@/api/category'
import { useUserStore } from '@/stores/user'
import { CATEGORY_TYPES, categoryTypeLabel, flattenCategoryTree } from '@/utils/constants'
import { confirmAction } from '@/utils/confirm'
import type { CategoryNode, CategoryOption } from '@/types/models'

const userStore = useUserStore()
const loading = ref(false)
const submitting = ref(false)
const tree = ref<CategoryNode[]>([])
const flat = ref<CategoryOption[]>([])
const categoryType = ref('')
const dialogVisible = ref(false)
const editing = ref<CategoryNode | null>(null)
const formRef = ref<FormInstance>()
const emptyForm = () => ({ parentId: '0', categoryCode: '', categoryName: '', categoryType: 'DISEASE', sortOrder: 0 })
const form = reactive<Record<string, any>>(emptyForm())
const rules: FormRules = {
  categoryCode: [{ required: true, message: '请输入分类编码', trigger: 'blur' }],
  categoryName: [{ required: true, message: '请输入分类名称', trigger: 'blur' }],
  categoryType: [{ required: true, message: '请选择分类类型', trigger: 'change' }]
}

async function load() {
  loading.value = true
  try {
    const data = await categoryApi.tree(categoryType.value ? { categoryType: categoryType.value } : {})
    tree.value = data || []
    flat.value = flattenCategoryTree(data)
  } finally { loading.value = false }
}
function openCreate(parent?: CategoryNode | null) {
  editing.value = null
  Object.assign(form, emptyForm())
  if (parent) { form.parentId = parent.id; form.categoryType = parent.categoryType }
  dialogVisible.value = true
}
function openEdit(row: CategoryNode) {
  editing.value = row
  Object.assign(form, {
    parentId: row.parentId || '0', categoryCode: row.categoryCode || '', categoryName: row.categoryName,
    categoryType: row.categoryType, sortOrder: row.sortOrder || 0
  })
  dialogVisible.value = true
}
async function submit() {
  const valid = await formRef.value?.validate().catch(() => false) ?? false
  if (!valid) return
  submitting.value = true
  try {
    if (editing.value) await categoryApi.update(editing.value.id, form)
    else await categoryApi.create(form)
    ElMessage.success('保存成功')
    dialogVisible.value = false
    load()
  } finally { submitting.value = false }
}
async function toggleStatus(row: CategoryNode) {
  await categoryApi.changeStatus(row.id, row.status === 'ENABLED' ? 'DISABLED' : 'ENABLED')
  ElMessage.success('状态已更新')
  load()
}
async function remove(row: CategoryNode) {
  if (!(await confirmAction(`确认删除分类「${row.categoryName}」？`))) return
  await categoryApi.delete(row.id)
  ElMessage.success('删除成功')
  load()
}
onMounted(load)
</script>
