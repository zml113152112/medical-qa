import { get, post, put, del } from '@/utils/request'
import type { CategoryNode } from '@/types/models'

const BASE = '/knowledge/category'

export const categoryApi = {
  // 21. 分类树
  tree: (params: Record<string, unknown> = {}) => get<CategoryNode[]>(`${BASE}/tree`, params),
  // 22. 新增
  create: (data: Record<string, unknown>) => post<CategoryNode>(BASE, data),
  // 23. 修改
  update: (id: string | number, data: Record<string, unknown>) => put<CategoryNode>(`${BASE}/${id}`, data),
  // 24. 删除
  delete: (id: string | number) => del<void>(`${BASE}/${id}`),
  // 25. 启用 / 停用
  changeStatus: (id: string | number, status: string) => put<void>(`${BASE}/${id}/status`, { status })
}
