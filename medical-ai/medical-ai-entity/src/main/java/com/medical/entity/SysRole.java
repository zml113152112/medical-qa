package com.medical.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;
import lombok.Data;

/**
 * 角色信息（sql/init.sql 种子数据：ADMIN / REVIEWER / USER）。
 * 第二阶段开始用于后台登录与权限矩阵判断。
 */
@TableName("sys_role")
@Data
public class SysRole {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;
    private String roleCode;
    private String roleName;
    private String description;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
