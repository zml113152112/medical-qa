package com.medical.vo;

import lombok.Data;

/** 小程序登录响应（POST /api/v1/mini/auth/login）。 */
@Data
public class MiniLoginVO {

    /** C 端令牌，存 Redis medical:mini:token:<token>；请求头 Authorization: Bearer <token> */
    private String token;

    private String tokenType = "Bearer";

    /** 令牌有效期（秒） */
    private long expiresIn;

    /** 是否新注册用户 */
    private Boolean newUser;

    private MiniUserVO user;
}
