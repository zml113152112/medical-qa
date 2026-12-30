package com.medical.security;

import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

/** 当前登录用户（token 对应的会话信息，仅存登录名/角色，不存患者身份信息）。 */
@Getter
@Setter
public class LoginUser {

    private Long id;
    private Long roleId;
    private String username;
    private String nickname;
    private String roleCode;
    private String roleName;
    private String token;
    private LocalDateTime expireAt;
}
