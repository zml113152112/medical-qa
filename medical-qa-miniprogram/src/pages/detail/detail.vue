<template>
  <view class="page">
    <state-view v-if="state !== 'none'" :state="state" loading-text="正在加载知识详情…" :error-text="errorText" @retry="load" />

    <block v-if="detail">
      <view class="head card">
        <text class="title">{{ detail.title }}</text>
        <view class="head-tags">
          <text v-if="detail.version" class="tag">{{ detail.version }}</text>
          <text v-if="detail.publisher" class="tag">{{ detail.publisher }}</text>
        </view>
        <view class="meta-list">
          <view v-for="m in metas" :key="m.label" class="meta-row">
            <text class="meta-label">{{ m.label }}</text>
            <text class="meta-value">{{ m.value }}</text>
          </view>
        </view>
        <view v-if="detail.sourceUrl" class="source-url" @tap="copySource">
          <text class="source-url-text">资料链接：{{ detail.sourceUrl }}</text>
          <text class="copy-btn">复制</text>
        </view>
      </view>

      <view class="actions card">
        <view class="action" @tap="toggleFav">
          <image class="action-icon" :src="favorited ? '/static/icons/star-on.png' : '/static/icons/star.png'" mode="aspectFit" />
          <text class="action-text">{{ favorited ? '已收藏' : '收藏' }}</text>
        </view>
        <view class="action" @tap="askAbout">
          <image class="action-icon" src="/static/icons/chat.png" mode="aspectFit" />
          <text class="action-text">向 AI 提问</text>
        </view>
        <view class="action" @tap="goSearch">
          <image class="action-icon" src="/static/icons/search.png" mode="aspectFit" />
          <text class="action-text">继续检索</text>
        </view>
      </view>

      <view class="section-title">知识内容（{{ chunks.length }} 个章节切片）</view>
      <view v-for="(c, index) in chunks" :key="c.id || index" class="chunk card" @tap="toggleChunk(index)">
        <view class="chunk-head">
          <text class="chunk-title">{{ c.title || '第 ' + (c.chunkIndex + 1) + ' 节' }}</text>
          <text class="chunk-arrow">{{ expanded[index] ? '收起 ▲' : '展开 ▼' }}</text>
        </view>
        <text class="chunk-meta">{{ c.sectionPath || '正文' }}<text v-if="c.sourcePage"> · {{ c.sourcePage }}</text></text>
        <text v-if="expanded[index]" class="chunk-content">{{ c.content }}</text>
      </view>

      <view class="notice card">{{ disclaimer }}</view>
      <view class="disclaimer">内容来自已审核并发布的医学知识库，仅用于健康科普，不构成诊断、处方或个体化治疗建议。</view>
    </block>
  </view>
</template>

<script>
import StateView from '../../components/StateView.vue'
import { publicApi } from '../../services/api'
import { DISCLAIMER, STORAGE_KEYS } from '../../utils/constants'
import { isFavorite, toggleFavorite } from '../../utils/storage'

export default {
  components: { StateView },
  data() {
    return {
      id: '',
      detail: null,
      chunks: [],
      expanded: {},
      state: 'none',
      errorText: '加载失败',
      favorited: false,
      disclaimer: DISCLAIMER
    }
  },
  computed: {
    metas() {
      const d = this.detail || {}
      const rows = [
        { label: '资料来源', value: d.source },
        { label: '发布机构', value: d.publisher },
        { label: '版本', value: d.version },
        { label: '发布日期', value: d.publishDate },
        { label: '生效日期', value: d.effectiveDate },
        { label: '失效日期', value: d.expireDate }
      ]
      return rows.filter((r) => r.value)
    }
  },
  onLoad(options) {
    this.id = options && options.id ? decodeURIComponent(options.id) : ''
    if (!this.id) {
      this.state = 'error'
      this.errorText = '缺少文档编号'
      return
    }
    this.load()
  },
  onPullDownRefresh() {
    this.load().finally(() => uni.stopPullDownRefresh())
  },
  methods: {
    load() {
      if (!this.id) return Promise.resolve()
      this.state = 'loading'
      this.detail = null
      return publicApi.document(this.id)
        .then((d) => {
          this.detail = d
          this.chunks = d.chunks || []
          this.expanded = {}
          this.favorited = isFavorite(this.id)
          this.state = 'none'
          this.disclaimer = d.disclaimer || DISCLAIMER
          uni.setNavigationBarTitle({ title: d.title || '知识详情' })
        })
        .catch((e) => {
          this.state = 'error'
          this.errorText = e.code === 3001 || e.code === 3003 || e.code === 404
            ? '该知识不存在或已下线'
            : (e.message || '加载失败')
        })
    },
    toggleChunk(index) {
      this.expanded = { ...this.expanded, [index]: !this.expanded[index] }
    },
    toggleFav() {
      const d = this.detail || {}
      toggleFavorite({
        documentId: this.id,
        title: d.title,
        publisher: d.publisher,
        version: d.version
      })
      this.favorited = isFavorite(this.id)
      uni.showToast({ title: this.favorited ? '已收藏' : '已取消收藏', icon: 'none' })
    },
    copySource() {
      uni.setClipboardData({ data: this.detail.sourceUrl })
    },
    askAbout() {
      const title = (this.detail && this.detail.title) || ''
      uni.setStorageSync(STORAGE_KEYS.pendingQuestion, `请介绍「${title}」中的健康科普要点`)
      uni.switchTab({ url: '/pages/chat/chat' })
    },
    goSearch() {
      uni.navigateTo({ url: '/pages/search/search' })
    }
  }
}
</script>

<style scoped>
.page { padding: 24rpx; }
.head { padding: 30rpx 28rpx; }
.title { display: block; font-size: 36rpx; font-weight: 700; line-height: 1.5; }
.head-tags { display: flex; flex-wrap: wrap; margin-top: 18rpx; }
.meta-list { margin-top: 20rpx; border-top: 1rpx solid #eef1f6; padding-top: 16rpx; }
.meta-row { display: flex; padding: 8rpx 0; }
.meta-label { width: 160rpx; font-size: 23rpx; color: var(--text-sub); }
.meta-value { flex: 1; font-size: 23rpx; color: var(--text-main); }
.source-url { display: flex; align-items: center; background: #f7f9fc; border-radius: 12rpx; padding: 16rpx; margin-top: 16rpx; }
.source-url-text { flex: 1; font-size: 21rpx; color: var(--text-sub); word-break: break-all; }
.copy-btn { font-size: 22rpx; color: var(--primary); margin-left: 16rpx; }
.actions { display: flex; padding: 20rpx 12rpx; margin-top: 0; }
.action { flex: 1; display: flex; flex-direction: column; align-items: center; }
.action-icon { width: 48rpx; height: 48rpx; display: block; }
.action-text { font-size: 22rpx; color: var(--text-sub); margin-top: 8rpx; }
.chunk { padding: 26rpx 28rpx; }
.chunk-head { display: flex; justify-content: space-between; align-items: center; }
.chunk-title { flex: 1; font-size: 28rpx; font-weight: 600; }
.chunk-arrow { font-size: 22rpx; color: var(--primary); }
.chunk-meta { display: block; font-size: 21rpx; color: var(--text-sub); margin-top: 10rpx; }
.chunk-content { display: block; font-size: 26rpx; line-height: 1.8; margin-top: 20rpx; white-space: pre-wrap; }
.notice { background: #fff4e5; color: #b45309; font-size: 23rpx; line-height: 1.7; box-shadow: none; }
</style>
