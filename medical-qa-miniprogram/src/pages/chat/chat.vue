<template>
  <view class="chat-page">
    <view class="toolbar">
      <text class="toolbar-title">{{ sessionId ? '会话 ' + sessionId : '新会话' }}</text>
      <view class="toolbar-actions">
        <text class="toolbar-btn" @tap="openHistory">历史</text>
        <text class="toolbar-btn" @tap="newSession">新会话</text>
      </view>
    </view>

    <scroll-view class="msg-list" scroll-y :scroll-into-view="scrollTarget" scroll-with-animation>
      <view v-if="messages.length === 0" class="welcome card">
        <view class="welcome-head">
          <image class="welcome-avatar" src="/static/images/ai-avatar.png" mode="aspectFill" />
          <view class="welcome-head-main">
            <text class="welcome-title">有什么健康知识想了解？</text>
            <text class="welcome-text">可以问「什么是高血压？」「血常规检查的常见指标含义」等科普问题。</text>
          </view>
        </view>
        <view class="welcome-tags">
          <text v-for="(q, i) in quickQuestions" :key="i" class="tag" @tap="askQuick(q)">{{ q }}</text>
        </view>
        <text class="welcome-note">本功能不提供疾病诊断、处方或个体化治疗方案。</text>
      </view>

      <view
        v-for="(m, index) in messages"
        :key="index"
        :id="'msg-' + index"
        class="msg-row"
        :class="m.role === 'USER' ? 'msg-row-user' : ''"
      >
        <image
          class="msg-avatar"
          :src="m.role === 'USER' ? '/static/images/avatar-user.png' : '/static/images/ai-avatar.png'"
          mode="aspectFill"
        />
        <view class="msg-body">
          <view class="bubble" :class="m.role === 'USER' ? 'bubble-user' : 'bubble-ai'">
            <text class="bubble-role">{{ m.role === 'USER' ? '我' : '健康科普助手' }}</text>
            <text class="bubble-content">{{ m.body || m.content }}</text>

            <view v-if="m.notice" class="notice">{{ m.notice }}</view>

            <view v-if="m.references && m.references.length" class="refs">
              <view class="refs-head" @tap="toggleRefs(index)">
                参考资料（{{ m.references.length }}）{{ m.showRefs ? ' ▲' : ' ▼' }}
              </view>
              <view v-if="m.showRefs" v-for="(r, ri) in m.references" :key="ri" class="ref-item" @tap="openReference(r)">
                <text class="ref-title">{{ r.title || r.chunkTitle }}</text>
                <text class="ref-meta">{{ r.publisher }} · {{ r.version }} · {{ r.sourcePage }}</text>
                <text v-if="r.documentId" class="ref-link">查看原文 ›</text>
              </view>
            </view>

            <text v-if="m.footer" class="bubble-footer">{{ m.footer }}</text>
          </view>

          <view v-if="m.role === 'ASSISTANT'" class="msg-actions">
            <text @tap="reAsk(m)">重新提问</text>
            <text @tap="rate(index, 1)">{{ m.rating === 1 ? '已赞 ✓' : '有帮助' }}</text>
            <text @tap="rate(index, 0)">{{ m.rating === 0 ? '已反馈 ✓' : '没帮助' }}</text>
          </view>
        </view>
      </view>

      <view v-if="loading" class="loading">正在生成科普回答…</view>
    </scroll-view>

    <!-- 历史会话面板 -->
    <view v-if="showHistory" class="history-mask" @tap="showHistory = false">
      <view class="history-panel" @tap.stop>
        <view class="history-head">
          <text class="history-title">历史问答</text>
          <text class="history-close" @tap="showHistory = false">关闭</text>
        </view>
        <scroll-view scroll-y class="history-list">
          <view v-for="s in historyList" :key="s.sessionId" class="history-item" @tap="loadSession(s.sessionId)">
            <text class="history-item-title">{{ s.title }}</text>
            <text class="history-item-time">{{ s.createTime }}</text>
          </view>
          <view v-if="historyList.length === 0" class="history-empty">暂无历史会话</view>
        </scroll-view>
      </view>
    </view>

    <view class="input-bar">
      <input
        class="input"
        v-model="inputText"
        placeholder="输入健康问题…"
        placeholder-style="color:#9aa4b5"
        confirm-type="send"
        @confirm="send"
      />
      <view class="send-btn" :class="loading ? 'send-btn-disabled' : ''" @tap="send">发送</view>
    </view>
    <view class="chat-disclaimer">{{ disclaimer }}</view>
  </view>
