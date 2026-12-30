package com.medical.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.medical.entity.SysRolePermission;
import org.apache.ibatis.annotations.Mapper;

/** sys_role_permission 角色权限关联 */
@Mapper
public interface SysRolePermissionMapper extends BaseMapper<SysRolePermission> {
}
