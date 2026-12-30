<template>
  <view class="page">
    <view class="profile card">
      <image v-if="avatarDisplay" class="avatar-img" :src="avatarDisplay" mode="aspectFill" />
      <image v-else class="avatar-img" src="/static/images/avatar-default.png" mode="aspectFill" />
      <view class="profile-info">
        <template v-if="user">
          <text class="nick">{{ user.nickname || '微信用户' }}</text>
          <text class="sub">{{ userDesc }}</text>
        </template>
        <template v-else>
          <text class="nick">未登录</text>
          <text class="sub">登录后可保存昵称、头像、性别与手机号；仅保存科普服务所需的最小信息</text>
        </template>
      </view>
    </view>

    <view class="card action-card">
      <button v-if="!user" class="primary-btn" :loading="logging" @tap="login">
        {{ isWeixinMini ? '微信一键登录' : '登录（H5 演示）' }}
      </button>
      <view v-else class="action-row">
        <button class="ghost-btn" @tap="openProfile">编辑资料</button>
        <button class="ghost-btn danger-text" @tap="logout">退出登录</button>
      </view>
      <text class="login-hint">{{ loginHint }}</text>
    </view>

    <view class="card stat-card">
      <view class="stat-row">
        <view class="stat-item"><text class="stat-num">{{ favorites.length }}</text><text class="stat-label">收藏知识</text></view>
        <view class="stat-item"><text class="stat-num">{{ recentCount }}</text><text class="stat-label">最近搜索</text></view>
        <view class="stat-item"><text class="stat-num">{{ sessionId ? 1 : 0 }}</text><text class="stat-label">当前会话</text></view>
      </view>
      <text class="api-line">服务地址：{{ apiBaseDisplay }}</text>
    </view>

    <view class="menu card">
      <view v-for="item in menus" :key="item.key" class="menu-item" @tap="onMenu(item)">
        <image class="menu-icon" :src="item.icon" mode="aspectFit" />
        <text class="menu-name">{{ item.name }}</text>
        <text v-if="item.key === 'favorite' && favorites.length" class="menu-badge">{{ favorites.length }}</text>
        <text class="menu-arrow">›</text>
      </view>
    </view>

    <view class="card stat-card">
      <text class="section-title">使用说明</text>
      <text class="stat-text">本项目定位为健康知识科普工具，不提供医疗诊断、处方、个体化治疗方案，不替代医生。百科与检索内容均来自已审核并发布的知识库，AI 回答附带科普用途声明与参考资料。</text>
    </view>

    <!-- 收藏列表面板 -->
    <view v-if="showFavorites" class="mask" @tap="showFavorites = false">
      <view class="panel" @tap.stop>
        <view class="panel-head">
          <text class="panel-title">收藏知识（{{ favorites.length }}）</text>
          <text class="panel-action" @tap="clearFavorites">清空</text>
          <text class="panel-action" @tap="showFavorites = false">关闭</text>
        </view>
        <scroll-view scroll-y class="panel-list">
          <view v-for="f in favorites" :key="f.documentId" class="fav-item" @tap="openFavorite(f)">
            <text class="fav-title">{{ f.title }}</text>
            <text class="fav-meta">{{ f.publisher }} · {{ f.version }} · {{ f.time }}</text>
          </view>
          <view v-if="!favorites.length" class="panel-empty">暂无收藏，可在知识详情或检索结果中点 ☆ 收藏</view>
        </scroll-view>
      </view>
    </view>

    <!-- 编辑资料面板 -->
    <view v-if="showProfile" class="mask" @tap="showProfile = false">
      <view class="panel panel-tall" @tap.stop>
        <view class="panel-head">
          <text class="panel-title">编辑资料</text>
          <text class="panel-action" @tap="showProfile = false">关闭</text>
        </view>
        <scroll-view scroll-y class="panel-list">
          <view class="form-row">
            <text class="form-label">头像</text>
            <view class="form-avatar-wrap">
              <image v-if="editAvatarDisplay" class="form-avatar" :src="editAvatarDisplay" mode="aspectFill" />
              <image v-else class="form-avatar" src="/static/images/avatar-default.png" mode="aspectFill" />
              <!-- #ifdef MP-WEIXIN -->
              <button class="mini-btn" open-type="chooseAvatar" @chooseavatar="onChooseAvatar">选择微信头像</button>
              <!-- #endif -->
              <!-- #ifndef MP-WEIXIN -->
              <button class="mini-btn" @tap="chooseAvatarH5">选择图片</button>
              <!-- #endif -->
            </view>
          </view>
          <view class="form-row">
            <text class="form-label">昵称</text>
            <input class="form-input" type="nickname" :value="editForm.nickname" maxlength="64"
                   placeholder="请输入昵称" @input="onNicknameInput" />
          </view>
          <view class="form-row">
            <text class="form-label">性别</text>
            <picker class="form-picker" :range="genderOptions" :value="editForm.gender" @change="onGenderChange">
              <view class="picker-value">{{ genderOptions[editForm.gender] || '未设置' }} ›</view>
            </picker>
          </view>
          <view class="form-row">
            <text class="form-label">地区</text>
            <picker class="form-picker" mode="region" :value="editForm.region" @change="onRegionChange">
              <view class="picker-value">{{ regionText || '未设置' }} ›</view>
            </picker>
          </view>
          <view class="form-row">
            <text class="form-label">手机号</text>
            <view class="phone-row">
              <text v-if="user && user.phone" class="picker-value">{{ maskPhone(user.phone) }}</text>
              <!-- #ifdef MP-WEIXIN -->
              <button class="mini-btn" open-type="getPhoneNumber" @getphonenumber="onGetPhoneNumber">
                {{ user && user.phone ? '更换手机号' : '授权手机号' }}
              </button>
              <!-- #endif -->
              <!-- #ifndef MP-WEIXIN -->
              <text v-if="!user || !user.phone" class="form-tip">仅微信小程序内可授权手机号</text>
              <!-- #endif -->
            </view>
          </view>
          <text class="form-tip">资料仅用于科普服务内的个人展示，不用于诊断或对外提供；昵称、头像需你主动填写后才会保存，手机号需微信授权后才会保存。</text>
          <button class="primary-btn save-btn" :loading="saving" @tap="saveProfile">保存资料</button>
        </scroll-view>
      </view>
    </view>

    <view class="disclaimer">{{ disclaimer }}</view>
  </view>
