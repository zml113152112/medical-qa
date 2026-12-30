package com.medical.bo;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/** 管理端重置用户密码（PUT /api/v1/admin/users/{id}/password） */
@Data
public class PasswordResetBo {

    @NotBlank(message = "新密码不能为空")
    @Size(min = 8, max = 64, message = "密码长度需为 8~64 位")
    private String password;
}
