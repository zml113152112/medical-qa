import { get, post, put } from '@/utils/request'
import type { ChunkVO, PageResult } from '@/types/models'

const BASE = '/knowledge'

export const chunkApi = {
  // 12. 切片分页
  page: (documentId: string | number, params: Record<string, unknown> = {}) =>
    get<PageResult<ChunkVO>>(`${BASE}/document/${documentId}/chunks`, params),
  // 13. 重新切片
  rebuild: (documentId: string | number, data: Record<string, unknown> = {}) =>
    post<Record<string, any>>(`${BASE}/document/${documentId}/chunk/rebuild`, data),
  // 14. 编辑切片
  update: (id: string | number, data: Record<string, unknown>) => put<ChunkVO>(`${BASE}/chunk/${id}`, data),
  // 15. 启用 / 停用切片
  changeStatus: (id: string | number, status: string) => put<void>(`${BASE}/chunk/${id}/status`, { status })
}