</template>

<script>
import { DISCLAIMER, STORAGE_KEYS } from '../../utils/constants'
import {
  getFavorites, getRecentSearch, getCustomApiBaseUrl, setApiBaseUrl, getApiBaseUrl,
  getMiniToken, setMiniToken, clearMiniToken,
  getCachedMiniUser, setCachedMiniUser, clearCachedMiniUser,
  getDeviceId, resolveAssetUrl
} from '../../utils/storage'
import { miniApi, uploadAvatar } from '../../services/api'

const TEXTS = {
  privacy:
    '隐私政策\n\n1. 本小程序不采集姓名、身份证号、病历等不必要的患者敏感信息；\n2. 登录后仅保存微信公开资料（openid、昵称、头像、性别、地区）与你主动授权的手机号；\n3. 本地仅保存登录令牌、会话标识、收藏知识、最近搜索与反馈标记；\n4. 提问在进入检索与模型前会进行敏感信息脱敏；\n5. 正式版本上线前将补充完整合规文本。',
  agreement:
    '用户协议\n\n1. 本小程序仅提供健康知识科普，不构成医疗建议；\n2. 用户不得将内容用于诊断、处方或替代医生意见；\n3. 出现不适或急症请及时就医；\n4. 正式版本上线前将补充完整合规文本。',
  about:
    '关于我们\n\n医疗健康知识 AI 问答小程序（Medical QA）\n版本 1.0.0\n后端：Spring Boot 3.5.6 / Java 21 · PostgreSQL + pgvector\n用户端：uni-app + Vue3 + Vite（微信小程序）\n\n系统结合经过审核的医学知识库与大模型接口，生成通俗易懂的健康科普回答并展示参考资料来源。'
}

