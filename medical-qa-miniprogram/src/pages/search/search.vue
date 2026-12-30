<template>
  <view class="page">
    <view class="search-bar card">
      <input
        class="search-input"
        v-model="inputText"
        placeholder="搜索已审核健康知识，如：高血压"
        placeholder-style="color:#9aa4b5"
        confirm-type="search"
        @confirm="doSearch"
      />
      <view class="search-btn" @tap="doSearch">搜索</view>
    </view>

    <scroll-view class="type-tabs" scroll-x>
      <view
        v-for="t in types"
        :key="t.value"
        class="type-tab"
        :class="categoryType === t.value ? 'type-tab-active' : ''"
        @tap="switchType(t.value)"
      >{{ t.label }}</view>
    </scroll-view>

    <view v-if="recent.length && !searched" class="recent card">
      <view class="recent-head">
        <text class="section-title">最近搜索</text>
        <text class="recent-clear" @tap="clearRecent">清空</text>
      </view>
      <view class="recent-list">
        <text v-for="(k, i) in recent" :key="i" class="recent-item" @tap="searchKeyword(k)">{{ k }}</text>
      </view>
    </view>

    <view v-if="searched" class="result-head">
      <text class="result-total">找到 {{ total }} 条已审核知识切片</text>
      <text class="result-tip">仅展示已发布、审核通过且在有效期内的内容</text>
    </view>

    <view v-for="item in records" :key="item.id" class="result card" @tap="openDetail(item)">
      <view class="result-title-row">
        <text class="result-title">{{ item.chunkTitle || '知识切片' }}</text>
        <image
          class="result-fav"
          :src="favoriteIds[item.documentId] ? '/static/icons/star-on.png' : '/static/icons/star.png'"
          mode="aspectFit"
          @tap.stop="favorite(item)"
        />
      </view>
      <text class="result-doc">《{{ item.documentTitle }}》</text>
      <text class="result-preview">{{ item.contentPreview }}</text>
      <view class="result-meta">
        <text>{{ item.publisher || '来源见详情' }} · {{ item.version || 'v1.0' }}</text>
        <text v-if="item.sourcePage"> · {{ item.sourcePage }}</text>
      </view>
      <text v-if="item.sectionPath" class="result-path">{{ item.sectionPath }}</text>
    </view>

    <state-view
      :state="state"
      :loading-text="'正在检索已审核知识…'"
      :empty-text="searched ? '没有匹配的知识，换个关键词试试' : '输入关键词开始检索已发布知识'"
      error-text="检索失败"
      @retry="reload"
    />
    <view v-if="loadingMore" class="more">正在加载更多…</view>
    <view v-if="records.length && !hasMore && searched" class="more">已展示全部结果</view>
    <view class="disclaimer">{{ disclaimer }}</view>
  </view>
</template>

<script>
import StateView from '../../components/StateView.vue'
import { searchPage } from '../../services/knowledge'
import { DISCLAIMER, CATEGORY_TYPES } from '../../utils/constants'
import { addRecentSearch, clearRecentSearch, getRecentSearch, getFavorites, toggleFavorite } from '../../utils/storage'

const PAGE_SIZE = 10

