package com.medical.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;
import lombok.Data;

/**
 * 系统操作日志（第二阶段起所有写操作落审计）。
 * 只存登录名、操作、目标、IP、时间，不存患者身份信息。
 */
@TableName("sys_audit_log")
@Data
public class SysAuditLog {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;
    private String operator;
    private String operation;
    private String targetType;
    private String targetId;
    private String detail;
    private String ip;
    private LocalDateTime createTime;
}
