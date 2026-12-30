<script>
export default {
  onLaunch() {
    // 不采集不必要的患者敏感信息；本地仅保存会话 ID 与收藏知识
    console.info('[medical-qa] app launched')
  },
  onShow() {},
  onHide() {}
}
</script>

<style>
/* 全局样式：医疗科普类产品以清爽、克制、易读为原则 */
page {
  --primary: #2f7cf6;
  --primary-light: #eaf2ff;
  --success: #16a34a;
  --warning: #f59e0b;
  --danger: #e5484d;
  --text-main: #1f2937;
  --text-sub: #6b7280;
  --bg: #f5f7fa;
  --card: #ffffff;
  background-color: var(--bg);
  color: var(--text-main);
  font-size: 28rpx;
  font-family: -apple-system, BlinkMacSystemFont, 'PingFang SC', 'Helvetica Neue', sans-serif;
}

view,
text,
button,
input,
textarea {
  box-sizing: border-box;
}

.card {
  background: var(--card);
  border-radius: 20rpx;
  padding: 28rpx;
  margin-bottom: 24rpx;
  box-shadow: 0 4rpx 20rpx rgba(31, 41, 55, 0.04);
}

.section-title {
  font-size: 32rpx;
  font-weight: 600;
  color: var(--text-main);
  margin: 8rpx 0 20rpx;
}

.disclaimer {
  font-size: 22rpx;
  color: var(--text-sub);
  line-height: 1.6;
  padding: 20rpx 8rpx 40rpx;
}

.tag {
  display: inline-block;
  font-size: 22rpx;
  color: var(--primary);
  background: var(--primary-light);
  border-radius: 999rpx;
  padding: 6rpx 18rpx;
  margin-right: 12rpx;
}
</style>