</template>

<script>
import { DISCLAIMER, HOT_QUESTIONS, STORAGE_KEYS } from '../../utils/constants'
import { aiApi } from '../../services/api'
import { splitAnswer } from '../../utils/format'
import { getHistoryCache, cacheHistory, saveRating } from '../../utils/storage'

export default {
  data() {
    return {
      messages: [],
      inputText: '',
      sessionId: '',
      loading: false,
      scrollTarget: '',
      showHistory: false,
      historyList: [],
      quickQuestions: HOT_QUESTIONS.slice(0, 3),
      disclaimer: DISCLAIMER
    }
  },
  onShow() {
    const pending = uni.getStorageSync(STORAGE_KEYS.pendingQuestion)
    if (pending) {
      uni.removeStorageSync(STORAGE_KEYS.pendingQuestion)
      this.inputText = pending
      this.send()
    }
    const saved = uni.getStorageSync(STORAGE_KEYS.currentSession)
    if (saved && !this.sessionId) this.sessionId = saved
    if (uni.getStorageSync(STORAGE_KEYS.openHistory)) {
      uni.removeStorageSync(STORAGE_KEYS.openHistory)
      this.openHistory()
    }
  },
  methods: {
    async send() {
      const question = this.inputText.trim()
      if (!question) {
        uni.showToast({ title: '请输入问题', icon: 'none' })
        return
      }
      if (this.loading) return
      this.messages.push({ role: 'USER', body: question, references: [] })
      this.inputText = ''
      this.loading = true
      this.scrollToBottom()
      try {
        const res = await aiApi.chat(this.sessionId || null, question)
        const parts = splitAnswer(res.answer)
        this.sessionId = res.sessionId || this.sessionId
        uni.setStorageSync(STORAGE_KEYS.currentSession, this.sessionId)
        this.messages.push({
          role: 'ASSISTANT',
          body: parts.body,
          footer: parts.footer || res.disclaimer,
          references: res.references || [],
          notice: res.notice || '',
          blocked: res.blocked,
          question,
          showRefs: false,
          rating: null
        })
      } catch (e) {
        this.messages.push({
          role: 'ASSISTANT',
          body: `问答服务暂不可用：${e.message}`,
          footer: '',
          references: [],
          question
        })
        uni.showToast({ title: '请检查后端服务', icon: 'none' })
      } finally {
        this.loading = false
        this.scrollToBottom()
      }
    },
    askQuick(question) {
      this.inputText = question
      this.send()
    },
    reAsk(message) {
      this.inputText = message.question || ''
      uni.showToast({ title: '已填入问题，可修改后重新提问', icon: 'none' })
    },
    rate(index, value) {
      this.messages[index].rating = value
      // 用户反馈接口（qa_feedback）属于第四阶段，此处先做本地记录
      saveRating(this.sessionId, index, value)
      uni.showToast({ title: '感谢反馈', icon: 'none' })
    },
    toggleRefs(index) {
      this.messages[index].showRefs = !this.messages[index].showRefs
    },
    openReference(ref) {
      if (!ref || !ref.documentId) return
      // 第三阶段起 references 携带真实雪花 ID，可直接打开 C 端公开详情
      uni.navigateTo({ url: '/pages/detail/detail?id=' + encodeURIComponent(ref.documentId) })
    },
    async openHistory() {
      try {
        const data = await aiApi.history(20)
        this.historyList = (data && data.sessions) || []
        cacheHistory(this.historyList)
        this.showHistory = true
      } catch (e) {
        // 后端会话为内存态，重启后可能丢失，用本地缓存兜底
        this.historyList = getHistoryCache()
        this.showHistory = true
        uni.showToast({ title: '已显示本地历史缓存', icon: 'none' })
      }
    },
    async loadSession(id) {
      try {
        const data = await aiApi.session(id)
        this.sessionId = id
        uni.setStorageSync(STORAGE_KEYS.currentSession, id)
        this.messages = (data.messages || []).map((m) => {
          const parts = splitAnswer(m.content)
          return {
            role: m.role,
            body: parts.body,
            footer: m.role === 'ASSISTANT' ? parts.footer : '',
            references: m.references || [],
            question: '',
            showRefs: false,
            rating: null
          }
        })
        this.showHistory = false
        this.scrollToBottom()
      } catch (e) {
        uni.showToast({ title: '会话加载失败', icon: 'none' })
      }
    },
    newSession() {
      if (this.sessionId) {
        aiApi.deleteSession(this.sessionId).catch(() => {})
      }
      this.messages = []
      this.sessionId = ''
      uni.removeStorageSync(STORAGE_KEYS.currentSession)
      uni.showToast({ title: '已开启新会话', icon: 'none' })
    },
    scrollToBottom() {
      this.scrollTarget = ''
      this.$nextTick(() => {
        this.scrollTarget = 'msg-' + (this.messages.length - 1)
      })
    }
  }
}
</script>

