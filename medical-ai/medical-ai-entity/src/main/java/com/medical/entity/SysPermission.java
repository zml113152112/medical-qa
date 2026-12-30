package com.medical.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;
import lombok.Data;

/**
 * 权限点定义（RBAC：角色 - 权限）。
 * 权限点覆盖管理后台菜单与关键操作，按 module 分组展示，由 sys_role_permission 分配给角色。
 */
@TableName("sys_permission")
@Data
public class SysPermission {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;
    /** 权限编码，如 document:review / user:create */
    private String permCode;
    /** 权限名称（中文） */
    private String permName;
    /** 所属模块（中文分组名，便于前端分组展示） */
    private String module;
    /** MENU 菜单 / ACTION 操作 */
    private String permType;
    /** 关联的前端路由或后端接口（说明用） */
    private String resource;
    /** 关联的 HTTP 方法（可空） */
    private String httpMethod;
    private String description;
    private Integer sortOrder;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
