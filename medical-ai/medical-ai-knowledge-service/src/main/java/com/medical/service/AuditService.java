package com.medical.service;

/**
 * 审计日志写入（接口设计 0.1）：所有写操作记录 operator / operation / target / detail / ip。
 * detail 统一脱敏，禁止写入密码、token 与患者身份信息。
 */
public interface AuditService {

    void record(String operation, String targetType, String targetId, String detail);

}
