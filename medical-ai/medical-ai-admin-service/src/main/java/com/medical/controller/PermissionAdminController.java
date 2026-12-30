package com.medical.controller;

import com.medical.common.ApiResponse;
import com.medical.security.RequireRole;
import com.medical.service.RbacAdminService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseBody;

import jakarta.annotation.Resource;
/** 管理后台权限点查询接口（RBAC），仅 ADMIN 可访问。 */
@Tag(name = "权限点", description = "权限点清单（按模块 sortOrder 排序）")
@RequireRole("ADMIN")
@Controller
@ResponseBody
@RequestMapping("/api/v1/admin/permissions")
public class PermissionAdminController {

    @Resource
    public RbacAdminService rbacAdminService;

    @Operation(summary = "权限点列表")
    @GetMapping
    public ApiResponse list() {
        return ApiResponse.ok(rbacAdminService.listPermissions());
    }
}
