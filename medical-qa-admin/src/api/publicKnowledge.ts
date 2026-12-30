import { get } from '@/utils/request'
import type { CategoryNode, DocumentVO, PageResult, PublicSearchItem } from '@/types/models'

/** C 端公开只读接口（免认证），后台用于「C 端效果预览」。 */
export const publicKnowledgeApi = {
  categories: (params: Record<string, unknown> = {}) => get<CategoryNode[]>('/knowledge/public/categories', params),
  document: (id: string | number) => get<DocumentVO>(`/knowledge/public/document/${id}`),
  search: (params: Record<string, unknown>) => get<PageResult<PublicSearchItem>>('/knowledge/public/search', params)
}