export default {
  components: { StateView },
  data() {
    return {
      inputText: '',
      keyword: '',
      categoryType: '',
      records: [],
      total: 0,
      pageNum: 1,
      pages: 0,
      state: 'none',
      loading: false,
      loadingMore: false,
      searched: false,
      recent: [],
      favoriteIds: {},
      disclaimer: DISCLAIMER,
      types: [
        { value: '', label: '全部' },
        ...Object.keys(CATEGORY_TYPES).map((k) => ({ value: k, label: CATEGORY_TYPES[k] }))
      ]
    }
  },
  computed: {
    hasMore() {
      return this.pageNum < this.pages
    }
  },
  onLoad(options) {
    const kw = options && options.keyword ? decodeURIComponent(options.keyword) : ''
    const type = options && options.type ? options.type : ''
    this.categoryType = type
    this.recent = getRecentSearch()
    this.refreshFavorites()
    if (kw) {
      this.inputText = kw
      this.doSearch()
    }
  },
  onPullDownRefresh() {
    this.reload().finally(() => uni.stopPullDownRefresh())
  },
  onReachBottom() {
    this.loadMore()
  },
  methods: {
    refreshFavorites() {
      const map = {}
      for (const f of getFavorites()) map[String(f.documentId)] = true
      this.favoriteIds = map
    },
    doSearch() {
      const text = this.inputText.trim()
      if (!text) {
        uni.showToast({ title: '请输入关键词', icon: 'none' })
        return
      }
      this.keyword = text
      this.recent = addRecentSearch(text)
      this.reload()
    },
    searchKeyword(k) {
      this.inputText = k
      this.doSearch()
    },
    clearRecent() {
      clearRecentSearch()
      this.recent = []
    },
    switchType(value) {
      this.categoryType = value
      if (this.searched) this.reload()
    },
    reload() {
      if (!this.keyword || this.loading) return Promise.resolve()
      this.loading = true
      this.searched = true
      this.state = 'loading'
      this.records = []
      this.pageNum = 1
      return searchPage({
        keyword: this.keyword,
        categoryType: this.categoryType || undefined,
        pageNum: 1,
        pageSize: PAGE_SIZE
      })
        .then((page) => {
          this.records = page.records || []
          this.total = page.total || 0
          this.pages = page.pages || 0
          this.state = this.records.length ? 'none' : 'empty'
        })
        .catch((e) => {
          this.state = 'error'
          uni.showToast({ title: e.message || '检索失败', icon: 'none' })
        })
        .finally(() => { this.loading = false })
    },
    loadMore() {
      if (!this.hasMore || this.loading || this.loadingMore || !this.searched) return
      this.loadingMore = true
      const next = this.pageNum + 1
      searchPage({
        keyword: this.keyword,
        categoryType: this.categoryType || undefined,
        pageNum: next,
        pageSize: PAGE_SIZE
      })
        .then((page) => {
          this.records = this.records.concat(page.records || [])
          this.pageNum = next
          this.pages = page.pages || this.pages
        })
        .catch((e) => uni.showToast({ title: e.message || '加载失败', icon: 'none' }))
        .finally(() => { this.loadingMore = false })
    },
    openDetail(item) {
      if (!item.documentId) return
      uni.navigateTo({ url: '/pages/detail/detail?id=' + encodeURIComponent(item.documentId) })
    },
    favorite(item) {
      const added = toggleFavorite({
        documentId: item.documentId,
        title: item.documentTitle,
        publisher: item.publisher,
        version: item.version
      })
      this.refreshFavorites()
      uni.showToast({ title: added ? '已收藏' : '已取消收藏', icon: 'none' })
    }
  }
}
</script>

<style scoped>
.page { padding: 24rpx; }
.search-bar { display: flex; align-items: center; padding: 12rpx 12rpx 12rpx 28rpx; margin-bottom: 20rpx; }
.search-input { flex: 1; font-size: 26rpx; height: 64rpx; color: var(--text-main); }
.search-btn { background: var(--primary); color: #fff; font-size: 26rpx; border-radius: 999rpx; padding: 14rpx 32rpx; }
.type-tabs { white-space: nowrap; margin-bottom: 20rpx; }
.type-tab { display: inline-block; font-size: 24rpx; color: var(--text-sub); background: #fff; border-radius: 999rpx; padding: 12rpx 28rpx; margin-right: 16rpx; }
.type-tab-active { background: var(--primary); color: #fff; }
.recent { padding: 24rpx 28rpx; }
.recent-head { display: flex; justify-content: space-between; align-items: center; }
.recent-clear { font-size: 23rpx; color: var(--primary); }
.recent-list { display: flex; flex-wrap: wrap; }
.recent-item { font-size: 23rpx; color: var(--text-sub); background: var(--bg); border-radius: 999rpx; padding: 10rpx 24rpx; margin: 0 16rpx 16rpx 0; }
.result-head { display: flex; flex-direction: column; margin: 8rpx 8rpx 20rpx; }
.result-total { font-size: 26rpx; font-weight: 600; }
.result-tip { font-size: 21rpx; color: var(--text-sub); margin-top: 6rpx; }
.result { padding: 26rpx 28rpx; }
.result-title-row { display: flex; align-items: center; justify-content: space-between; }
.result-title { flex: 1; font-size: 29rpx; font-weight: 600; color: var(--text-main); }
.result-fav { width: 48rpx; height: 48rpx; flex-shrink: 0; margin-left: 12rpx; }
.result-doc { display: block; font-size: 23rpx; color: var(--primary); margin-top: 8rpx; }
.result-preview { display: block; font-size: 25rpx; color: var(--text-main); line-height: 1.7; margin-top: 14rpx; }
.result-meta { display: flex; flex-wrap: wrap; font-size: 21rpx; color: var(--text-sub); margin-top: 16rpx; }
.result-path { display: block; font-size: 21rpx; color: var(--text-sub); margin-top: 8rpx; }
.more { text-align: center; font-size: 23rpx; color: var(--text-sub); padding: 24rpx; }
</style>
