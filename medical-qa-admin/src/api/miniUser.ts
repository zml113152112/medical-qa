import { get, put, del } from '@/utils/request'
import type { PageResult, MiniUserVO } from '@/types/models'

const BASE = '/admin/mini-users'

/** 管理后台小程序用户管理（仅 ADMIN） */
export const miniUserApi = {
  page: (params: Record<string, unknown> = {}) => get<PageResult<MiniUserVO>>(BASE, params),
  detail: (id: string | number) => get<MiniUserVO>(`${BASE}/${id}`),
  updateStatus: (id: string | number, status: string) => put<MiniUserVO>(`${BASE}/${id}/status`, { status }),
  remove: (id: string | number) => del<boolean>(`${BASE}/${id}`)
}
