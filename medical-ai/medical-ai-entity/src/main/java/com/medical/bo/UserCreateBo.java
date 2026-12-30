package com.medical.bo;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;

/** 管理端新建用户请求（POST /api/v1/admin/users） */
@Data
public class UserCreateBo {

    @NotBlank(message = "用户名不能为空")
    @Pattern(regexp = "^[A-Za-z][A-Za-z0-9_.-]{2,49}$", message = "用户名需以字母开头，长度 3~50，仅支持字母、数字、_ . -")
    private String username;

    @Size(max = 64, message = "昵称长度不能超过 64")
    private String nickname;

    @NotBlank(message = "密码不能为空")
    @Size(min = 8, max = 64, message = "密码长度需为 8~64 位")
    private String password;

    @NotBlank(message = "角色不能为空")
    private String roleCode;

    /** ENABLED / DISABLED，默认 ENABLED */
    private String status;
}
