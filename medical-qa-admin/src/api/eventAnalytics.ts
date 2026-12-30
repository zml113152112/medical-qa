import { get, post } from '@/utils/request'
import type { AuditLogVO, PageResult, SearchGapVO } from '@/types/models'

export const eventAnalyticsApi = {
  // 40.1 搜索空白与低命中词聚合
  searchGaps: (params: { days?: number; minCount?: number; size?: number } = {}) =>
    get<SearchGapVO>('/knowledge/analytics/search-gaps', params),
  // 40.2 生成采集建议草稿（人工确认，不自动采集发布）
  createDraft: (body: { keyword: string; categoryType?: string }) =>
    post<{ status: string; keyword: string; file: string; hint: string }>(
      '/knowledge/analytics/search-gap/draft',
      body
    ),
  // 40.3 ES 平台操作日志分页
  auditPage: (params: Record<string, unknown> = {}) =>
    get<PageResult<AuditLogVO>>('/knowledge/audit/event-page', params)
}
