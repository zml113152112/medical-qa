package com.medical.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;
import lombok.Data;

/** 角色-权限关联（RBAC）。一个角色可拥有多个权限点，用户通过 sys_user.role_id 继承角色权限。 */
@TableName("sys_role_permission")
@Data
public class SysRolePermission {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;
    private Long roleId;
    private Long permissionId;
    private LocalDateTime createTime;
}