<style scoped>
.chat-page {
  display: flex;
  flex-direction: column;
  height: 100vh;
  background: var(--bg);
}
.toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 20rpx 28rpx;
  background: #fff;
  border-bottom: 1rpx solid #eef1f6;
}
.toolbar-title {
  font-size: 24rpx;
  color: var(--text-sub);
}
.toolbar-actions {
  display: flex;
}
.toolbar-btn {
  font-size: 24rpx;
  color: var(--primary);
  margin-left: 28rpx;
}
.msg-list {
  flex: 1;
  padding: 24rpx;
  overflow: hidden;
}
.welcome {
  padding: 36rpx 28rpx;
}
.welcome-head {
  display: flex;
  align-items: flex-start;
}
.welcome-avatar {
  width: 96rpx;
  height: 96rpx;
  border-radius: 50%;
  margin-right: 22rpx;
  flex-shrink: 0;
  background: #eef4ff;
}
.welcome-head-main {
  flex: 1;
  min-width: 0;
}
.welcome-title {
  display: block;
  font-size: 32rpx;
  font-weight: 600;
  line-height: 1.5;
}
.welcome-text {
  display: block;
  font-size: 25rpx;
  color: var(--text-sub);
  line-height: 1.7;
  margin-top: 10rpx;
}
.welcome-tags {
  display: flex;
  flex-wrap: wrap;
  margin-top: 20rpx;
}
.welcome-tags .tag {
  margin-bottom: 12rpx;
}
.welcome-note {
  display: block;
  font-size: 22rpx;
  color: var(--warning);
  margin-top: 16rpx;
}
.msg-row {
  display: flex;
  align-items: flex-start;
  margin-bottom: 28rpx;
}
.msg-row-user {
  flex-direction: row-reverse;
}
.msg-avatar {
  width: 64rpx;
  height: 64rpx;
  border-radius: 50%;
  flex-shrink: 0;
  margin-right: 16rpx;
  background: #eef4ff;
}
.msg-row-user .msg-avatar {
  margin-right: 0;
  margin-left: 16rpx;
}
.msg-body {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  align-items: flex-start;
}
.msg-row-user .msg-body {
  align-items: flex-end;
}
.bubble {
  max-width: 100%;
  border-radius: 20rpx;
  padding: 24rpx;
  line-height: 1.7;
}
.bubble-user {
  background: var(--primary);
  border-top-right-radius: 6rpx;
}
.bubble-ai {
  background: #fff;
  border-top-left-radius: 6rpx;
  box-shadow: 0 4rpx 20rpx rgba(31, 41, 55, 0.04);
}
.bubble-role {
  display: block;
  font-size: 22rpx;
  opacity: 0.7;
  margin-bottom: 10rpx;
}
.bubble-user .bubble-role,
.bubble-user .bubble-content {
  color: #fff;
}
.bubble-content {
  display: block;
  font-size: 27rpx;
  white-space: pre-wrap;
  word-break: break-all;
}
.bubble-footer {
  display: block;
  font-size: 21rpx;
  color: var(--text-sub);
  margin-top: 18rpx;
  line-height: 1.6;
}
.notice {
  background: #fff4e5;
  color: #b45309;
  font-size: 23rpx;
  line-height: 1.6;
  border-radius: 12rpx;
  padding: 16rpx;
  margin-top: 16rpx;
}
.refs {
  margin-top: 18rpx;
  border-top: 1rpx solid #eef1f6;
  padding-top: 14rpx;
}
.refs-head {
  font-size: 23rpx;
  color: var(--primary);
}
.ref-item {
  background: #f7f9fc;
  border-radius: 12rpx;
  padding: 14rpx;
  margin-top: 12rpx;
}
.ref-title {
  display: block;
  font-size: 23rpx;
  color: var(--text-main);
}
.ref-meta {
  display: block;
  font-size: 21rpx;
  color: var(--text-sub);
  margin-top: 6rpx;
}
.ref-link {
  display: block;
  font-size: 21rpx;
  color: var(--primary);
  margin-top: 8rpx;
}
.msg-actions {
  display: flex;
  margin-top: 12rpx;
}
.msg-actions text {
  font-size: 21rpx;
  color: var(--text-sub);
  margin-right: 28rpx;
}
.loading {
  text-align: center;
  font-size: 24rpx;
  color: var(--text-sub);
  padding: 20rpx;
}
.input-bar {
  display: flex;
  align-items: center;
  padding: 16rpx 24rpx;
  background: #fff;
  border-top: 1rpx solid #eef1f6;
}
.input {
  flex: 1;
  background: var(--bg);
  border-radius: 999rpx;
  height: 72rpx;
  padding: 0 28rpx;
  font-size: 26rpx;
}
.send-btn {
  background: var(--primary);
  color: #fff;
  font-size: 26rpx;
  border-radius: 999rpx;
  padding: 16rpx 32rpx;
  margin-left: 16rpx;
}
.send-btn-disabled {
  opacity: 0.5;
}
.chat-disclaimer {
  font-size: 20rpx;
  color: var(--text-sub);
  text-align: center;
  padding: 12rpx 24rpx 20rpx;
  background: #fff;
  line-height: 1.5;
}
.history-mask {
  position: fixed;
  left: 0;
  right: 0;
  top: 0;
  bottom: 0;
  background: rgba(0, 0, 0, 0.4);
  z-index: 10;
  display: flex;
  align-items: flex-end;
}
.history-panel {
  width: 100%;
  height: 60vh;
  background: #fff;
  border-radius: 24rpx 24rpx 0 0;
  padding: 28rpx;
}
.history-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 20rpx;
}
.history-title {
  font-size: 30rpx;
  font-weight: 600;
}
.history-close {
  font-size: 25rpx;
  color: var(--primary);
}
.history-list {
  height: calc(60vh - 100rpx);
}
.history-item {
  padding: 24rpx 0;
  border-bottom: 1rpx solid #f0f2f6;
}
.history-item-title {
  display: block;
  font-size: 27rpx;
}
.history-item-time {
  display: block;
  font-size: 21rpx;
  color: var(--text-sub);
  margin-top: 8rpx;
}
.history-empty {
  text-align: center;
  font-size: 24rpx;
  color: var(--text-sub);
  padding: 60rpx 0;
}
</style>
