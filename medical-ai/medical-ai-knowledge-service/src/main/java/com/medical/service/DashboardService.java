package com.medical.service;

import com.medical.common.PageResult;
import com.medical.vo.AuditLogVO;
import com.medical.vo.DashboardVO;

/** 统计看板与审计日志（接口设计 2.15）。 */
public interface DashboardService {

    DashboardVO overview();

    PageResult<AuditLogVO> auditLogPage(String operator, String operation, String targetType, String startTime, String endTime, int pageNum, int pageSize);

}
