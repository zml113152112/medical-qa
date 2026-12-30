import axios from 'axios'
import type { AxiosRequestConfig, InternalAxiosRequestConfig } from 'axios'
import { ElMessage } from 'element-plus'
import { ERROR_CODE_TEXT } from './constants'

declare module 'axios' {
  export interface AxiosRequestConfig {
    /** 为 true 时不弹全局错误提示（例如后台轮询） */
    silent?: boolean
  }
}

const TOKEN_KEY = 'mqa_admin_token'
const USER_KEY = 'mqa_admin_user'

/** 后端统一响应结构（ApiResponse：httpCode 为 HTTP 语义状态码，code 为业务响应码） */
export interface ApiResult<T = unknown> {
  httpCode?: number
  code: number
  success?: boolean
  message?: string
  data: T
  timestamp?: number
}

/** 登录用户信息（/auth/login 与 /auth/current 返回） */
export interface UserInfo {
  id?: string | number
  username?: string
  nickname?: string
  roleCode?: string
  permissions?: string[]
  [key: string]: unknown
}

export interface LoginResult {
  token: string
  user: UserInfo
}

export function getToken(): string {
  return localStorage.getItem(TOKEN_KEY) || ''
}

export function setToken(token: string): void {
  localStorage.setItem(TOKEN_KEY, token || '')
}

export function clearToken(): void {
  localStorage.removeItem(TOKEN_KEY)
  localStorage.removeItem(USER_KEY)
}

export function getCachedUser(): UserInfo | null {
  try {
    return JSON.parse(localStorage.getItem(USER_KEY) || 'null') as UserInfo | null
  } catch {
    return null
  }
}

export function setCachedUser(user: UserInfo | null): void {
  localStorage.setItem(USER_KEY, JSON.stringify(user || null))
}

let unauthorizedHandler: (() => void) | null = null

export function onUnauthorized(handler: () => void): void {
  unauthorizedHandler = handler
}

const service = axios.create({
  baseURL: import.meta.env.VITE_API_BASE || '/api/v1',
  timeout: 60000
})

service.interceptors.request.use((config: InternalAxiosRequestConfig) => {
  const token = getToken()
  if (token) config.headers.Authorization = `Bearer ${token}`
  config.silent = config.silent === true
  return config
})

service.interceptors.response.use(
  (response) => {
    // 文件下载等二进制响应直接返回原始 response
    if (response.config.responseType === 'blob') return response
    const body = (response.data || {}) as ApiResult
    if (body.code === 200) return body.data as never
    const code = body.code
    const message = body.message || ERROR_CODE_TEXT[code] || `请求失败(code=${code})`
    if (code === 401) {
      clearToken()
      if (unauthorizedHandler) unauthorizedHandler()
    }
    if (!response.config.silent) ElMessage.error(message)
    const error = new Error(message) as Error & { code?: number; resultMessage?: string }
    error.code = code
    error.resultMessage = message
    return Promise.reject(error)
  },
  (error) => {
    const body = error?.response?.data as ApiResult | undefined
    const message = (body && typeof body.message === 'string' && body.message)
      || (error?.response
        ? (error.response.status === 429
          ? '请求过于频繁，请稍后重试'
          : error.response.status === 503
            ? '服务暂时不可用，请稍后重试'
            : `网络异常(HTTP ${error.response.status})`)
        : error?.code === 'ECONNABORTED'
          ? '请求超时，请稍后重试'
          : '无法连接后端服务，请检查服务是否已启动')
    if (!error.config?.silent) ElMessage.error(message)
    return Promise.reject(new Error(message))
  }
)

function request<T>(config: AxiosRequestConfig): Promise<T> {
  return service.request(config) as unknown as Promise<T>
}

/** 统一 GET，params 中的空值自动剔除。 */
export function get<T = unknown>(url: string, params: object = {}, config: AxiosRequestConfig = {}): Promise<T> {
  const cleaned = Object.fromEntries(
    Object.entries(params).filter(([, v]) => v !== '' && v !== null && v !== undefined)
  )
  return request<T>({ url, method: 'GET', params: cleaned, ...config })
}

export function post<T = unknown>(url: string, data?: unknown, config: AxiosRequestConfig = {}): Promise<T> {
  return request<T>({ url, method: 'POST', data, ...config })
}

export function put<T = unknown>(url: string, data?: unknown, config: AxiosRequestConfig = {}): Promise<T> {
  return request<T>({ url, method: 'PUT', data, ...config })
}

export function del<T = unknown>(url: string, config: AxiosRequestConfig = {}): Promise<T> {
  return request<T>({ url, method: 'DELETE', ...config })
}

export function upload<T = unknown>(url: string, formData: FormData, config: AxiosRequestConfig = {}): Promise<T> {
  return request<T>({
    url,
    method: 'POST',
    data: formData,
    headers: { 'Content-Type': 'multipart/form-data' },
    timeout: 120000,
    ...config
  })
}

export default service
