<template>
  <view v-if="state !== 'none'" class="state" :class="'state-' + state">
    <image v-if="illus" class="state-img" :src="illus" mode="aspectFit" />
    <text v-else class="state-icon">{{ icon }}</text>
    <text class="state-text">{{ textValue }}</text>
    <text v-if="state === 'error'" class="state-retry" @tap="$emit('retry')">点击重试</text>
    <slot />
  </view>
</template>

<script>
/** 加载 / 空态 / 失败重试的统一状态视图 */
export default {
  name: 'StateView',
  props: {
    state: { type: String, default: 'none' }, // none | loading | empty | error
    text: { type: String, default: '' },
    loadingText: { type: String, default: '正在加载已审核知识…' },
    emptyText: { type: String, default: '暂无内容' },
    errorText: { type: String, default: '加载失败' }
  },
  computed: {
    icon() {
      return { loading: '⏳', empty: '📭', error: '⚠️' }[this.state] || ''
    },
    illus() {
      // 空态 / 失败使用插画，加载中保留轻量符号
      return { empty: '/static/images/empty.png', error: '/static/images/error.png' }[this.state] || ''
    },
    textValue() {
      if (this.text) return this.text
      return { loading: this.loadingText, empty: this.emptyText, error: this.errorText }[this.state] || ''
    }
  }
}
</script>

<style scoped>
.state {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  padding: 80rpx 40rpx;
}
.state-icon {
  font-size: 56rpx;
  margin-bottom: 20rpx;
}
.state-img {
  width: 300rpx;
  height: 234rpx;
  margin-bottom: 16rpx;
}
.state-text {
  font-size: 25rpx;
  color: var(--text-sub);
  text-align: center;
  line-height: 1.7;
}
.state-retry {
  margin-top: 24rpx;
  font-size: 25rpx;
  color: var(--primary);
  background: var(--primary-light);
  border-radius: 999rpx;
  padding: 12rpx 36rpx;
}
</style>
