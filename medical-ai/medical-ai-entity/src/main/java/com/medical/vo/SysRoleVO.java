package com.medical.vo;

import java.time.LocalDateTime;
import java.util.List;
import lombok.Data;

/** 管理端角色视图（含已分配权限与关联用户数） */
@Data
public class SysRoleVO {

    /** 雪花主键以字符串返回，避免前端 JS 精度丢失 */
    private String id;
    private String roleCode;
    private String roleName;
    private String description;
    /** 内置角色不可删除、不可改编码 */
    private boolean builtin;
    private long userCount;
    private List<Long> permissionIds;
    private List<String> permissionCodes;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
