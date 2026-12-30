package com.medical.bo;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;

/** 管理端新建/修改角色请求 */
@Data
public class RoleBo {

    @NotBlank(message = "角色编码不能为空")
    @Pattern(regexp = "^[A-Z][A-Z0-9_]{1,31}$", message = "角色编码需以大写字母开头，仅支持大写字母、数字、下划线，长度 2~32")
    private String roleCode;

    @NotBlank(message = "角色名称不能为空")
    @Size(max = 64, message = "角色名称长度不能超过 64")
    private String roleName;

    @Size(max = 256, message = "角色描述长度不能超过 256")
    private String description;
}
