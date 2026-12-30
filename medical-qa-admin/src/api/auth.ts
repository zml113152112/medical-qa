import { get, post } from '@/utils/request'
import type { LoginResult, UserInfo } from '@/utils/request'

export interface LoginPayload {
  username: string
  password: string
}

export const authApi = {
  login: (data: LoginPayload) => post<LoginResult>('/auth/login', data),
  logout: () => post<void>('/auth/logout'),
  current: () => get<UserInfo>('/auth/current')
}
