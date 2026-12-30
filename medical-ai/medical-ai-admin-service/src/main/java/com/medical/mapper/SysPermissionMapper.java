package com.medical.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.medical.entity.SysPermission;
import org.apache.ibatis.annotations.Mapper;

/** sys_permission 权限点 */
@Mapper
public interface SysPermissionMapper extends BaseMapper<SysPermission> {
}
