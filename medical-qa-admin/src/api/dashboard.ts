import { get } from '@/utils/request'
import type { AuditLogVO, DashboardOverview, PageResult } from '@/types/models'

export const dashboardApi = {
  // 30. 统计看板
  overview: () => get<DashboardOverview>('/knowledge/dashboard/overview'),
  // 31. 审计日志分页
  auditLog: (params: Record<string, unknown> = {}) =>
    get<PageResult<AuditLogVO>>('/knowledge/audit-log/page', params)
}
