import { get } from '@/utils/request'
import type { DocumentVO, PageResult } from '@/types/models'

export const reviewApi = {
  // 19. 待审文档列表
  todo: (params: Record<string, unknown> = {}) => get<PageResult<DocumentVO>>('/knowledge/review/todo', params),
  // 20. 审核记录
  records: (documentId: string | number) =>
    get<Record<string, unknown>[]>(`/knowledge/document/${documentId}/reviews`)
}
