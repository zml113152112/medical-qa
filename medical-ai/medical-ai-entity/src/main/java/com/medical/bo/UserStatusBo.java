package com.medical.bo;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

/** 管理端启用/停用用户（PUT /api/v1/admin/users/{id}/status） */
@Data
public class UserStatusBo {

    @NotBlank(message = "状态不能为空")
    private String status;
}
