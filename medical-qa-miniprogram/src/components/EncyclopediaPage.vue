<template>
  <view class="page">
    <view class="intro card">
      <text class="intro-title">{{ title }}</text>
      <text class="intro-text">{{ description }}</text>
      <text v-if="warning" class="intro-warn">{{ warning }}</text>
      <text v-if="fallback" class="fallback-tip">{{ fallbackNotice }}</text>
    </view>

    <scroll-view v-if="alwaysShowTabs || categories.length > 1" class="tabs" scroll-x>
      <view
        v-for="c in categories"
        :key="c.id"
        class="tab"
        :class="active === c.id ? 'tab-active' : ''"
        @tap="switchCategory(c.id)"
      >{{ c.categoryName }}<text v-if="c.documentCount">（{{ c.documentCount }}）</text></view>
    </scroll-view>

    <state-view :state="state" :loading-text="loadingText" :empty-text="emptyText" @retry="loadData" />

    <knowledge-card
      v-for="card in visibleCards"
      :key="card.item.id"
      :item="card.item"
      :tag="card.tag"
      :brief="card.brief"
      :fields="card.fields"
      :source-text="card.sourceText"
      :doc-id="card.docId"
      :favorited="!!favoriteIds[card.docId]"
      :fallback="fallback"
      @favorite="onFavorite"
    />

    <view class="more card" @tap="goSearch">{{ moreText }}</view>
    <view class="disclaimer">{{ disclaimer }}</view>
  </view>
</template>

<script>
import KnowledgeCard from './KnowledgeCard.vue'
import StateView from './StateView.vue'
import { loadEncyclopedia } from '../services/knowledge'
import { DISCLAIMER, FALLBACK_NOTICE } from '../utils/constants'
import { getFavorites, toggleFavorite } from '../utils/storage'

/**
 * 百科类页面共用体（疾病 / 药品 / 检查检验共用）。
 * 页面通过 encyclopediaConfig.js 的配置入参（v-bind）传入标题、导语、文案、离线示例数据与字段映射，
 * 本组件承载加载、分类切换、收藏、回退与检索跳转等全部共有逻辑。
 */
