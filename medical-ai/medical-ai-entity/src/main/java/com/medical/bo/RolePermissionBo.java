package com.medical.bo;

import jakarta.validation.constraints.NotNull;

import java.util.List;
import lombok.Data;

/** 管理端给角色分配权限（PUT /api/v1/admin/roles/{id}/permissions） */
@Data
public class RolePermissionBo {

    @NotNull(message = "权限列表不能为空")
    private List<Long> permissionIds;
}
