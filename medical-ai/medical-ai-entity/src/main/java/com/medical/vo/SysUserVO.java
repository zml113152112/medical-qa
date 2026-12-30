package com.medical.vo;

import java.time.LocalDateTime;
import lombok.Data;

/** 管理端用户列表 / 详情视图（不返回 password_hash） */
@Data
public class SysUserVO {

    /** 雪花主键以字符串返回，避免前端 JS 精度丢失 */
    private String id;
    private String username;
    private String nickname;
    private String roleId;
    private String roleCode;
    private String roleName;
    private String status;
    private LocalDateTime lastLoginTime;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
