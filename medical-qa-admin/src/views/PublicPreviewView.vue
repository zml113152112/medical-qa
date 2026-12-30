<template>
  <div class="mqa-page">
    <PageHeader title="C 端预览" description="以小程序百科的视角调用免认证只读接口，验证白名单过滤：草稿、驳回、下线、过期、停用内容一律不可见">
      <template #actions><el-button :icon="Refresh" @click="loadCategories">刷新分类</el-button></template>
    </PageHeader>

    <el-row :gutter="16">
      <el-col :xs="24" :md="8">
        <div class="mqa-card mqa-table-card">
          <h3 class="mqa-section-title">小程序分类（/knowledge/public/categories）</h3>
          <el-form inline style="margin-bottom: 12px">
            <el-select v-model="categoryType" clearable placeholder="全部类型" style="width: 160px" @change="loadCategories">
              <el-option v-for="t in CATEGORY_TYPES" :key="t.value" :label="t.label" :value="t.value" />
            </el-select>
          </el-form>
          <el-tree :data="categoryTree" :props="{ label: 'categoryName', children: 'children' }" default-expand-all
                   empty-text="暂无启用分类" @node-click="onCategoryClick">
            <template #default="{ data }">
              <span>{{ data.categoryName }}</span>
              <el-tag size="small" effect="plain" style="margin-left: 8px">{{ data.documentCount }} 篇</el-tag>
            </template>
          </el-tree>
        </div>
      </el-col>
      <el-col :xs="24" :md="16">
        <div class="mqa-card mqa-table-card">
          <h3 class="mqa-section-title">知识搜索（/knowledge/public/search）</h3>
          <el-form inline @submit.prevent>
            <el-input v-model="keyword" placeholder="输入关键词搜索已发布知识" clearable style="width: 280px"
                      @keyup.enter="search" />
            <el-button type="primary" :icon="Search" :loading="loading" @click="search">搜索</el-button>
            <el-button @click="keyword = ''; results = []; total = 0">清空</el-button>
          </el-form>
          <el-table :data="results" border stripe size="small" empty-text="输入关键词搜索；无结果说明白名单中暂无匹配内容"
                    v-loading="loading" style="margin-top: 12px">
            <el-table-column prop="documentTitle" label="文档" min-width="180" show-overflow-tooltip />
            <el-table-column prop="chunkTitle" label="切片标题" min-width="150" show-overflow-tooltip />
            <el-table-column prop="contentPreview" label="命中摘要" min-width="260" show-overflow-tooltip />
            <el-table-column prop="sectionPath" label="章节" width="140" show-overflow-tooltip />
            <el-table-column prop="sourcePage" label="页码" width="80" />
            <el-table-column prop="publisher" label="发布机构" width="140" show-overflow-tooltip />
            <el-table-column label="操作" width="90" fixed="right">
              <template #default="{ row }">
                <el-button link type="primary" size="small" @click="openDocument(row.documentId)">详情</el-button>
              </template>
            </el-table-column>
          </el-table>
          <div class="mqa-pager">
            <el-pagination v-model:current-page="pageNum" :page-size="pageSize" :total="total"
                           layout="total, prev, pager, next" @current-change="search" />
          </div>
          <div v-if="disclaimer" class="mqa-hint" style="margin-top: 12px">科普声明：{{ disclaimer }}</div>
        </div>
      </el-col>
    </el-row>

    <el-dialog v-model="docVisible" :title="publicDoc.title || 'C 端文档详情'" width="760px">
      <el-descriptions :column="2" border size="small">
        <el-descriptions-item label="来源">{{ publicDoc.source || '-' }}</el-descriptions-item>
        <el-descriptions-item label="发布机构">{{ publicDoc.publisher || '-' }}</el-descriptions-item>
        <el-descriptions-item label="版本">{{ publicDoc.version || '-' }}</el-descriptions-item>
        <el-descriptions-item label="有效期">{{ publicDoc.effectiveDate || '-' }} ~ {{ publicDoc.expireDate || '长期' }}</el-descriptions-item>
      </el-descriptions>
      <div class="mqa-hint" style="margin: 12px 0">{{ publicDoc.disclaimer }}</div>
      <el-collapse>
        <el-collapse-item v-for="c in publicDoc.chunks || []" :key="c.id"
                          :title="`#${c.chunkIndex} ${c.title || ''}（${c.sectionPath || '正文'} · ${c.sourcePage || '-'}）`">
          <div class="mqa-pre">{{ c.content }}</div>
        </el-collapse-item>
      </el-collapse>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { Search, Refresh } from '@element-plus/icons-vue'
import PageHeader from '@/components/PageHeader.vue'
import { publicKnowledgeApi } from '@/api/publicKnowledge'
import { CATEGORY_TYPES } from '@/utils/constants'
import type { CategoryNode, PublicSearchItem } from '@/types/models'

const loading = ref(false)
const categoryType = ref('')
const categoryTree = ref<CategoryNode[]>([])
const keyword = ref('')
const pageNum = ref(1)
const pageSize = 20
const results = ref<PublicSearchItem[]>([])
const total = ref(0)
const disclaimer = ref('')
const docVisible = ref(false)
const publicDoc = reactive<Record<string, any>>({})

async function loadCategories() {
  categoryTree.value = await publicKnowledgeApi.categories(categoryType.value ? { categoryType: categoryType.value } : {})
}
async function search() {
  if (!keyword.value.trim()) { results.value = []; total.value = 0; disclaimer.value = ''; return }
  loading.value = true
  try {
    const data = await publicKnowledgeApi.search({
      keyword: keyword.value.trim(), categoryType: categoryType.value || undefined,
      pageNum: pageNum.value, pageSize
    })
    results.value = data.records || []
    total.value = Number(data.total || 0)
    disclaimer.value = results.value[0]?.disclaimer || ''
  } finally { loading.value = false }
}
function onCategoryClick(node: CategoryNode) {
  // 分类点击仅作提示，搜索仍按关键词走白名单视图
  if (node.categoryName && !keyword.value) keyword.value = node.categoryName
}
async function openDocument(id: string | number) {
  const doc = await publicKnowledgeApi.document(id)
  Object.assign(publicDoc, doc)
  docVisible.value = true
}
onMounted(loadCategories)
</script>
