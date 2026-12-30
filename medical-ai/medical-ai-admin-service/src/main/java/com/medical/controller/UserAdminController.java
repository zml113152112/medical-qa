package com.medical.controller;

import com.medical.bo.PasswordResetBo;
import com.medical.bo.UserCreateBo;
import com.medical.bo.UserQueryBo;
import com.medical.bo.UserStatusBo;
import com.medical.bo.UserUpdateBo;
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
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseBody;

import jakarta.annotation.Resource;
/** 管理后台用户管理接口（RBAC），仅 ADMIN 可访问。 */
@Tag(name = "用户管理", description = "后台用户分页、新建、编辑、启停、重置密码、删除")
@Validated
@RequireRole("ADMIN")
@Controller
@ResponseBody
@RequestMapping("/api/v1/admin/users")
public class UserAdminController {

    @Resource
    public RbacAdminService rbacAdminService;

    @Operation(summary = "用户分页（支持用户名/昵称关键字、角色、状态筛选）")
    @GetMapping
    public ApiResponse page(@Valid @ModelAttribute UserQueryBo bo) {
        return ApiResponse.ok(rbacAdminService.pageUsers(bo.getPageNum(), bo.getPageSize(),
                bo.getKeyword(), bo.getRoleCode(), bo.getStatus()));
    }

    @Operation(summary = "新建用户")
    @PostMapping
    public ApiResponse create(@Valid @RequestBody UserCreateBo bo) {
        return ApiResponse.ok(rbacAdminService.createUser(bo));
    }

    @Operation(summary = "编辑用户（昵称/角色/状态）")
    @PutMapping("/{id}")
    public ApiResponse update(@PathVariable("id") Long id,
                              @Valid @RequestBody UserUpdateBo bo) {
        return ApiResponse.ok(rbacAdminService.updateUser(id, bo));
    }

    @Operation(summary = "启用/停用用户")
    @PutMapping("/{id}/status")
    public ApiResponse updateStatus(@PathVariable("id") Long id,
                                    @Valid @RequestBody UserStatusBo bo) {
        rbacAdminService.updateUserStatus(id, bo);
        return ApiResponse.ok(true);
    }

    @Operation(summary = "重置用户密码（BCrypt 哈希存储并吊销该用户令牌）")
    @PutMapping("/{id}/password")
    public ApiResponse resetPassword(@PathVariable("id") Long id,
                                     @Valid @RequestBody PasswordResetBo bo) {
        rbacAdminService.resetPassword(id, bo);
        return ApiResponse.ok(true);
    }

    @Operation(summary = "删除用户")
    @DeleteMapping("/{id}")
    public ApiResponse delete(@PathVariable("id") Long id) {
        rbacAdminService.deleteUser(id);
        return ApiResponse.ok(true);
    }
}
