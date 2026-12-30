<template>
  <div class="mqa-page">
    <PageHeader title="用户管理" description="管理后台登录账号：新建用户、分配角色、启用/停用、重置密码；停用、删除或重置密码会立即吊销该用户的登录令牌">
      <template #actions>
        <el-button :icon="Refresh" @click="load">刷新</el-button>
        <el-button type="primary" :icon="Plus" @click="openCreate">新建用户</el-button>
      </template>
    </PageHeader>

    <SearchForm :model="query" @search="search" @reset="reset">
      <el-form-item label="关键字">
        <el-input v-model="query.keyword" clearable placeholder="用户名 / 昵称" style="width: 210px" @keyup.enter="search" />
      </el-form-item>
      <el-form-item label="角色">
        <el-select v-model="query.roleCode" clearable placeholder="全部角色" style="width: 200px" @change="search">
          <el-option v-for="r in roles" :key="r.roleCode" :label="`${r.roleName}（${r.roleCode}）`" :value="r.roleCode" />
        </el-select>
      </el-form-item>
      <el-form-item label="状态">
        <el-select v-model="query.status" clearable placeholder="全部状态" style="width: 130px" @change="search">
          <el-option v-for="o in ENABLE_OPTIONS" :key="o.value" :label="o.label" :value="o.value" />
        </el-select>
      </el-form-item>
    </SearchForm>

    <DataTableCard :data="rows" :loading="loading" :total="total"
                   v-model:page-num="query.pageNum" v-model:page-size="query.pageSize"
                   empty-text="暂无用户" @change="load">
      <template #toolbar>
        <span class="mqa-muted">共 <b>{{ total }}</b> 个账号；当前内置角色：ADMIN 管理员 / REVIEWER 医学审核员 / AI_REVIEWER AI 智能审核员 / USER 小程序用户</span>
      </template>
      <el-table-column prop="username" label="用户名" min-width="140" show-overflow-tooltip />
      <el-table-column prop="nickname" label="昵称" min-width="140" show-overflow-tooltip />
      <el-table-column label="角色" width="190">
        <template #default="{ row }">
          <el-tag size="small" :type="roleTagType(row.roleCode)" effect="plain">
            {{ row.roleName || row.roleCode }}
          </el-tag>
          <span class="mqa-muted" style="margin-left: 6px">{{ row.roleCode }}</span>
        </template>
      </el-table-column>
      <el-table-column label="状态" width="90" align="center">
        <template #default="{ row }"><StatusTag group="enable" :value="row.status" /></template>
      </el-table-column>
      <el-table-column prop="lastLoginTime" label="最近登录" width="170" />
      <el-table-column prop="createTime" label="创建时间" width="170" />
      <el-table-column label="操作" width="250" fixed="right">
        <template #default="{ row }">
          <el-button link type="primary" size="small" @click="openEdit(row)">编辑</el-button>
          <el-button link type="warning" size="small" @click="openResetPassword(row)">重置密码</el-button>
          <el-button link :type="row.status === 'ENABLED' ? 'danger' : 'success'" size="small" @click="toggleStatus(row)">
            {{ row.status === 'ENABLED' ? '停用' : '启用' }}
          </el-button>
          <el-button link type="danger" size="small" @click="remove(row)">删除</el-button>
        </template>
      </el-table-column>
    </DataTableCard>

    <FormDialog v-model="dialogVisible" :title="editing ? '编辑用户' : '新建用户'" width="520px"
                :loading="submitting" @confirm="submit">
      <el-form ref="formRef" :model="form" :rules="rules" label-width="90px">
        <el-form-item label="用户名" prop="username">
          <el-input v-model="form.username" :disabled="Boolean(editing)" placeholder="如：ai_reviewer（字母开头，3~50 位）" maxlength="50" />
        </el-form-item>
        <el-form-item label="昵称" prop="nickname">
          <el-input v-model="form.nickname" placeholder="展示名称，如：AI 智能审核" maxlength="64" />
        </el-form-item>
        <el-form-item v-if="!editing" label="初始密码" prop="password">
          <el-input v-model="form.password" type="password" show-password placeholder="8~64 位，至少包含字母与数字" maxlength="64" />
        </el-form-item>
        <el-form-item label="角色" prop="roleCode">
          <el-select v-model="form.roleCode" placeholder="请选择角色" style="width: 100%">
            <el-option v-for="r in roles" :key="r.roleCode" :label="`${r.roleName}（${r.roleCode}）`" :value="r.roleCode" />
          </el-select>
        </el-form-item>
        <el-form-item label="状态" prop="status">
          <el-radio-group v-model="form.status">
            <el-radio v-for="o in ENABLE_OPTIONS" :key="o.value" :value="o.value">{{ o.label }}</el-radio>
          </el-radio-group>
        </el-form-item>
      </el-form>
      <template #hint>AI 审核专用账号请选择 <b>AI_REVIEWER（AI 智能审核员）</b> 角色：可查看知识库并提交审核结论，不可发布/修改/删除知识内容。</template>
    </FormDialog>

    <FormDialog v-model="pwdVisible" title="重置密码" width="460px"
                :loading="submitting" confirm-text="确认重置" @confirm="submitResetPassword">
      <el-form ref="pwdFormRef" :model="pwdForm" :rules="pwdRules" label-width="90px">
        <el-form-item label="账号"><b>{{ pwdTarget?.username }}</b></el-form-item>
        <el-form-item label="新密码" prop="password">
          <el-input v-model="pwdForm.password" type="password" show-password placeholder="8~64 位" maxlength="64" />
        </el-form-item>
      </el-form>
      <template #hint>保存后该账号所有已登录的会话立即失效，需使用新密码重新登录。</template>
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
import { userApi, roleApi } from '@/api/rbac'
import { usePagedList } from '@/composables/usePagedList'
import { ENABLE_OPTIONS, ROLE_TAG_TYPE } from '@/utils/constants'
import { confirmAction } from '@/utils/confirm'
import type { SysUserVO, SysRoleVO } from '@/types/models'

