<template>
  <view class="page">
    <!-- 顶部搜索与 AI 入口 -->
    <view class="hero">
      <image class="hero-illus" src="/static/images/hero-illustration.png" mode="aspectFit" />
      <view class="hero-title">医疗健康知识科普问答</view>
      <view class="hero-sub">基于已审核医学资料的通俗科普 · 不提供诊断与处方</view>
      <view class="search-bar">
        <input
          class="search-input"
          v-model="keyword"
          placeholder="搜索已审核健康知识，如：高血压"
          placeholder-style="color:#9aa4b5"
          confirm-type="search"
          @confirm="onSearch"
        />
        <view class="search-btn" @tap="onSearch">搜索</view>
      </view>
      <view class="hero-entry" @tap="goChat('')">
        <image class="hero-entry-icon" src="/static/images/ai-avatar.png" mode="aspectFill" />
        <view class="hero-entry-text">
          <text class="hero-entry-title">AI 智能问答</text>
          <text class="hero-entry-desc">提问健康问题，查看参考资料来源</text>
        </view>
        <text class="hero-entry-arrow">›</text>
      </view>
      <view class="backend-status">
        <text :class="backendOk ? 'status-ok' : 'status-fail'">{{ statusText }}</text>
      </view>
    </view>

    <!-- 疾病 / 药品 / 检查分类 -->
    <view class="section">
      <text class="section-title">知识分类</text>
      <view class="entry-grid">
        <view v-for="item in entries" :key="item.key" class="entry-item card" @tap="goEntry(item)">
          <image class="entry-icon" :src="item.icon" mode="aspectFit" />
          <text class="entry-name">{{ item.name }}</text>
          <text class="entry-desc">{{ item.desc }}</text>
          <text class="entry-count">{{ item.count }} 篇已发布</text>
        </view>
      </view>
    </view>

    <!-- 热门健康问题 -->
    <view class="section">
      <text class="section-title">热门健康问题</text>
      <view class="card hot-card">
        <view v-for="(q, index) in hotQuestions" :key="index" class="hot-item" @tap="goChat(q)">
          <text class="hot-index">{{ index + 1 }}</text>
          <text class="hot-text">{{ q }}</text>
          <text class="hot-arrow">›</text>
        </view>
      </view>
    </view>

    <!-- 健康科普推荐：真实白名单知识，接口不可用时回退示例并明确标注 -->
    <view class="section">
      <view class="section-head">
        <text class="section-title">健康科普推荐</text>
        <text class="section-more" @tap="goSearch()">更多检索 ›</text>
      </view>
      <view v-if="fallback" class="fallback-tip">{{ fallbackNotice }}</view>
      <view v-for="article in articles" :key="article.id" class="card article-card" @tap="openArticle(article)">
        <view class="article-head">
          <text class="tag">{{ article.tag }}</text>
          <text class="article-title">{{ article.title }}</text>
        </view>
        <text class="article-summary">{{ article.summary }}</text>
        <text v-if="!fallback" class="article-meta">{{ article.publisher }} · {{ article.version }}</text>
      </view>
    </view>

    <view class="disclaimer">{{ disclaimer }}</view>
  </view>
</template>

<script>
import {
  DISCLAIMER, HOT_QUESTIONS, CATEGORY_ENTRIES, ARTICLES, FALLBACK_NOTICE, STORAGE_KEYS
} from '../../utils/constants'
import { systemApi } from '../../services/api'
import { loadCategories, loadRecommendations } from '../../services/knowledge'

const ENTRY_TYPE = { disease: 'DISEASE', drug: 'DRUG', examination: 'EXAMINATION' }

export default {
  data() {
    return {
      keyword: '',
      hotQuestions: HOT_QUESTIONS,
      articles: ARTICLES.map((a) => ({ ...a })),
      disclaimer: DISCLAIMER,
      fallbackNotice: FALLBACK_NOTICE,
      backendOk: false,
      stage: '',
      provider: '',
      categoryCounts: {},
      fallback: true
    }
  },
  computed: {
    statusText() {
      return this.backendOk
        ? `● 后端已连接（UP · ${this.stage || 'phase-1'} · ${this.provider || 'mock'}）`
        : '● 后端服务未连接，在线知识暂不可用'
    },
    entries() {
      return CATEGORY_ENTRIES.map((e) => ({
        ...e,
        count: this.categoryCounts[ENTRY_TYPE[e.key]] || 0
      }))
    }
  },
  onLoad() {
    this.refresh()
  },
  onPullDownRefresh() {
    this.refresh().finally(() => uni.stopPullDownRefresh())
  },
  methods: {
    async refresh() {
      await Promise.all([this.checkHealth(), this.loadKnowledge()])
    },
    async checkHealth() {
      try {
        const health = await systemApi.health()
        this.backendOk = !!(health && health.status === 'UP')
        this.stage = (health && health.stage) || ''
        this.provider = (health && health.provider) || ''
      } catch (e) {
        this.backendOk = false
      }
    },
    async loadKnowledge() {
      try {
        const { flat } = await loadCategories()
        const counts = {}
        // 根节点（categoryCode === categoryType）的 documentCount 由后端按已发布+审核通过统计
        for (const c of flat) {
          if (c.categoryCode === c.categoryType) counts[c.categoryType] = c.documentCount || 0
        }
        this.categoryCounts = counts
        const recs = await loadRecommendations(5)
        if (recs.length) {
          this.articles = recs.map((r) => ({
            id: r.documentId,
            documentId: r.documentId,
            title: r.documentTitle,
            tag: r.chunkTitle || '已审核知识',
            summary: r.contentPreview || '',
            publisher: r.publisher || '',
            version: r.version || ''
          }))
          this.fallback = false
        } else {
          this.useFallback()
        }
      } catch (e) {
        this.useFallback()
      }
    },
    useFallback() {
      this.articles = ARTICLES.map((a) => ({ ...a }))
      this.fallback = true
    },
    onSearch() {
      const text = this.keyword.trim()
      if (!text) {
        uni.showToast({ title: '请输入要搜索的健康知识', icon: 'none' })
        return
      }
      uni.navigateTo({ url: '/pages/search/search?keyword=' + encodeURIComponent(text) })
    },
    goSearch() {
      uni.navigateTo({ url: '/pages/search/search' })
    },
    goChat(question) {
      if (question) uni.setStorageSync(STORAGE_KEYS.pendingQuestion, question)
      uni.switchTab({ url: '/pages/chat/chat' })
    },
    goEntry(item) {
      const type = ENTRY_TYPE[item.key]
      uni.navigateTo({ url: item.url + (type ? '?type=' + type : '') })
    },
    openArticle(article) {
      if (this.fallback || !article.documentId) {
        uni.showModal({
          title: article.title,
          content: `${article.summary}\n\n${FALLBACK_NOTICE}`,
          showCancel: false
        })
        return
      }
      uni.navigateTo({ url: '/pages/detail/detail?id=' + encodeURIComponent(article.documentId) })
    }
  }
}
</script>

