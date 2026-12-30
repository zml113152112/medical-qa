package com.medical.bo;

import lombok.Data;

/** GET /api/v1/knowledge/audit-log/page 查询参数（管理端审计日志分页）。 */
@Data
public class AuditLogQueryBo {

    private String operator;
    private String operation;
    private String targetType;
    private String startTime;
    private String endTime;
    private int pageNum = 1;
    private int pageSize = 20;
}
