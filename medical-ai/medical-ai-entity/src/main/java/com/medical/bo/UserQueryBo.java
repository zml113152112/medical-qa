package com.medical.bo;

import lombok.Data;

/** GET /api/v1/admin/users 查询参数（后台用户分页）。 */
@Data
public class UserQueryBo {

    private int pageNum = 1;
    private int pageSize = 20;
    /** 用户名 / 昵称关键字 */
    private String keyword;
    /** 角色编码 */
    private String roleCode;
    /** ENABLED / DISABLED */
    private String status;
}