export default {
  data() {
    return {
      disclaimer: DISCLAIMER,
      favorites: [],
      recentCount: 0,
      sessionId: '',
      apiBaseDisplay: '',
      showFavorites: false,
      showProfile: false,
      logging: false,
      saving: false,
      user: null,
      wechatConfigured: null,
      genderOptions: ['未设置', '男', '女'],
      editForm: {
        nickname: '',
        gender: 0,
        region: [],
        localAvatar: ''
      },
      menus: [
        { key: 'history', name: '历史问答', icon: '/static/icons/m-history.png' },
        { key: 'search', name: '知识检索', icon: '/static/icons/m-search.png' },
        { key: 'favorite', name: '收藏知识', icon: '/static/icons/m-favorite.png' },
        { key: 'feedback', name: '意见反馈', icon: '/static/icons/m-feedback.png' },
        { key: 'apiBase', name: '服务地址设置', icon: '/static/icons/m-api.png' },
        { key: 'privacy', name: '隐私政策', icon: '/static/icons/m-privacy.png' },
        { key: 'agreement', name: '用户协议', icon: '/static/icons/m-agreement.png' },
        { key: 'about', name: '关于我们', icon: '/static/icons/m-about.png' }
      ]
    }
  },
  computed: {
    isWeixinMini() {
      // #ifdef MP-WEIXIN
      return true
      // #endif
      // #ifndef MP-WEIXIN
      return false
      // #endif
    },
    avatarDisplay() {
      return this.user && this.user.avatarUrl ? resolveAssetUrl(this.user.avatarUrl) : ''
    },
    editAvatarDisplay() {
      if (this.editForm.localAvatar) return this.editForm.localAvatar
      return this.user && this.user.avatarUrl ? resolveAssetUrl(this.user.avatarUrl) : ''
    },
    userDesc() {
      if (!this.user) return ''
      const parts = []
      parts.push('openid ' + this.maskOpenid(this.user.openid))
      if (this.user.phone) parts.push('手机号 ' + this.maskPhone(this.user.phone))
      return parts.join(' · ')
    },
    loginHint() {
      if (this.wechatConfigured === false) {
        return '当前后端未配置微信 AppID/Secret，使用本地演示登录（按设备标识创建用户）；配置 WECHAT_APPID / WECHAT_APP_SECRET 后自动切换为真实微信登录。'
      }
      if (this.user) {
        return '已登录：首次登录会自动创建账号，可在「编辑资料」中修改昵称、头像、性别、地区并授权手机号。'
      }
      return '使用微信登录后可保存资料；不会采集姓名、病历等患者敏感信息。'
    },
    regionText() {
      const region = this.editForm.region || []
      return region.filter(Boolean).join(' ')
    }
  },
  onShow() {
    this.refresh()
    this.loadConfig()
  },
  methods: {
    refresh() {
      this.favorites = getFavorites()
      this.recentCount = getRecentSearch().length
      this.sessionId = uni.getStorageSync(STORAGE_KEYS.currentSession) || ''
      this.apiBaseDisplay = getCustomApiBaseUrl() || getApiBaseUrl() + '（默认）'
      this.refreshUser()
    },
    async loadConfig() {
      try {
        const cfg = await miniApi.config()
        this.wechatConfigured = Boolean(cfg && cfg.wechatConfigured)
      } catch (e) {
        this.wechatConfigured = null
      }
    },
    async refreshUser() {
      const cached = getCachedMiniUser()
      if (cached) this.user = cached
      if (!getMiniToken()) {
        this.user = null
        return
      }
      try {
        const user = await miniApi.me()
        this.applyUser(user)
        setCachedMiniUser(user)
      } catch (e) {
        if (e && (e.code === 401 || e.code === 6005)) {
          this.user = null
          clearMiniToken()
          clearCachedMiniUser()
        }
      }
    },
    applyUser(user) {
      this.user = user || null
      if (user) {
        this.editForm.nickname = user.nickname || ''
        this.editForm.gender = typeof user.gender === 'number' ? user.gender : 0
        this.editForm.region = [user.province || '', user.city || '']
        this.editForm.localAvatar = ''
      }
    },
    async login() {
      if (this.logging) return
      this.logging = true
      try {
        if (this.isWeixinMini) {
          const code = await new Promise((resolve, reject) => {
            uni.login({
              provider: 'weixin',
              success: (res) => (res.code ? resolve(res.code) : reject(new Error('未获取到微信登录凭证'))),
              fail: () => reject(new Error('微信登录失败，请重试'))
            })
          })
          await this.doLogin(code, 'mp-weixin')
        } else {
          await this.doLogin(getDeviceId(), 'h5')
        }
      } catch (e) {
        uni.showToast({ title: (e && e.message) || '登录失败', icon: 'none' })
      } finally {
        this.logging = false
      }
    },
    async doLogin(code, platform) {
      const data = await miniApi.login({ code, platform, deviceId: getDeviceId() })
      setMiniToken(data.token)
      setCachedMiniUser(data.user)
      this.applyUser(data.user)
      uni.showToast({ title: data.newUser ? '登录成功，已创建账号' : '登录成功', icon: 'none' })
    },
    openProfile() {
      if (!this.user) {
        uni.showToast({ title: '请先登录', icon: 'none' })
        return
      }
      this.applyUser(this.user)
      this.showProfile = true
    },
    onNicknameInput(e) {
      this.editForm.nickname = (e.detail && e.detail.value) || ''
    },
    onGenderChange(e) {
      this.editForm.gender = Number(e.detail && e.detail.value) || 0
    },
    onRegionChange(e) {
      this.editForm.region = (e.detail && e.detail.value) || []
    },
    onChooseAvatar(e) {
      const url = e && e.detail && e.detail.avatarUrl
      if (url) this.editForm.localAvatar = url
    },
    chooseAvatarH5() {
      uni.chooseImage({
        count: 1,
        sizeType: ['compressed'],
        sourceType: ['album', 'camera'],
        success: (res) => {
          if (res.tempFilePaths && res.tempFilePaths[0]) {
            this.editForm.localAvatar = res.tempFilePaths[0]
          }
        }
      })
    },
    async saveProfile() {
      if (this.saving) return
      const nickname = (this.editForm.nickname || '').trim()
      if (!nickname) {
        uni.showToast({ title: '请输入昵称', icon: 'none' })
        return
      }
      this.saving = true
      try {
        if (this.editForm.localAvatar) {
          const uploaded = await uploadAvatar(this.editForm.localAvatar)
          this.applyUser(uploaded)
          setCachedMiniUser(uploaded)
        }
        const region = this.editForm.region || []
        const updated = await miniApi.updateProfile({
          nickname,
          gender: this.editForm.gender,
          province: region[0] || '',
          city: region[1] || ''
        })
        this.applyUser(updated)
        setCachedMiniUser(updated)
        this.showProfile = false
        uni.showToast({ title: '资料已保存', icon: 'none' })
      } catch (e) {
        uni.showToast({ title: (e && e.message) || '保存失败', icon: 'none' })
      } finally {
        this.saving = false
      }
    },
    async onGetPhoneNumber(e) {
      const detail = (e && e.detail) || {}
      if (!detail.code) {
        uni.showToast({ title: '已取消授权或未获取到手机号凭证', icon: 'none' })
        return
      }
      try {
        const user = await miniApi.bindPhone(detail.code)
        this.applyUser(user)
        setCachedMiniUser(user)
        uni.showToast({ title: '手机号已绑定', icon: 'none' })
      } catch (err) {
        uni.showToast({ title: (err && err.message) || '绑定失败', icon: 'none' })
      }
    },
    logout() {
      uni.showModal({
        title: '退出登录',
        content: '确定退出当前账号吗？退出后收藏等本机数据仍保留。',
        success: async (res) => {
          if (!res.confirm) return
          try {
            await miniApi.logout()
          } catch (e) { /* 令牌已失效时忽略 */ }
          clearMiniToken()
          clearCachedMiniUser()
          this.applyUser(null)
          this.showProfile = false
          uni.showToast({ title: '已退出登录', icon: 'none' })
        }
      })
    },
    maskOpenid(openid) {
      if (!openid) return '—'
      return openid.length <= 10 ? openid : openid.slice(0, 6) + '****' + openid.slice(-4)
    },
    maskPhone(phone) {
      if (!phone) return ''
      return phone.length < 7 ? phone : phone.slice(0, 3) + '****' + phone.slice(-4)
    },
    onMenu(item) {
      switch (item.key) {
        case 'history':
          uni.setStorageSync(STORAGE_KEYS.openHistory, '1')
          uni.switchTab({ url: '/pages/chat/chat' })
          break
        case 'search':
          uni.navigateTo({ url: '/pages/search/search' })
          break
        case 'favorite':
          this.showFavorites = true
          break
        case 'feedback':
          this.submitFeedback()
          break
        case 'apiBase':
          this.editApiBase()
          break
        default:
          uni.showModal({ title: item.name, content: TEXTS[item.key], showCancel: false })
      }
    },
    openFavorite(f) {
      this.showFavorites = false
      uni.navigateTo({ url: '/pages/detail/detail?id=' + encodeURIComponent(f.documentId) })
    },
    clearFavorites() {
      uni.showModal({
        title: '清空收藏',
        content: '确定清空本地收藏吗？',
        success: (res) => {
          if (!res.confirm) return
          try { uni.removeStorageSync(STORAGE_KEYS.favorites) } catch (e) {}
          this.refresh()
        }
      })
    },
    submitFeedback() {
      uni.showModal({
        title: '意见反馈',
        editable: true,
        placeholderText: '请描述使用问题或建议（仅保存在本机）',
        success: (res) => {
          if (!res.confirm || !res.content) return
          const list = uni.getStorageSync('mqa_feedback') || []
          list.unshift({ content: res.content, time: new Date().toISOString().slice(0, 16).replace('T', ' ') })
          try { uni.setStorageSync('mqa_feedback', list.slice(0, 20)) } catch (e) {}
          uni.showToast({ title: '反馈已保存到本机', icon: 'none' })
        }
      })
    },
    editApiBase() {
      uni.showModal({
        title: '服务地址设置',
        content: getCustomApiBaseUrl(),
        editable: true,
        placeholderText: '如 http://192.168.1.10:8088 或留空恢复默认',
        success: (res) => {
          if (!res.confirm) return
          const base = setApiBaseUrl(res.content || '')
          this.refresh()
          uni.showModal({
            title: '已保存',
            content: `当前接口地址：${base}\n真机调试还需在微信开发者工具勾选「不校验合法域名」或在小程序后台配置 request 合法域名。`,
            showCancel: false
          })
        }
      })
    }
  }
}
</script>

