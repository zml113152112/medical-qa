package com.medical.bo;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

/** POST /api/v1/auth/login */
@Data
public class LoginBo {

    @NotBlank(message = "用户名不能为空")
    private String username;

    @NotBlank(message = "密码不能为空")
    private String password;
}
