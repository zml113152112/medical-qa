package com.medical.bo;

import lombok.Data;

/** GET /api/v1/admin/mini-users 查询参数（小程序用户分页）。 */
@Data
public class MiniUserQueryBo {

    private int pageNum = 1;
    private int pageSize = 20;
    /** 昵称 / openid / 手机号关键字 */
    private String keyword;
    /** ENABLED / DISABLED */
    private String status;
    /** mp-weixin / h5 */
    private String platform;
}
