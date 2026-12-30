import { get, post, put, del } from '@/utils/request'
import type { PageResult, SysUserVO, SysRoleVO, SysPermissionVO } from '@/types/models'

const USER_BASE = '/admin/users'
const ROLE_BASE = '/admin/roles'
const PERM_BASE = '/admin/permissions'

/** 管理后台用户管理（仅 ADMIN） */
export const userApi = {
  page: (params: Record<string, unknown> = {}) => get<PageResult<SysUserVO>>(USER_BASE, params),
  create: (data: Record<string, unknown>) => post<SysUserVO>(USER_BASE, data),
  update: (id: string | number, data: Record<string, unknown>) => put<SysUserVO>(`${USER_BASE}/${id}`, data),
  updateStatus: (id: string | number, status: string) => put<boolean>(`${USER_BASE}/${id}/status`, { status }),
  resetPassword: (id: string | number, password: string) => put<boolean>(`${USER_BASE}/${id}/password`, { password }),
  remove: (id: string | number) => del<boolean>(`${USER_BASE}/${id}`)
}

/** 管理后台角色与授权（仅 ADMIN） */
export const roleApi = {
  list: () => get<SysRoleVO[]>(ROLE_BASE),
  create: (data: Record<string, unknown>) => post<SysRoleVO>(ROLE_BASE, data),
  update: (id: string | number, data: Record<string, unknown>) => put<SysRoleVO>(`${ROLE_BASE}/${id}`, data),
  remove: (id: string | number) => del<boolean>(`${ROLE_BASE}/${id}`),
  assignPermissions: (id: string | number, permissionIds: Array<string | number>) =>
    put<SysRoleVO>(`${ROLE_BASE}/${id}/permissions`, { permissionIds })
}

/** 权限点清单（仅 ADMIN） */
export const permissionApi = {
  list: () => get<SysPermissionVO[]>(PERM_BASE)
}