const { loading, rows, total, query, load, search, reset } = usePagedList<SysUserVO, {
  pageNum: number
  pageSize: number
  keyword: string
  roleCode: string
  status: string
}>({
  fetcher: (params) => userApi.page(params),
  initialQuery: { pageNum: 1, pageSize: 20, keyword: '', roleCode: '', status: '' }
})

const roles = ref<SysRoleVO[]>([])
const submitting = ref(false)

const dialogVisible = ref(false)
const editing = ref<SysUserVO | null>(null)
const formRef = ref<FormInstance>()
const form = reactive({ username: '', nickname: '', password: '', roleCode: '', status: 'ENABLED' })
const rules: FormRules = {
  username: [
    { required: true, message: '请输入用户名', trigger: 'blur' },
    { pattern: /^[A-Za-z][A-Za-z0-9_.-]{2,49}$/, message: '需以字母开头，长度 3~50，仅支持字母、数字、_ . -', trigger: 'blur' }
  ],
  password: [
    { required: true, message: '请输入初始密码', trigger: 'blur' },
    { min: 8, max: 64, message: '密码长度需为 8~64 位', trigger: 'blur' }
  ],
  roleCode: [{ required: true, message: '请选择角色', trigger: 'change' }]
}

const pwdVisible = ref(false)
const pwdTarget = ref<SysUserVO | null>(null)
const pwdFormRef = ref<FormInstance>()
const pwdForm = reactive({ password: '' })
const pwdRules: FormRules = {
  password: [
    { required: true, message: '请输入新密码', trigger: 'blur' },
    { min: 8, max: 64, message: '密码长度需为 8~64 位', trigger: 'blur' }
  ]
}

function roleTagType(code?: string) {
  return ROLE_TAG_TYPE[code || ''] || 'primary'
}

async function loadRoles() {
  try { roles.value = await roleApi.list() } catch { /* request 拦截器已提示 */ }
}

function openCreate() {
  editing.value = null
  Object.assign(form, { username: '', nickname: '', password: '', roleCode: '', status: 'ENABLED' })
  dialogVisible.value = true
  formRef.value?.clearValidate()
}
function openEdit(row: SysUserVO) {
  editing.value = row
  Object.assign(form, {
    username: row.username || '',
    nickname: row.nickname || '',
    password: '',
    roleCode: row.roleCode || '',
    status: row.status || 'ENABLED'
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
      await userApi.update(editing.value.id, {
        nickname: form.nickname,
        roleCode: form.roleCode,
        status: form.status
      })
      ElMessage.success('用户已更新')
    } else {
      await userApi.create({ ...form })
      ElMessage.success('用户已创建')
    }
    dialogVisible.value = false
    load()
  } finally { submitting.value = false }
}

function openResetPassword(row: SysUserVO) {
  pwdTarget.value = row
  pwdForm.password = ''
  pwdVisible.value = true
  pwdFormRef.value?.clearValidate()
}
async function submitResetPassword() {
  const valid = await pwdFormRef.value?.validate().catch(() => false) ?? false
  if (!valid) return
  submitting.value = true
  try {
    await userApi.resetPassword(pwdTarget.value!.id, pwdForm.password)
    ElMessage.success('密码已重置，该账号原登录令牌已失效')
    pwdVisible.value = false
  } finally { submitting.value = false }
}

async function toggleStatus(row: SysUserVO) {
  const next = row.status === 'ENABLED' ? 'DISABLED' : 'ENABLED'
  const action = next === 'DISABLED' ? '停用' : '启用'
  if (!(await confirmAction(`确认${action}账号「${row.username}」？`))) return
  await userApi.updateStatus(row.id, next)
  ElMessage.success(`已${action}`)
  load()
}

async function remove(row: SysUserVO) {
  const ok = await confirmAction(`确认删除账号「${row.username}」？删除后不可恢复。`, {
    title: '警告', confirmText: '删除', danger: true
  })
  if (!ok) return
  await userApi.remove(row.id)
  ElMessage.success('用户已删除')
  load()
}

onMounted(loadRoles)
</script>
