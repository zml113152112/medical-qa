package com.medical.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.medical.entity.SysAuditLog;
import org.apache.ibatis.annotations.Mapper;

/** sys_audit_log（第二阶段所有写操作落审计） */
@Mapper
public interface SysAuditLogMapper extends BaseMapper<SysAuditLog> {
}
