/**
 * 本地存储封装：只保存会话标识、收藏、最近搜索、服务地址与反馈标记，
 * 不采集姓名、身份证号、病历等患者敏感信息（需求文档 2.1 / 5.4 医疗安全约束）。
 */
import { API_BASE_URL, STORAGE_KEYS } from './constants'

function read(key, fallback) {
  try {
    const value = uni.getStorageSync(key)
    return value === '' || value === null || value === undefined ? fallback : value
  } catch (e) {
    return fallback
  }
}

function write(key, value) {
  try {
    uni.setStorageSync(key, value)
  } catch (e) {
    console.warn('[medical-qa] storage write failed', key)
  }
}

/**
 * 后端地址：优先使用「个人中心 → 服务地址」里用户填写的地址（真机调试用局域网 IP）。
 * H5 预览在 localhost 下走相对路径 /api/v1，由 vite proxy 转发，避免跨域与端口差异。
 */
export function getApiBaseUrl() {
  const custom = read(STORAGE_KEYS.apiBase, '')
  if (custom) return normalizeBase(custom)
  if (typeof window !== 'undefined' && window.location && window.location.hostname === 'localhost') {
    return '/api/v1'
  }
  return API_BASE_URL
}

export function normalizeBase(value) {
  let text = String(value || '').trim().replace(/\/+$/, '')
  if (!text) return API_BASE_URL
  if (!/^https?:\/\//i.test(text) && !text.startsWith('/')) text = 'http://' + text
  if (!text.endsWith('/api/v1')) text = text + '/api/v1'
  return text
}

export function setApiBaseUrl(value) {
  const normalized = normalizeBase(value)
  if (!value || !String(value).trim()) {
    try { uni.removeStorageSync(STORAGE_KEYS.apiBase) } catch (e) {}
  } else {
    write(STORAGE_KEYS.apiBase, normalized)
  }
  return normalized
}

export function getCustomApiBaseUrl() {
  return read(STORAGE_KEYS.apiBase, '')
}

/* ---------------- 收藏知识 ---------------- */

export function getFavorites() {
  const list = read(STORAGE_KEYS.favorites, [])
  return Array.isArray(list) ? list : []
}

export function isFavorite(documentId) {
  if (!documentId) return false
  return getFavorites().some((f) => String(f.documentId) === String(documentId))
}

export function toggleFavorite(item) {
  const list = getFavorites()
  const index = list.findIndex((f) => String(f.documentId) === String(item.documentId))
  if (index >= 0) {
    list.splice(index, 1)
  } else {
    list.unshift({
      documentId: String(item.documentId),
      title: item.title || item.documentTitle || '',
      publisher: item.publisher || '',
      version: item.version || '',
      time: new Date().toISOString().slice(0, 16).replace('T', ' ')
    })
  }
  write(STORAGE_KEYS.favorites, list.slice(0, 100))
  return index < 0
}

/* ---------------- 最近搜索 ---------------- */

export function getRecentSearch() {
  const list = read(STORAGE_KEYS.recentSearch, [])
  return Array.isArray(list) ? list : []
}

export function addRecentSearch(keyword) {
  const text = String(keyword || '').trim()
  if (!text) return getRecentSearch()
  const list = getRecentSearch().filter((k) => k !== text)
  list.unshift(text)
  const next = list.slice(0, 10)
  write(STORAGE_KEYS.recentSearch, next)
  return next
}

export function clearRecentSearch() {
  write(STORAGE_KEYS.recentSearch, [])
}

/* ---------------- 会话与反馈 ---------------- */

export function getHistoryCache() {
  const list = read(STORAGE_KEYS.historyCache, [])
  return Array.isArray(list) ? list : []
}

export function cacheHistory(sessions) {
  write(STORAGE_KEYS.historyCache, Array.isArray(sessions) ? sessions.slice(0, 20) : [])
}

export function saveRating(sessionId, index, value) {
  write('feedback_' + (sessionId || 'local') + '_' + index, value)
}

/* ---------------- 小程序用户（C 端登录态与资料） ---------------- */

export function getMiniToken() {
  return read(STORAGE_KEYS.miniToken, '')
}

export function setMiniToken(token) {
  if (token) {
    write(STORAGE_KEYS.miniToken, token)
  } else {
    try { uni.removeStorageSync(STORAGE_KEYS.miniToken) } catch (e) {}
  }
}

export function clearMiniToken() {
  setMiniToken('')
}

export function getCachedMiniUser() {
  return read(STORAGE_KEYS.miniUser, null)
}

export function setCachedMiniUser(user) {
  if (user) {
    write(STORAGE_KEYS.miniUser, user)
  } else {
    try { uni.removeStorageSync(STORAGE_KEYS.miniUser) } catch (e) {}
  }
}

export function clearCachedMiniUser() {
  setCachedMiniUser(null)
}

/** 本地设备标识：仅用于未配置微信凭据时的开发登录（H5 预览/本地联调），不含任何个人信息 */
export function getDeviceId() {
  let id = read(STORAGE_KEYS.deviceId, '')
  if (!id) {
    id = 'dev-' + Date.now().toString(36) + '-' + Math.random().toString(36).slice(2, 10)
    write(STORAGE_KEYS.deviceId, id)
  }
  return id
}

/**
 * 把后端返回的资源路径（如 /api/v1/mini/user/avatar/xxx.png）转成可访问地址：
 * 外链与 data URL 原样返回；站内路径按当前后端服务地址拼上协议与主机部分。
 * 这样 H5 预览（相对 /api/v1）与微信小程序（绝对 http://host:8088/api/v1）都能正确加载头像。
 */
export function resolveAssetUrl(path) {
  if (!path) return ''
  const text = String(path)
  if (/^(https?:)?\/\//i.test(text) || text.startsWith('data:')) return text
  const base = getApiBaseUrl()
  const origin = base.replace(/\/api\/v1\/?$/i, '')
  return origin + (text.startsWith('/') ? text : '/' + text)
}

export default {
  getApiBaseUrl,
  setApiBaseUrl,
  getCustomApiBaseUrl,
  getFavorites,
  isFavorite,
  toggleFavorite,
  getRecentSearch,
  addRecentSearch,
  clearRecentSearch,
  getHistoryCache,
  cacheHistory,
  saveRating,
  getMiniToken,
  setMiniToken,
  clearMiniToken,
  getCachedMiniUser,
  setCachedMiniUser,
  clearCachedMiniUser,
  getDeviceId,
  resolveAssetUrl
}
