<template>
  <div class="mqa-page">
    <PageHeader title="角色权限" description="角色决定账号可使用的功能范围：新建角色、为角色分配权限点；内置角色不可删除，ADMIN 默认拥有全部权限">
      <template #actions>
        <el-button :icon="Refresh" @click="load">刷新</el-button>
        <el-button type="primary" :icon="Plus" @click="openCreate">新建角色</el-button>
      </template>
    </PageHeader>

    <DataTableCard :data="roles" :loading="loading" :show-pager="false" empty-text="暂无角色">
      <template #toolbar>
        <span class="mqa-muted">共 <b>{{ roles.length }}</b> 个角色，<b>{{ permissions.length }}</b> 个权限点</span>
      </template>
      <el-table-column prop="roleName" label="角色名称" min-width="150" show-overflow-tooltip />
      <el-table-column label="角色编码" min-width="170">
        <template #default="{ row }">
          <span class="mqa-mono">{{ row.roleCode }}</span>
          <el-tag v-if="row.builtin" size="small" type="info" effect="plain" style="margin-left: 6px">内置</el-tag>
        </template>
      </el-table-column>
      <el-table-column prop="description" label="描述" min-width="220" show-overflow-tooltip />
      <el-table-column prop="userCount" label="用户数" width="80" align="center" />
      <el-table-column label="已授权限" width="100" align="center">
        <template #default="{ row }">{{ row.permissionCodes?.length || 0 }}</template>
      </el-table-column>
      <el-table-column prop="updateTime" label="更新时间" width="170" />
      <el-table-column label="操作" width="230" fixed="right">
        <template #default="{ row }">
          <el-button link type="primary" size="small" @click="openEdit(row)">编辑</el-button>
          <el-button link type="primary" size="small" @click="openPermissions(row)">配置权限</el-button>
          <el-button link type="danger" size="small" :disabled="row.builtin" @click="remove(row)">删除</el-button>
        </template>
      </el-table-column>
    </DataTableCard>

    <FormDialog v-model="dialogVisible" :title="editing ? '编辑角色' : '新建角色'" width="500px"
                :loading="submitting" @confirm="submit">
      <el-form ref="formRef" :model="form" :rules="rules" label-width="90px">
        <el-form-item label="角色编码" prop="roleCode">
          <el-input v-model="form.roleCode" :disabled="Boolean(editing)" placeholder="大写字母/数字/下划线，如 CONTENT_EDITOR" maxlength="32" />
        </el-form-item>
        <el-form-item label="角色名称" prop="roleName">
          <el-input v-model="form.roleName" placeholder="如：内容编辑" maxlength="64" />
        </el-form-item>
        <el-form-item label="角色描述" prop="description">
          <el-input v-model="form.description" type="textarea" :rows="3" maxlength="256" show-word-limit placeholder="说明该角色的职责范围" />
        </el-form-item>
      </el-form>
      <template #hint>新建角色后请在「配置权限」中为其勾选权限点；角色编码创建后不可修改。</template>
    </FormDialog>

    <FormDialog v-model="permVisible" :title="`配置权限 · ${permTarget?.roleName || ''}（${permTarget?.roleCode || ''}）`" width="720px">
      <div v-if="permTarget?.roleCode === 'ADMIN'" class="mqa-hint" style="margin-bottom: 12px">
        ADMIN 为超级管理员角色，默认拥有全部权限点（含后续新增权限），无需单独配置。
      </div>
      <div v-else class="mqa-hint" style="margin-bottom: 12px">
        勾选后点击「保存授权」整量覆盖该角色的权限；权限变更后相关账号重新登录或刷新登录信息即可生效。
      </div>
      <div class="perm-groups" v-loading="permLoading">
        <div v-for="group in permissionGroups" :key="group.module" class="perm-group">
          <div class="perm-group-head">
            <span class="perm-group-title">{{ group.module }}</span>
            <el-button v-if="permTarget?.roleCode !== 'ADMIN'" link type="primary" size="small" @click="toggleModule(group)">
              {{ moduleAllChecked(group) ? '取消全选' : '全选' }}
            </el-button>
          </div>
          <el-checkbox-group v-model="checkedIds" :disabled="permTarget?.roleCode === 'ADMIN'">
            <el-checkbox v-for="p in group.permissions" :key="p.id" :value="p.id" class="perm-item">
              <span>{{ p.permName }}</span>
              <span class="mqa-muted mqa-mono" style="margin-left: 6px">{{ p.permCode }}</span>
            </el-checkbox>
          </el-checkbox-group>
        </div>
      </div>
      <template #footer>
        <el-button @click="permVisible = false">取消</el-button>
        <el-button v-if="permTarget?.roleCode !== 'ADMIN'" type="primary" :loading="permSubmitting" @click="savePermissions">保存授权</el-button>
      </template>
    </FormDialog>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, type FormInstance, type FormRules } from 'element-plus'
