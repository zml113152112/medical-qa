import { get, post, put, del } from '@/utils/request'
import type { PageResult, TagStatsVO, TagVO } from '@/types/models'

const BASE = '/knowledge/tag'

export const tagApi = {
  // 26. 标签分页（keyword 前缀匹配，pageSize 上限 200）
  page: (params: Record<string, unknown> = {}) => get<PageResult<TagVO>>(BASE, params),
  // 26.1 标签选项（远程搜索，limit 上限 50）
  options: (params: Record<string, unknown> = {}) => get<TagVO[]>(`${BASE}/options`, params),
  // 27. 新增
  create: (data: Record<string, unknown>) => post<TagVO>(BASE, data),
  // 28. 修改
  update: (id: string | number, data: Record<string, unknown>) => put<TagVO>(`${BASE}/${id}`, data),
  // 28. 删除
  delete: (id: string | number) => del<void>(`${BASE}/${id}`),
  // 28.1 清理无引用自动标签
  cleanupOrphans: (params: { graceDays?: number; dryRun?: boolean } = {}) =>
    post<{ graceDays: number; dryRun: boolean; candidates: number; deleted: number }>(`${BASE}/cleanup-orphans`, null, { params }),
  // 28.2 合并标签
  merge: (data: { sourceId: string | number; targetId: string | number; dryRun?: boolean }) =>
    post<Record<string, any>>(`${BASE}/merge`, data),
  // 28.3 容量统计与热度 Top N
  stats: (hotLimit?: number) => get<TagStatsVO>(`${BASE}/stats`, hotLimit == null ? {} : { hotLimit })
}