export default {
  name: 'EncyclopediaPage',
  components: { KnowledgeCard, StateView },
  props: {
    /** DISEASE / DRUG / EXAMINATION，对应后端 public/search 的 categoryType 与检索主题 */
    type: { type: String, required: true },
    title: { type: String, required: true },
    description: { type: String, default: '' },
    warning: { type: String, default: '' },
    loadingText: { type: String, default: '正在加载已审核知识…' },
    emptyText: { type: String, default: '该分类暂无已发布知识' },
    moreText: { type: String, default: '检索更多知识 ›' },
    contentLabel: { type: String, default: '知识内容摘要' },
    /** 仅有「全部」一个分类时是否仍展示分类栏 */
    alwaysShowTabs: { type: Boolean, default: false },
    fallbackCategories: { type: Array, default: () => [] },
    fallbackData: { type: Array, default: () => [] },
    /** 示例数据字段映射（仅字符串/对象/数组，保证小程序端 props 可序列化） */
    fallbackCategoryKey: { type: String, default: '' },
    fallbackTagKey: { type: String, default: '' },
    fallbackTagMap: { type: Object, default: () => ({}) },
    fallbackTagText: { type: String, default: '' },
    fallbackBriefKey: { type: String, default: '' },
    fallbackFields: { type: Array, default: () => [] }
  },
  data() {
    return {
      categories: [{ id: 'ALL', categoryName: '全部' }],
      active: 'ALL',
      cards: [],
      state: 'none',
      fallback: false,
      favoriteIds: {},
      disclaimer: DISCLAIMER,
      fallbackNotice: FALLBACK_NOTICE
    }
  },
  computed: {
    visibleCards() {
      return this.active === 'ALL'
        ? this.cards
        : this.cards.filter((c) => String(c.categoryId) === String(this.active))
    }
  },
  watch: {
    type() {
      this.loadData()
    }
  },
  mounted() {
    this.loadData()
  },
  methods: {
    async loadData() {
      this.state = 'loading'
      const res = await loadEncyclopedia(this.type)
      this.active = 'ALL'
      if (!res.fallback) {
        this.categories = [
          { id: 'ALL', categoryName: '全部' },
          ...res.categories.map((c) => ({ id: c.id, categoryName: c.categoryName, documentCount: c.documentCount }))
        ]
        const hasHits = res.hits.length > 0
        this.cards = hasHits ? res.hits.map((h) => this.toCard(h)) : this.fallbackCards()
        this.fallback = !hasHits
        this.state = 'none'
      } else {
        this.categories = [
          { id: 'ALL', categoryName: '全部' },
          ...this.fallbackCategories.map((c) => ({ id: c.code, categoryName: c.name }))
        ]
        this.cards = this.fallbackCards()
        this.fallback = true
        this.state = 'none'
      }
      this.refreshFav()
    },
    toCard(h) {
      return {
        categoryId: h.categoryId || '',
        docId: String(h.documentId || ''),
        item: { id: h.id, name: h.chunkTitle || h.documentTitle },
        tag: h.version || '已审核',
        brief: h.contentPreview || '',
        fields: [
          { label: this.contentLabel, value: h.contentPreview || '详见原文' },
          { label: '章节位置', value: h.sectionPath || h.sourcePage || '正文' },
          { label: '发布资料', value: h.documentTitle || '' }
        ],
        sourceText: `${h.documentTitle || ''}｜${h.publisher || ''}｜${h.version || ''}｜${h.sourcePage || ''}`,
        meta: { documentId: h.documentId, title: h.documentTitle, publisher: h.publisher, version: h.version }
      }
    },
    fallbackCards() {
      return this.fallbackData.map((d) => ({
        categoryId: (this.fallbackCategoryKey && d[this.fallbackCategoryKey]) || 'ALL',
        docId: '',
        item: { id: d.id, name: d.name },
        tag: this.resolveFallbackTag(d),
        brief: this.fallbackBriefKey ? (d[this.fallbackBriefKey] || '') : '',
        fields: this.fallbackFields.map((f) => ({ label: f.label, value: d[f.key] })),
        sourceText: `${d.source}｜${d.publisher}｜${d.version}｜${d.page}`,
        meta: null
      }))
    },
    resolveFallbackTag(d) {
      if (this.fallbackTagText) return this.fallbackTagText
      const raw = this.fallbackTagKey ? d[this.fallbackTagKey] : ''
      return (raw && this.fallbackTagMap[raw]) || raw || ''
    },
    refreshFav() {
      const map = {}
      for (const f of getFavorites()) map[String(f.documentId)] = true
      this.favoriteIds = map
    },
    onFavorite(docId) {
      const card = this.cards.find((c) => c.docId === String(docId))
      if (!card || !card.meta) return
      toggleFavorite(card.meta)
      this.refreshFav()
      uni.showToast({ title: this.favoriteIds[docId] ? '已收藏' : '已取消收藏', icon: 'none' })
    },
    switchCategory(id) {
      this.active = id
    },
    goSearch() {
      uni.navigateTo({ url: `/pages/search/search?type=${this.type}` })
    }
  }
}
</script>

<style scoped>
.page { padding: 24rpx; }
.intro { padding: 28rpx; }
.intro-title { display: block; font-size: 32rpx; font-weight: 600; }
.intro-text { display: block; font-size: 24rpx; color: var(--text-sub); line-height: 1.7; margin-top: 12rpx; }
.intro-warn { display: block; font-size: 23rpx; color: #b45309; background: #fff4e5; border-radius: 12rpx; padding: 16rpx; margin-top: 18rpx; line-height: 1.6; }
.fallback-tip { display: block; font-size: 22rpx; color: #b45309; background: #fff4e5; border-radius: 12rpx; padding: 16rpx; margin-top: 16rpx; line-height: 1.6; }
.tabs { white-space: nowrap; margin: 24rpx 0; }
.tab { display: inline-block; font-size: 24rpx; color: var(--text-sub); background: #fff; border-radius: 999rpx; padding: 12rpx 28rpx; margin-right: 16rpx; }
.tab-active { background: var(--primary); color: #fff; }
.more { text-align: center; font-size: 25rpx; color: var(--primary); padding: 24rpx; }
</style>