<style scoped>
.page {
  padding: 24rpx;
}
.hero {
  position: relative;
  overflow: hidden;
  background: linear-gradient(135deg, #2f7cf6, #5aa0ff);
  border-radius: 24rpx;
  padding: 36rpx 28rpx 28rpx;
  color: #fff;
  margin-bottom: 32rpx;
}
.hero-illus {
  position: absolute;
  right: 6rpx;
  top: 0;
  width: 208rpx;
  height: 208rpx;
  pointer-events: none;
}
.hero-title {
  font-size: 38rpx;
  font-weight: 700;
  padding-right: 196rpx;
}
.hero-sub {
  font-size: 24rpx;
  opacity: 0.9;
  margin-top: 12rpx;
  padding-right: 188rpx;
  line-height: 1.6;
}
.search-bar {
  display: flex;
  align-items: center;
  background: #fff;
  border-radius: 999rpx;
  padding: 8rpx 8rpx 8rpx 28rpx;
  margin-top: 28rpx;
}
.search-input {
  flex: 1;
  font-size: 26rpx;
  color: var(--text-main);
  height: 64rpx;
}
.search-btn {
  background: var(--primary);
  color: #fff;
  font-size: 26rpx;
  border-radius: 999rpx;
  padding: 14rpx 32rpx;
}
.hero-entry {
  display: flex;
  align-items: center;
  background: rgba(255, 255, 255, 0.18);
  border-radius: 18rpx;
  padding: 24rpx;
  margin-top: 24rpx;
}
.hero-entry-icon {
  width: 68rpx;
  height: 68rpx;
  border-radius: 50%;
  margin-right: 20rpx;
  flex-shrink: 0;
  background: rgba(255, 255, 255, 0.28);
}
.hero-entry-text {
  flex: 1;
}
.hero-entry-title {
  display: block;
  font-size: 30rpx;
  font-weight: 600;
}
.hero-entry-desc {
  display: block;
  font-size: 22rpx;
  opacity: 0.9;
  margin-top: 6rpx;
}
.hero-entry-arrow {
  font-size: 40rpx;
}
.backend-status {
  margin-top: 20rpx;
  font-size: 22rpx;
}
.status-ok {
  color: #e6ffe9;
}
.status-fail {
  color: #ffe9c7;
}
.section {
  margin-bottom: 12rpx;
}
.entry-grid {
  display: flex;
}
.entry-item {
  flex: 1;
  margin-right: 16rpx;
  padding: 24rpx 16rpx;
  text-align: center;
}
.entry-item:last-child {
  margin-right: 0;
}
.entry-icon {
  display: block;
  width: 96rpx;
  height: 96rpx;
  margin: 0 auto;
}
.entry-name {
  display: block;
  font-size: 26rpx;
  font-weight: 600;
  margin-top: 10rpx;
}
.entry-desc {
  display: block;
  font-size: 20rpx;
  color: var(--text-sub);
  margin-top: 6rpx;
}
.hot-card {
  padding: 8rpx 28rpx;
}
.hot-item {
  display: flex;
  align-items: center;
  padding: 24rpx 0;
  border-bottom: 1rpx solid #f0f2f6;
}
.hot-item:last-child {
  border-bottom: none;
}
.hot-index {
  width: 40rpx;
  font-size: 26rpx;
  font-weight: 700;
  color: var(--primary);
}
.hot-text {
  flex: 1;
  font-size: 27rpx;
}
.hot-arrow {
  color: #c2c9d6;
  font-size: 32rpx;
}
.article-card {
  padding: 24rpx 28rpx;
}
.article-head {
  display: flex;
  align-items: center;
}
.article-title {
  font-size: 28rpx;
  font-weight: 600;
  flex: 1;
}
.article-summary {
  display: block;
  font-size: 24rpx;
  color: var(--text-sub);
  line-height: 1.6;
  margin-top: 12rpx;
}
.article-meta {
  display: block;
  font-size: 21rpx;
  color: var(--text-sub);
  margin-top: 10rpx;
}
.section-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
}
.section-more {
  font-size: 23rpx;
  color: var(--primary);
}
.fallback-tip {
  font-size: 22rpx;
  color: #b45309;
  background: #fff4e5;
  border-radius: 12rpx;
  padding: 16rpx;
  line-height: 1.6;
  margin-bottom: 16rpx;
}
.entry-count {
  display: block;
  font-size: 19rpx;
  color: var(--primary);
  margin-top: 8rpx;
}
</style>
