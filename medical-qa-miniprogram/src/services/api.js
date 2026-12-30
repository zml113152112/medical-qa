import { request, ApiError } from './request'
import { getApiBaseUrl, getMiniToken } from '../utils/storage'

/** 系统接口（需求文档 7.1） */
export const systemApi = {
  health: () => request({ url: '/system/health' }),
  info: () => request({ url: '/system/info' })
}

/** AI 问答接口（需求文档 7.2） */
export const aiApi = {
  chat: (sessionId, question) =>
    request({ url: '/ai/chat', method: 'POST', data: { sessionId, question } }),
  history: (limit = 20) => request({ url: '/ai/history', data: { limit } }),
  session: (id) => request({ url: `/ai/session/${encodeURIComponent(id)}` }),
  deleteSession: (id) => request({ url: `/ai/session/${encodeURIComponent(id)}`, method: 'DELETE' })
}

/**
 * C 端公开只读接口（第二阶段接口设计 2.16 的 32~34），免认证、强制白名单过滤：
 * 只返回审核通过 + 已发布 + 有效期内 + 启用分类的知识，不返回草稿/驳回/下线/过期内容。
 * 小程序百科、搜索、详情、推荐的数据源统一走这里。
 */
export const publicApi = {
  categories: (categoryType) =>
    request({ url: '/knowledge/public/categories', data: categoryType ? { categoryType } : {} }),
  document: (id) =>
    request({ url: `/knowledge/public/document/${encodeURIComponent(id)}` }),
  search: ({ keyword, categoryType, pageNum = 1, pageSize = 20 } = {}) =>
    request({
      url: '/knowledge/public/search',
      data: {
        keyword,
        ...(categoryType ? { categoryType } : {}),
        pageNum,
        pageSize
      }
    })
}

/**
 * 小程序用户接口（C 端）：微信登录、当前用户、资料修改、头像上传、手机号绑定、退出登录。
 * 令牌由后端 /api/v1/mini/auth/login 签发，request 会自动带上 Authorization: Bearer <token>。
 */
export const miniApi = {
  config: () => request({ url: '/mini/auth/config' }),
  login: (payload) => request({ url: '/mini/auth/login', method: 'POST', data: payload }),
  logout: () => request({ url: '/mini/auth/logout', method: 'POST' }),
  me: () => request({ url: '/mini/user/me' }),
  updateProfile: (data) => request({ url: '/mini/user/profile', method: 'PUT', data }),
  bindPhone: (code) => request({ url: '/mini/user/phone', method: 'POST', data: { code } })
}

/** 上传头像（multipart/form-data，字段名 file）；返回更新后的用户信息 */
export function uploadAvatar(filePath) {
  return new Promise((resolve, reject) => {
    const token = getMiniToken()
    uni.uploadFile({
      url: `${getApiBaseUrl()}/mini/user/avatar`,
      filePath,
      name: 'file',
      header: token ? { Authorization: `Bearer ${token}` } : {},
      success: (res) => {
        let body = res.data
        try {
          if (typeof res.data === 'string') body = JSON.parse(res.data)
        } catch (e) {
          body = null
        }
        if (res.statusCode >= 200 && res.statusCode < 300 && body && body.code === 200) {
          resolve(body.data)
        } else {
          reject(new ApiError((body && body.message) || '头像上传失败', (body && body.code) || -1, res.statusCode))
        }
      },
      fail: () => reject(new ApiError('头像上传失败，请检查网络', -1, 0))
    })
  })
}

export default { systemApi, aiApi, publicApi, miniApi, uploadAvatar }
