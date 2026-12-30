package com.medical.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;
import lombok.Data;

/**
 * 小程序用户（C 端，微信登录 openid 唯一标识）。
 * 只保存科普服务所需的最小公开资料，不保存 session_key 等敏感凭据。
 */
@TableName("mini_user")
@Data
public class MiniUser {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    /** 微信小程序 openid（开发模式为 dev_ 前缀伪 openid） */
    private String openid;

    /** 微信开放平台 unionid（可空） */
    private String unionid;

    private String nickname;

    private String avatarUrl;

    /** 0 未知 / 1 男 / 2 女 */
    private Integer gender;

    private String province;

    private String city;

    private String phone;

    /** mp-weixin / h5 */
    private String platform;

    /** ENABLED / DISABLED */
    private String status;

    private Integer loginCount;

    private LocalDateTime lastLoginTime;

    private LocalDateTime createTime;

    private LocalDateTime updateTime;
}
