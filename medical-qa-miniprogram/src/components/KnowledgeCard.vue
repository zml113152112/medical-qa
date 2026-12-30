<template>
  <view class="kc card">
    <view class="kc-head" @tap="toggle">
      <view class="kc-title-wrap">
        <text class="kc-name">{{ item.name || item.title }}</text>
        <text v-if="tag" class="kc-tag">{{ tag }}</text>
      </view>
      <text class="kc-arrow">{{ expanded ? '收起 ▲' : '展开 ▼' }}</text>
    </view>
    <text class="kc-brief">{{ brief }}</text>
    <view v-if="expanded" class="kc-detail">
      <view v-for="(field, index) in fields" :key="index" class="kc-field">
        <text class="kc-label">{{ field.label }}</text>
        <text class="kc-value">{{ field.value }}</text>
      </view>
      <view class="kc-source">
        <text>参考资料：{{ sourceText }}</text>
      </view>
    </view>
    <view v-if="showActions && (docId || fallback)" class="kc-actions">
      <text v-if="fallback" class="kc-fallback">示例数据</text>
      <text v-if="docId" class="kc-action" @tap="openDetail">查看原文 ›</text>
      <text v-if="docId" class="kc-action" @tap="$emit('favorite', docId)">
        {{ favorited ? '已收藏 ★' : '收藏 ☆' }}
      </text>
    </view>
  </view>
</template>

<script>
/** 百科通用卡片：标题 + 简介 + 可展开字段 + 可追溯参考资料 + 查看原文/收藏 */
export default {
  name: 'KnowledgeCard',
  props: {
    item: { type: Object, default: () => ({}) },
    tag: { type: String, default: '' },
    brief: { type: String, default: '' },
    fields: { type: Array, default: () => [] },
    sourceText: { type: String, default: '' },
    docId: { type: String, default: '' },
    favorited: { type: Boolean, default: false },
    fallback: { type: Boolean, default: false },
    showActions: { type: Boolean, default: true }
  },
  data() {
    return { expanded: false }
  },
  methods: {
    toggle() {
      this.expanded = !this.expanded
    },
    openDetail() {
      if (!this.docId) return
      uni.navigateTo({ url: '/pages/detail/detail?id=' + encodeURIComponent(this.docId) })
    }
  }
}
</script>

<style scoped>
.kc-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
}
.kc-title-wrap {
  display: flex;
  align-items: center;
}
.kc-name {
  font-size: 30rpx;
  font-weight: 600;
  color: var(--text-main);
}
.kc-tag {
  font-size: 22rpx;
  color: var(--primary);
  background: var(--primary-light);
  border-radius: 999rpx;
  padding: 4rpx 16rpx;
  margin-left: 16rpx;
}
.kc-arrow {
  font-size: 22rpx;
  color: var(--primary);
}
.kc-brief {
  display: block;
  margin-top: 14rpx;
  font-size: 26rpx;
  line-height: 1.7;
  color: var(--text-sub);
}
.kc-detail {
  margin-top: 20rpx;
  border-top: 1rpx solid #eef1f6;
  padding-top: 20rpx;
}
.kc-field {
  margin-bottom: 18rpx;
}
.kc-label {
  display: block;
  font-size: 24rpx;
  font-weight: 600;
  color: var(--primary);
  margin-bottom: 6rpx;
}
.kc-value {
  display: block;
  font-size: 26rpx;
  line-height: 1.7;
  color: var(--text-main);
}
.kc-source {
  background: #f7f9fc;
  border-radius: 12rpx;
  padding: 16rpx;
  font-size: 22rpx;
  color: var(--text-sub);
  line-height: 1.6;
}
.kc-actions {
  display: flex;
  align-items: center;
  border-top: 1rpx solid #eef1f6;
  margin-top: 20rpx;
  padding-top: 18rpx;
}
.kc-action {
  font-size: 23rpx;
  color: var(--primary);
  margin-right: 32rpx;
}
.kc-fallback {
  font-size: 21rpx;
  color: #b45309;
  background: #fff4e5;
  border-radius: 999rpx;
  padding: 4rpx 16rpx;
  margin-right: 24rpx;
}
</style>
