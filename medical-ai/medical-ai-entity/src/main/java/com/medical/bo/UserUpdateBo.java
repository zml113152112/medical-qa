package com.medical.bo;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/** 管理端修改用户请求（PUT /api/v1/admin/users/{id}）：昵称 / 角色 / 状态 */
@Data
public class UserUpdateBo {

    @Size(max = 64, message = "昵称长度不能超过 64")
    private String nickname;

    @NotBlank(message = "角色不能为空")
    private String roleCode;

    /** ENABLED / DISABLED */
    private String status;
}
