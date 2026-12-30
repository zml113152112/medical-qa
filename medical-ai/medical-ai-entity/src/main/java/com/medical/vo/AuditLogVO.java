package com.medical.vo;

import lombok.Data;

/** GET /api/v1/knowledge/audit-log/page 的 records[] 元素（detail 已脱敏） */
@Data
public class AuditLogVO {

    private String operator;
    private String operation;
    private String targetType;
    private String targetId;
    private String detail;
    private String ip;
    private String createTime;
}
