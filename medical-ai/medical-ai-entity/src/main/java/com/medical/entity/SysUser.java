package com.medical.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;
import lombok.Data;

/**
 * 用户信息。仅保存微信 openid 作为身份标识，不采集姓名、身份证、病历等患者敏感信息。
 * V2 新增 password_hash / last_login_time 支撑后台登录。
 */
@TableName("sys_user")
@Data
public class SysUser {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;
    private String username;
    private String nickname;
    private String openid;
    private Long roleId;
    /** ENABLED / DISABLED */
    private String status;
    /** 加盐哈希（BCrypt），禁止明文；不写入日志与审计 detail（V2） */
    private String passwordHash;
    /** 最近登录时间（V2） */
    private LocalDateTime lastLoginTime;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
