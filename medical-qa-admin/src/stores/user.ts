import { defineStore } from 'pinia'
import { authApi, type LoginPayload } from '@/api/auth'
import {
  getToken,
  setToken,
  clearToken,
  getCachedUser,
  setCachedUser,
  type LoginResult,
  type UserInfo
} from '@/utils/request'

interface UserState {
  token: string
  user: UserInfo | null
  permissions: string[]
}

export const useUserStore = defineStore('user', {
  state: (): UserState => ({
    token: getToken(),
    user: getCachedUser(),
    permissions: getCachedUser()?.permissions || []
  }),
  getters: {
    logged: (state): boolean => Boolean(state.token),
    roleCode: (state): string => state.user?.roleCode || '',
    isAdmin: (state): boolean => state.user?.roleCode === 'ADMIN',
    displayName: (state): string => state.user?.nickname || state.user?.username || '未登录'
  },
  actions: {
    async login(payload: LoginPayload): Promise<LoginResult> {
      const data = await authApi.login(payload)
      this.token = data.token
      this.user = data.user
      this.permissions = data.user?.permissions?.length
        ? data.user.permissions
        : [data.user?.roleCode].filter((v): v is string => Boolean(v))
      setToken(data.token)
      setCachedUser({ ...data.user, permissions: this.permissions })
      return data
    },
    async fetchCurrent(): Promise<UserInfo> {
      const data = await authApi.current()
      this.user = data
      this.permissions = data.permissions || [data.roleCode].filter((v): v is string => Boolean(v))
      setCachedUser(data)
      return data
    },
    hasRole(...roles: string[]): boolean {
      if (!roles.length) return true
      return roles.includes(this.roleCode) || roles.some((r) => this.permissions.includes(r))
    },
    async logout(): Promise<void> {
      try {
        await authApi.logout()
      } catch {
        // 退出接口失败也要清理本地登录态
      }
      this.$reset()
      clearToken()
    }
  }
})
