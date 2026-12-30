<template>
  <div class="mqa-page">
    <PageHeader title="小程序用户" description="查看经微信登录进入小程序/H5 的用户（openid、昵称、头像、手机号、性别、地区、登录统计）；停用或删除会立即吊销该用户的 C 端登录令牌">
      <template #actions>
        <el-button :icon="Refresh" @click="load">刷新</el-button>
      </template>
    </PageHeader>

    <SearchForm :model="query" @search="search" @reset="reset">
      <el-form-item label="关键字">
        <el-input v-model="query.keyword" clearable placeholder="昵称 / openid / 手机号" style="width: 220px" @keyup.enter="search" />
      </el-form-item>
      <el-form-item label="平台">
        <el-select v-model="query.platform" clearable placeholder="全部平台" style="width: 150px" @change="search">
          <el-option label="微信小程序" value="mp-weixin" />
          <el-option label="H5 预览" value="h5" />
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
                   empty-text="暂无小程序用户" @change="load">
      <template #toolbar>
        <span class="mqa-muted">共 <b>{{ total }}</b> 位小程序用户；仅保存微信公开资料（昵称/头像/性别/地区）与用户主动授权的手机号，不保存微信 session_key 或患者敏感信息</span>
      </template>
      <el-table-column label="头像" width="70" align="center">
        <template #default="{ row }">
          <el-avatar :size="32" :src="avatarUrl(row.avatarUrl)">{{ (row.nickname || '?').slice(0, 1) }}</el-avatar>
        </template>
      </el-table-column>
      <el-table-column prop="nickname" label="昵称" min-width="130" show-overflow-tooltip>
        <template #default="{ row }">{{ row.nickname || '微信用户' }}</template>
      </el-table-column>
      <el-table-column label="openid" min-width="200" show-overflow-tooltip>
        <template #default="{ row }"><span class="mqa-mono">{{ row.openid }}</span></template>
      </el-table-column>
      <el-table-column label="手机号" width="130">
        <template #default="{ row }">{{ row.phone || '—' }}</template>
      </el-table-column>
      <el-table-column label="性别" width="70" align="center">
        <template #default="{ row }">{{ genderText(row.gender) }}</template>
      </el-table-column>
      <el-table-column label="地区" width="130" show-overflow-tooltip>
        <template #default="{ row }">{{ [row.province, row.city].filter(Boolean).join(' ') || '—' }}</template>
      </el-table-column>
      <el-table-column label="平台" width="100" align="center">
        <template #default="{ row }">
          <el-tag size="small" :type="row.platform === 'h5' ? 'info' : 'success'" effect="plain">
            {{ row.platform === 'h5' ? 'H5' : '小程序' }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column label="状态" width="80" align="center">
        <template #default="{ row }"><StatusTag group="enable" :value="row.status" /></template>
      </el-table-column>
      <el-table-column prop="loginCount" label="登录次数" width="90" align="center" />
      <el-table-column prop="lastLoginTime" label="最近登录" width="165" />
      <el-table-column prop="createTime" label="注册时间" width="165" />
      <el-table-column label="操作" width="200" fixed="right">
        <template #default="{ row }">
          <el-button link type="primary" size="small" @click="openDetail(row)">详情</el-button>
          <el-button link :type="row.status === 'ENABLED' ? 'danger' : 'success'" size="small" @click="toggleStatus(row)">
            {{ row.status === 'ENABLED' ? '停用' : '启用' }}
          </el-button>
          <el-button link type="danger" size="small" @click="remove(row)">删除</el-button>
        </template>
      </el-table-column>
    </DataTableCard>

    <el-dialog v-model="detailVisible" title="小程序用户详情" width="560px">
      <el-descriptions v-if="detail" :column="1" border size="small">
        <el-descriptions-item label="用户 ID">{{ detail.id }}</el-descriptions-item>
        <el-descriptions-item label="昵称">{{ detail.nickname || '微信用户' }}</el-descriptions-item>
        <el-descriptions-item label="头像">
          <el-avatar v-if="detail.avatarUrl" :size="48" :src="avatarUrl(detail.avatarUrl)" />
          <span v-else>—</span>
        </el-descriptions-item>
        <el-descriptions-item label="openid"><span class="mqa-mono">{{ detail.openid }}</span></el-descriptions-item>
        <el-descriptions-item label="unionid"><span class="mqa-mono">{{ detail.unionid || '—' }}</span></el-descriptions-item>
        <el-descriptions-item label="手机号">{{ detail.phone || '—' }}</el-descriptions-item>
        <el-descriptions-item label="性别">{{ genderText(detail.gender) }}</el-descriptions-item>
        <el-descriptions-item label="地区">{{ [detail.province, detail.city].filter(Boolean).join(' ') || '—' }}</el-descriptions-item>
        <el-descriptions-item label="平台">{{ detail.platform }}</el-descriptions-item>
        <el-descriptions-item label="状态">{{ detail.status === 'ENABLED' ? '正常' : '停用' }}</el-descriptions-item>
        <el-descriptions-item label="登录次数">{{ detail.loginCount }}</el-descriptions-item>
        <el-descriptions-item label="最近登录">{{ detail.lastLoginTime || '—' }}</el-descriptions-item>
        <el-descriptions-item label="注册时间">{{ detail.createTime }}</el-descriptions-item>
        <el-descriptions-item label="更新时间">{{ detail.updateTime || '—' }}</el-descriptions-item>
      </el-descriptions>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { ref } from 'vue'
import { ElMessage } from 'element-plus'
import { Refresh } from '@element-plus/icons-vue'
import PageHeader from '@/components/PageHeader.vue'
import SearchForm from '@/components/SearchForm.vue'
import DataTableCard from '@/components/DataTableCard.vue'
import StatusTag from '@/components/StatusTag.vue'
import { miniUserApi } from '@/api/miniUser'
import { usePagedList } from '@/composables/usePagedList'
import { ENABLE_OPTIONS } from '@/utils/constants'
import { confirmAction } from '@/utils/confirm'
import type { MiniUserVO } from '@/types/models'

const { loading, rows, total, query, load, search, reset } = usePagedList<MiniUserVO, {
  pageNum: number
  pageSize: number
  keyword: string
  status: string
  platform: string
}>({
  fetcher: (params) => miniUserApi.page(params),
  initialQuery: { pageNum: 1, pageSize: 20, keyword: '', status: '', platform: '' }
})

const detailVisible = ref(false)
const detail = ref<MiniUserVO | null>(null)

function genderText(gender?: number): string {
  if (gender === 1) return '男'
  if (gender === 2) return '女'
  return '未知'
}

/** 头像地址：服务端托管的 /api/v1/mini/user/avatar/... 走管理端 /api 代理，其余（外链）原样展示 */
function avatarUrl(url?: string): string {
  if (!url) return ''
  if (/^(https?:)?\/\//i.test(url) || url.startsWith('data:')) return url
  return url
}

async function openDetail(row: MiniUserVO) {
  try {
    detail.value = await miniUserApi.detail(row.id)
  } catch {
    detail.value = row
  }
  detailVisible.value = true
}

async function toggleStatus(row: MiniUserVO) {
  const next = row.status === 'ENABLED' ? 'DISABLED' : 'ENABLED'
  const action = next === 'DISABLED' ? '停用' : '启用'
  const ok = await confirmAction(
    next === 'DISABLED'
      ? `确认停用小程序用户「${row.nickname || row.openid}」？停用后其登录令牌立即失效，无法访问用户资料接口。`
      : `确认启用小程序用户「${row.nickname || row.openid}」？`
  )
  if (!ok) return
  await miniUserApi.updateStatus(row.id, next)
  ElMessage.success(`已${action}`)
  load()
}

async function remove(row: MiniUserVO) {
  const ok = await confirmAction(
    `确认删除小程序用户「${row.nickname || row.openid}」？删除后该用户需重新登录并会创建新账号，操作不可恢复。`,
    { title: '警告', confirmText: '删除', danger: true }
  )
  if (!ok) return
  await miniUserApi.remove(row.id)
  ElMessage.success('用户已删除')
  load()
}
</script>
