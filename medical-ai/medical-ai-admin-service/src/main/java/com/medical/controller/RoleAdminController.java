package com.medical.controller;

import com.medical.bo.RoleBo;
import com.medical.bo.RolePermissionBo;
import com.medical.common.ApiResponse;
import com.medical.security.RequireRole;
import com.medical.service.RbacAdminService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.stereotype.Controller;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseBody;

import jakarta.annotation.Resource;
/** 管理后台角色与授权接口（RBAC），仅 ADMIN 可访问。 */
@Tag(name = "角色与权限", description = "角色列表、新建、编辑、删除、为角色分配权限")
@Validated
@RequireRole("ADMIN")
@Controller
@ResponseBody
@RequestMapping("/api/v1/admin/roles")
public class RoleAdminController {

    @Resource
    public RbacAdminService rbacAdminService;

    @Operation(summary = "角色列表（含已分配权限与用户数）")
    @GetMapping
    public ApiResponse list() {
        return ApiResponse.ok(rbacAdminService.listRoles());
    }

    @Operation(summary = "新建角色")
    @PostMapping
    public ApiResponse create(@Valid @RequestBody RoleBo bo) {
        return ApiResponse.ok(rbacAdminService.createRole(bo));
    }

    @Operation(summary = "编辑角色")
    @PutMapping("/{id}")
    public ApiResponse update(@PathVariable("id") Long id,
                              @Valid @RequestBody RoleBo bo) {
        return ApiResponse.ok(rbacAdminService.updateRole(id, bo));
    }

    @Operation(summary = "删除角色（内置角色或仍有用户的角色不可删除）")
    @DeleteMapping("/{id}")
    public ApiResponse delete(@PathVariable("id") Long id) {
        rbacAdminService.deleteRole(id);
        return ApiResponse.ok(true);
    }

    @Operation(summary = "为角色分配权限（整量覆盖）")
    @PutMapping("/{id}/permissions")
    public ApiResponse assignPermissions(@PathVariable("id") Long id,
                                         @Valid @RequestBody RolePermissionBo bo) {
        return ApiResponse.ok(rbacAdminService.assignPermissions(id, bo));
    }
}
