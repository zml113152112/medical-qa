<template>
  <div class="mqa-page">
    <PageHeader title="Token 统计" description="AI 问答 Token 消耗趋势与文本 Token 估算（数据来自 /system/token/usage 与 /system/token/count）">
      <template #actions>
        <el-select v-model="days" style="width: 130px" @change="load">
          <el-option :value="7" label="近 7 天" />
          <el-option :value="30" label="近 30 天" />
          <el-option :value="90" label="近 90 天" />
        </el-select>
        <el-button :icon="Refresh" @click="load">刷新</el-button>
      </template>
    </PageHeader>

    <el-alert :type="usage.estimated ? 'info' : 'success'" :closable="false" show-icon style="margin-bottom: 12px"
              :title="`统计口径：${usage.rule || '按消息正文估算 Token'}`" />
    <div class="usage-source" v-if="usage.totalTokens">
      真实用量 {{ formatNumber(usage.realTokenCount) }} Token · 估算补齐 {{ formatNumber(usage.estimatedTokenCount) }} Token
    </div>

    <div v-loading="loading" class="mqa-stat-grid">
      <StatCard tone="primary" :label="`总 Token（近 ${usage.days} 天）`" :value="formatNumber(usage.totalTokens)" />
      <StatCard label="Prompt Token（提问）" :value="formatNumber(usage.promptTokens)" />
      <StatCard tone="success" label="Completion Token（回答）" :value="formatNumber(usage.completionTokens)" />
      <StatCard tone="warning" label="问答次数" :value="formatNumber(usage.qaCount)" />
      <StatCard label="会话数" :value="formatNumber(usage.sessionCount)" />
    </div>

    <div class="mqa-card mqa-table-card" style="margin-top: 16px">
      <h3 class="mqa-section-title">每日消耗（{{ usage.startDate }} ~ {{ usage.endDate }}）</h3>
      <el-table :data="usage.daily || []" size="small" empty-text="暂无问答数据">
        <el-table-column prop="date" label="日期" width="120" />
        <el-table-column prop="promptTokens" label="提问 Token" width="130" align="right">
          <template #default="{ row }">{{ formatNumber(row.promptTokens) }}</template>
        </el-table-column>
        <el-table-column prop="completionTokens" label="回答 Token" width="130" align="right">
          <template #default="{ row }">{{ formatNumber(row.completionTokens) }}</template>
        </el-table-column>
        <el-table-column prop="totalTokens" label="合计 Token" width="130" align="right">
          <template #default="{ row }">{{ formatNumber(row.totalTokens) }}</template>
        </el-table-column>
        <el-table-column prop="qaCount" label="问答次数" width="100" align="right" />
        <el-table-column label="当日占比" min-width="160">
          <template #default="{ row }">
            <el-progress :percentage="percent(row.totalTokens, maxDaily)" :show-text="false" :stroke-width="10" />
          </template>
        </el-table-column>
      </el-table>
    </div>

    <el-row :gutter="16" style="margin-top: 16px">
      <el-col :xs="24" :md="14">
        <div class="mqa-card">
          <h3 class="mqa-section-title">Token 计算器</h3>
          <el-input v-model="calcText" type="textarea" :rows="7" maxlength="100000" show-word-limit
                    placeholder="粘贴需要估算的文本（问题、Prompt 或回答正文）" />
          <div class="calc-bar">
            <el-input v-model="calcModel" placeholder="目标模型（可选，仅回显）" style="width: 220px" maxlength="128" />
            <div class="mqa-flex">
              <el-button type="primary" :icon="Coin" :loading="calcLoading" @click="runCount">计算 Token</el-button>
              <el-button @click="resetCalc">清空</el-button>
            </div>
          </div>
        </div>
      </el-col>
      <el-col :xs="24" :md="10">
        <div class="mqa-card">
          <h3 class="mqa-section-title">估算结果</h3>
          <template v-if="calcResult">
            <div class="calc-total">
              <span class="calc-total-num">{{ formatNumber(calcResult.estimatedTokens) }}</span>
              <span class="calc-total-unit">Token（估算）</span>
            </div>
            <el-descriptions :column="1" size="small" border>
              <el-descriptions-item label="原文长度">{{ formatNumber(calcResult.textLength) }} 字符</el-descriptions-item>
              <el-descriptions-item label="Unicode 字符数">{{ formatNumber(calcResult.characters) }}</el-descriptions-item>
              <el-descriptions-item label="中文/日韩/全角字符">{{ formatNumber(calcResult.cjkCharacters) }}（1 字≈1 Token）</el-descriptions-item>
              <el-descriptions-item label="英文/数字/半角符号">{{ formatNumber(calcResult.otherCharacters) }}（4 字符≈1 Token）</el-descriptions-item>
              <el-descriptions-item v-if="calcResult.model" label="目标模型">{{ calcResult.model }}</el-descriptions-item>
            </el-descriptions>
            <p class="calc-rule">{{ calcResult.rule }}</p>
          </template>
          <el-empty v-else description="输入文本后点击「计算 Token」查看估算结果" :image-size="70" />
        </div>
      </el-col>
    </el-row>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { Refresh, Coin } from '@element-plus/icons-vue'
import PageHeader from '@/components/PageHeader.vue'
import StatCard from '@/components/StatCard.vue'
import { tokenApi } from '@/api/token'
import { formatNumber, percent } from '@/utils/format'
import type { TokenCountVO, TokenUsageVO } from '@/types/models'

const days = ref(7)
const loading = ref(false)
const usage = reactive<TokenUsageVO>({
  days: 7, startDate: '', endDate: '', estimated: true, rule: '',
  promptTokens: 0, completionTokens: 0, totalTokens: 0, qaCount: 0, sessionCount: 0,
  realTokenCount: 0, estimatedTokenCount: 0, daily: []
})

const calcText = ref('')
const calcModel = ref('')
const calcLoading = ref(false)
const calcResult = ref<TokenCountVO | null>(null)

const maxDaily = computed(() => {
  const nums = (usage.daily || []).map((d) => Number(d.totalTokens) || 0)
  return Math.max(1, ...nums)
})

async function load() {
  loading.value = true
  try {
    const data = await tokenApi.usage(days.value)
    Object.assign(usage, data, { daily: data?.daily || [] })
  } finally {
    loading.value = false
  }
}

async function runCount() {
  if (!calcText.value.trim()) {
    ElMessage.warning('请输入需要计算的文本')
    return
  }
  calcLoading.value = true
  try {
    calcResult.value = await tokenApi.count(calcText.value, calcModel.value || undefined)
  } finally {
    calcLoading.value = false
  }
}

function resetCalc() {
  calcText.value = ''
  calcModel.value = ''
  calcResult.value = null
}

onMounted(load)
</script>

<style scoped>
.usage-source {
  font-size: 12px;
  color: #6b7c8f;
  margin: -4px 0 12px 2px;
}
.calc-bar {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 12px;
  margin-top: 12px;
  flex-wrap: wrap;
}
.calc-total {
  display: flex;
  align-items: baseline;
  gap: 8px;
  margin-bottom: 14px;
}
.calc-total-num {
  font-size: 34px;
  font-weight: 700;
  color: var(--el-color-primary);
  line-height: 1;
}
.calc-total-unit {
  font-size: 13px;
  color: #6b7c8f;
}
.calc-rule {
  margin: 12px 0 0;
  font-size: 12px;
  line-height: 1.7;
  color: #8a97a6;
}
</style>
