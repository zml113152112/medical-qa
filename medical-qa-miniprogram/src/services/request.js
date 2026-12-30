import { getApiBaseUrl, getMiniToken, clearMiniToken, clearCachedMiniUser } from '../utils/storage'

/** 携带后端业务码的错误对象，便于页面区分「网络异常」与「业务校验失败」 */
export class ApiError extends Error {
  constructor(message, code = -1, statusCode = 0) {
    super(message)
    this.name = 'ApiError'
    this.code = code
    this.statusCode = statusCode
  }
}

/** 常见业务码的前端友好提示（与后端 ResultCode 对齐，完整提示由页面按需覆盖） */
const CODE_MESSAGES = {
  400: '请求参数有误',
  401: '登录状态已失效',
  403: '没有访问权限',
  404: '内容不存在或已下线',
  3001: '文档不存在',
  3003: '知识不存在或已下线',
  3007: '文档状态不允许该操作',
  3010: '文件类型或大小不符合要求',
  3101: '向量维度与模型不一致',
  5001: '模型服务暂不可用'
}

/**
 * uni.request 统一封装：
 * - baseURL 可由「个人中心 → 服务地址」覆盖（真机调试）
 * - 统一处理后端 Result 结构 { code, message, data }
 * - 不向前端写入任何 API Key 或敏感凭据
 *
 * @returns {Promise<any>} 成功时 resolve data，失败时 reject ApiError
 */
export function request({ url, method = 'GET', data = {}, header = {}, timeout = 15000 } = {}) {
  const token = getMiniToken()
  return new Promise((resolve, reject) => {
    uni.request({
      url: `${getApiBaseUrl()}${url}`,
      method,
      data,
      timeout,
      header: {
        'Content-Type': 'application/json',
        ...(token ? { Authorization: `Bearer ${token}` } : {}),
        ...header
      },
      success: (res) => {
        const body = res.data
        if (res.statusCode >= 200 && res.statusCode < 300 && body && typeof body === 'object') {
          if (body.code === 200) {
            resolve(body.data)
          } else {
            // C 端令牌过期/失效：清理本地登录态，页面据 401 提示重新登录
            if (body.code === 401) {
              clearMiniToken()
              clearCachedMiniUser()
            }
            reject(new ApiError(body.message || CODE_MESSAGES[body.code] || `请求失败(${body.code})`, body.code, res.statusCode))
          }
        } else {
          const bizMessage = body && typeof body === 'object' ? body.message : ''
          reject(new ApiError(bizMessage || `服务异常(${res.statusCode})`, -1, res.statusCode))
        }
      },
      fail: () => reject(new ApiError('网络异常，请检查后端服务是否已启动', -1, 0))
    })
  })
}

export default request
