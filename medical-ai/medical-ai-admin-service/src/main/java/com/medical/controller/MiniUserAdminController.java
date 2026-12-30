package com.medical.controller;

import com.medical.bo.MiniUserQueryBo;
import com.medical.bo.UserStatusBo;
import com.medical.common.ApiResponse;
import com.medical.security.RequireRole;
import com.medical.service.MiniUserAdminService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.stereotype.Controller;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseBody;

import jakarta.annotation.Resource;
/**
 * 管理后台小程序用户管理接口（仅 ADMIN）。
 * 浏览/启停/删除通过微信登录产生的小程序用户（mini_user）。
 */
@Tag(name = "小程序用户管理", description = "小程序用户分页、详情、启停、删除")
@Validated
@RequireRole("ADMIN")
@Controller
@ResponseBody
@RequestMapping("/api/v1/admin/mini-users")
public class MiniUserAdminController {

    @Resource
    public MiniUserAdminService miniUserAdminService;

    @Operation(summary = "小程序用户分页", description = "支持昵称/openid/手机号关键字、状态、平台筛选")
    @GetMapping
    public ApiResponse page(@Valid @ModelAttribute MiniUserQueryBo bo) {
        return ApiResponse.ok(miniUserAdminService.page(bo.getPageNum(), bo.getPageSize(),
                bo.getKeyword(), bo.getStatus(), bo.getPlatform()));
    }

    @Operation(summary = "小程序用户详情")
    @GetMapping("/{id}")
    public ApiResponse detail(@PathVariable("id") Long id) {
        return ApiResponse.ok(miniUserAdminService.detail(id));
    }

    @Operation(summary = "启停小程序用户", description = "停用后该用户的所有 C 端令牌立即失效，无法再访问需登录接口")
    @PutMapping("/{id}/status")
    public ApiResponse updateStatus(@PathVariable("id") Long id,
                                    @Valid @RequestBody UserStatusBo bo) {
        return ApiResponse.ok(miniUserAdminService.updateStatus(id, bo));
    }

    @Operation(summary = "删除小程序用户")
    @DeleteMapping("/{id}")
    public ApiResponse delete(@PathVariable("id") Long id) {
        return ApiResponse.ok(miniUserAdminService.delete(id));
    }
}
