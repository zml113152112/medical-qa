package com.medical.vo;

import lombok.Data;

/** POST /api/v1/auth/login 响应 */
@Data
public class LoginVO {

    private String token;
    private String tokenType;
    private long expiresIn;
    private UserInfo user;

    @Data
    public static class UserInfo {
        private String id;
        private String username;
        private String nickname;
        private String roleCode;
        private String roleName;
        /** 角色拥有的权限编码列表（RBAC，来自 sys_role_permission） */
        private java.util.List<String> permissions;

        public java.util.List<String> getPermissions() { return permissions; }
    }
}