<style scoped>
.page { padding: 24rpx; }
.profile { display: flex; align-items: center; padding: 36rpx 28rpx; }
.avatar-img { width: 108rpx; height: 108rpx; border-radius: 50%; margin-right: 24rpx; flex-shrink: 0; background: #eef4ff; }
.profile-info { flex: 1; }
.nick { display: block; font-size: 32rpx; font-weight: 600; }
.sub { display: block; font-size: 22rpx; color: var(--text-sub); margin-top: 10rpx; line-height: 1.5; word-break: break-all; }
.action-card { padding: 24rpx 28rpx; }
.action-row { display: flex; gap: 20rpx; }
.primary-btn { background: var(--primary); color: #fff; font-size: 28rpx; border-radius: 999rpx; line-height: 80rpx; height: 80rpx; border: none; }
.primary-btn::after { border: none; }
.ghost-btn { flex: 1; background: var(--primary-light); color: var(--primary); font-size: 27rpx; border-radius: 999rpx; line-height: 68rpx; height: 68rpx; margin: 0; border: none; }
.ghost-btn::after { border: none; }
.ghost-btn.danger-text { background: #fff1f1; color: var(--danger); }
.login-hint { display: block; font-size: 21rpx; color: var(--text-sub); line-height: 1.6; margin-top: 16rpx; }
.stat-card { padding: 28rpx; }
.stat-row { display: flex; }
.stat-item { flex: 1; display: flex; flex-direction: column; align-items: center; }
.stat-num { font-size: 38rpx; font-weight: 700; color: var(--primary); }
.stat-label { font-size: 21rpx; color: var(--text-sub); margin-top: 6rpx; }
.api-line { display: block; font-size: 20rpx; color: var(--text-sub); margin-top: 24rpx; word-break: break-all; }
.stat-text { font-size: 25rpx; color: var(--text-sub); line-height: 1.8; }
.menu { padding: 8rpx 28rpx; }
.menu-item { display: flex; align-items: center; padding: 28rpx 0; border-bottom: 1rpx solid #f0f2f6; }
.menu-item:last-child { border-bottom: none; }
.menu-icon { width: 40rpx; height: 40rpx; margin-right: 20rpx; flex-shrink: 0; }
.menu-name { flex: 1; font-size: 28rpx; }
.menu-badge { font-size: 21rpx; color: #fff; background: var(--primary); border-radius: 999rpx; padding: 2rpx 14rpx; margin-right: 16rpx; }
.menu-arrow { color: #c2c9d6; font-size: 32rpx; }
.mask { position: fixed; left: 0; right: 0; top: 0; bottom: 0; background: rgba(0,0,0,0.4); z-index: 10; display: flex; align-items: flex-end; }
.panel { width: 100%; height: 60vh; background: #fff; border-radius: 24rpx 24rpx 0 0; padding: 28rpx; }
.panel-tall { height: 82vh; }
.panel-head { display: flex; align-items: center; margin-bottom: 20rpx; }
.panel-title { flex: 1; font-size: 30rpx; font-weight: 600; }
.panel-action { font-size: 24rpx; color: var(--primary); margin-left: 24rpx; }
.panel-list { height: calc(60vh - 100rpx); }
.panel-tall .panel-list { height: calc(82vh - 100rpx); }
.fav-item { padding: 24rpx 0; border-bottom: 1rpx solid #f0f2f6; }
.fav-title { display: block; font-size: 27rpx; }
.fav-meta { display: block; font-size: 21rpx; color: var(--text-sub); margin-top: 8rpx; }
.panel-empty { text-align: center; font-size: 24rpx; color: var(--text-sub); padding: 60rpx 0; }
.form-row { display: flex; align-items: center; padding: 22rpx 0; border-bottom: 1rpx solid #f0f2f6; }
.form-label { width: 120rpx; font-size: 27rpx; color: var(--text-main); flex-shrink: 0; }
.form-avatar-wrap { display: flex; align-items: center; flex: 1; }
.form-avatar { width: 96rpx; height: 96rpx; border-radius: 50%; margin-right: 20rpx; background: #eef4ff; flex-shrink: 0; }
.form-input { flex: 1; font-size: 27rpx; height: 64rpx; line-height: 64rpx; padding: 0 16rpx; background: #f7f9fc; border-radius: 12rpx; }
.form-picker { flex: 1; }
.picker-value { font-size: 27rpx; color: var(--text-main); }
.phone-row { display: flex; align-items: center; flex: 1; gap: 16rpx; flex-wrap: wrap; }
.mini-btn { margin: 0; font-size: 23rpx; line-height: 56rpx; height: 56rpx; padding: 0 24rpx; border-radius: 999rpx; background: var(--primary-light); color: var(--primary); border: none; }
.mini-btn::after { border: none; }
.form-tip { display: block; font-size: 21rpx; color: var(--text-sub); line-height: 1.6; margin: 20rpx 0; }
.save-btn { margin-top: 12rpx; }
</style>