import { Refresh, Plus } from '@element-plus/icons-vue'
import PageHeader from '@/components/PageHeader.vue'
import DataTableCard from '@/components/DataTableCard.vue'
import FormDialog from '@/components/FormDialog.vue'
import { roleApi, permissionApi } from '@/api/rbac'
import { confirmAction } from '@/utils/confirm'
import type { SysRoleVO, SysPermissionVO } from '@/types/models'

interface PermissionGroup {
  module: string
  permissions: SysPermissionVO[]
}

const loading = ref(false)
const submitting = ref(false)
const roles = ref<SysRoleVO[]>([])
const permissions = ref<SysPermissionVO[]>([])

const dialogVisible = ref(false)
const editing = ref<SysRoleVO | null>(null)
const formRef = ref<FormInstance>()
const form = reactive({ roleCode: '', roleName: '', description: '' })
const rules: FormRules = {
  roleCode: [
    { required: true, message: '请输入角色编码', trigger: 'blur' },
    { pattern: /^[A-Z][A-Z0-9_]{1,31}$/, message: '需以大写字母开头，仅支持大写字母、数字、下划线，长度 2~32', trigger: 'blur' }
  ],
  roleName: [{ required: true, message: '请输入角色名称', trigger: 'blur' }]
}

const permVisible = ref(false)
const permLoading = ref(false)
const permSubmitting = ref(false)
const permTarget = ref<SysRoleVO | null>(null)
const checkedIds = ref<Array<string | number>>([])

const permissionGroups = computed<PermissionGroup[]>(() => {
  const map = new Map<string, SysPermissionVO[]>()
  for (const p of permissions.value) {
    const mod = p.module || '其他'
    if (!map.has(mod)) map.set(mod, [])
    map.get(mod)!.push(p)
  }
  return Array.from(map.entries()).map(([module, list]) => ({ module, permissions: list }))
})

function moduleAllChecked(group: PermissionGroup): boolean {
  return group.permissions.every((p) => checkedIds.value.includes(p.id))
}
function toggleModule(group: PermissionGroup): void {
  const ids = group.permissions.map((p) => p.id)
  if (moduleAllChecked(group)) {
    checkedIds.value = checkedIds.value.filter((id) => !ids.includes(id))
  } else {
    const merged = new Set<string | number>([...checkedIds.value, ...ids])
    checkedIds.value = Array.from(merged)
  }
}

async function load() {
  loading.value = true
  try {
    roles.value = await roleApi.list()
  } finally { loading.value = false }
}

async function loadPermissions() {
  permLoading.value = true
  try {
    permissions.value = await permissionApi.list()
  } finally { permLoading.value = false }
}

function openCreate() {
  editing.value = null
  Object.assign(form, { roleCode: '', roleName: '', description: '' })
  dialogVisible.value = true
  formRef.value?.clearValidate()
}
function openEdit(row: SysRoleVO) {
  editing.value = row
  Object.assign(form, {
    roleCode: row.roleCode || '',
    roleName: row.roleName || '',
    description: row.description || ''
  })
  dialogVisible.value = true
  formRef.value?.clearValidate()
}

async function submit() {
  const valid = await formRef.value?.validate().catch(() => false) ?? false
  if (!valid) return
  submitting.value = true
  try {
    if (editing.value) {
      await roleApi.update(editing.value.id, { ...form })
      ElMessage.success('角色已更新')
    } else {
      await roleApi.create({ ...form })
      ElMessage.success('角色已创建，请继续为其配置权限')
    }
    dialogVisible.value = false
    load()
  } finally { submitting.value = false }
}

async function openPermissions(row: SysRoleVO) {
  permTarget.value = row
  permVisible.value = true
  if (!permissions.value.length) await loadPermissions()
  checkedIds.value = [...(row.permissionIds || [])]
}
async function savePermissions() {
  if (!permTarget.value) return
  permSubmitting.value = true
  try {
    await roleApi.assignPermissions(permTarget.value.id, checkedIds.value)
    ElMessage.success('权限已保存')
    permVisible.value = false
    load()
  } finally { permSubmitting.value = false }
}

async function remove(row: SysRoleVO) {
  const ok = await confirmAction(`确认删除角色「${row.roleName}」？`, {
    title: '警告', confirmText: '删除', danger: true
  })
  if (!ok) return
  await roleApi.remove(row.id)
  ElMessage.success('角色已删除')
  load()
}

onMounted(async () => {
  await Promise.all([load(), loadPermissions()])
})
</script>

<style scoped>
.perm-groups { display: flex; flex-direction: column; gap: 12px; max-height: 60vh; overflow-y: auto; }
.perm-group { border: 1px solid var(--mqa-border); border-radius: 6px; padding: 10px 14px; }
.perm-group-head { display: flex; align-items: center; justify-content: space-between; margin-bottom: 6px; }
.perm-group-title { font-weight: 600; font-size: 14px; }
.perm-item { width: 46%; margin-right: 0; }
</style>
