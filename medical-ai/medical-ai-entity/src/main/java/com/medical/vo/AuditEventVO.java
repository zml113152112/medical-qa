package com.medical.vo;

import lombok.Data;

/** ES 平台操作日志分页项（兼容既有 AuditLogVO 字段） */
@Data
public class AuditEventVO {
    private String id;
    private String operator;
    private String operation;
    private String targetType;
    private String targetId;
    private String detail;
    private String ip;
    private String createTime;
    private String service;
    private String httpMethod;
    private String requestPath;
    private String result;
    private Integer durationMs;
}
