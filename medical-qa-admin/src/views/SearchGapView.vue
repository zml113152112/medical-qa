<template>
  <div class="mqa-page">
    <PageHeader title="搜索空白与采集建议" description="聚合 ES 中的用户搜索事件（含零命中/低命中），为后台补充知识提供采集方向">
      <template #actions><el-button :icon="Refresh" :loading="loading" @click="load">刷新</el-button></template>
    </PageHeader>

    <el-alert type="info" :closable="false" show-icon class="mqa-gap-tip">
      搜索事件仅写入 ES 独立索引 <code>medical_search_event-*</code>，不落 PostgreSQL、不进入公开检索别名。
      「生成采集草稿」仅写入待审阅目录，需人工补全权威资料后移入投稿箱并走审核发布流程，不会自动采集或发布。
    </el-alert>

    <div class="mqa-toolbar">
      <span class="mqa-muted">统计窗口</span>
      <el-radio-group v-model="days" @change="load">
        <el-radio-button :value="7">近 7 天</el-radio-button>
        <el-radio-button :value="30">近 30 天</el-radio-button>
        <el-radio-button :value="90">近 90 天</el-radio-button>
      </el-radio-group>
      <span class="mqa-muted">最少出现</span>
      <el-input-number v-model="minCount" :min="1" :max="99" size="small" @change="load" />
      <span class="mqa-muted">次</span>
      <el-radio-group v-model="activeTab" class="mqa-gap-tabs">
        <el-radio-button value="zero">零命中词</el-radio-button>
        <el-radio-button value="low">低命中词（1~2 条）</el-radio-button>
      </el-radio-group>
    </div>

    <div class="mqa-stat-grid">
      <StatCard label="窗口内搜索总量" :value="stats.totalSearches" />
      <StatCard label="零命中搜索" :value="stats.zeroHitSearches" :tone="stats.zeroHitSearches > 0 ? 'warning' : 'success'" />
      <StatCard label="低命中搜索" :value="stats.lowHitSearches" />
      <StatCard label="零命中率" :value="zeroRate" />
    </div>

    <DataTableCard :data="words" :loading="loading" :total="words.length" :show-pager="false"
                   empty-text="该窗口暂无零命中/低命中搜索词">
      <template #toolbar><span class="mqa-muted">{{ activeTab === 'zero' ? '零命中' : '低命中' }}关键词 Top {{ words.length }}</span></template>
      <el-table-column prop="keyword" label="搜索关键词" min-width="220" show-overflow-tooltip />
      <el-table-column prop="count" label="出现次数" width="110" sortable />
      <el-table-column label="来源" width="180">
        <template #default="{ row }">
          <el-tag v-for="s in row.sources || []" :key="s" size="small" class="mqa-gap-tag">{{ s }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column prop="firstSeen" label="首次出现" width="175" />
      <el-table-column prop="lastSeen" label="最近出现" width="175" />
      <el-table-column label="操作" width="170">
        <template #default="{ row }">
          <el-button type="primary" link :loading="drafting === row.keyword" @click="createDraft(row.keyword)">
            生成采集草稿
          </el-button>
        </template>
      </el-table-column>
    </DataTableCard>

    <el-dialog v-model="draftVisible" title="采集建议草稿已生成" width="560px">
      <p>关键词：<strong>{{ draftResult.keyword }}</strong></p>
      <p class="mqa-muted">{{ draftResult.hint }}</p>
      <pre class="mqa-hint mqa-pre mqa-mono">{{ draftResult.file }}</pre>
      <template #footer><el-button type="primary" @click="draftVisible = false">知道了</el-button></template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { Refresh } from '@element-plus/icons-vue'
import PageHeader from '@/components/PageHeader.vue'
import StatCard from '@/components/StatCard.vue'
import DataTableCard from '@/components/DataTableCard.vue'
import { eventAnalyticsApi } from '@/api/eventAnalytics'
import type { SearchGapVO, SearchGapWordVO } from '@/types/models'

const days = ref(7)
const minCount = ref(2)
const activeTab = ref<'zero' | 'low'>('zero')
const loading = ref(false)
const drafting = ref('')
const draftVisible = ref(false)
const draftResult = ref({ keyword: '', file: '', hint: '' })
const stats = ref<SearchGapVO>({
  days: 7, totalSearches: 0, zeroHitSearches: 0, lowHitSearches: 0,
  zeroHitWords: [], lowHitWords: []
})

const words = computed<SearchGapWordVO[]>(() =>
  activeTab.value === 'zero' ? stats.value.zeroHitWords || [] : stats.value.lowHitWords || []
)
const zeroRate = computed(() => stats.value.totalSearches
  ? `${((stats.value.zeroHitSearches / stats.value.totalSearches) * 100).toFixed(1)}%` : '0.0%')

async function load() {
  loading.value = true
  try {
    stats.value = await eventAnalyticsApi.searchGaps({ days: days.value, minCount: minCount.value, size: 50 })
  } catch {
    // request 拦截器已提示
  } finally {
    loading.value = false
  }
}

async function createDraft(keyword: string) {
  drafting.value = keyword
  try {
    const res = await eventAnalyticsApi.createDraft({ keyword })
    draftResult.value = res
    draftVisible.value = true
    ElMessage.success('采集建议草稿已生成，待人工审阅')
  } catch {
    // request 拦截器已提示
  } finally {
    drafting.value = ''
  }
}

onMounted(load)
</script>

<style scoped>
.mqa-gap-tip { margin-bottom: 16px; }
.mqa-gap-tip code { font-family: monospace; }
.mqa-gap-tabs { margin-left: auto; }
.mqa-gap-tag { margin-right: 6px; }
</style>
