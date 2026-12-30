package com.medical.vo;

import lombok.Data;

/** 小程序用户信息（C 端与管理端共用；id 以字符串返回避免 JS 精度丢失）。 */
@Data
public class MiniUserVO {

    private String id;

    private String openid;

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

    private String lastLoginTime;

    private String createTime;

    private String updateTime;
}
