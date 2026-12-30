package com.medical.controller;

import com.medical.bo.LoginBo;
import com.medical.common.ApiResponse;
import com.medical.security.AuthContext;
import com.medical.security.LoginUser;
import com.medical.service.AuthService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseBody;

import jakarta.annotation.Resource;
/** 后台认证接口（接口设计第 1 节），/auth/login 免认证。 */
@Tag(name = "后台认证", description = "登录、退出、当前用户")
@Controller
@ResponseBody
@RequestMapping("/api/v1/auth")
public class AuthController {

    @Resource
    public AuthService authService;

    @Operation(summary = "用户名密码登录")
    @PostMapping("/login")
    public ApiResponse login(@Valid @RequestBody LoginBo bo) {
        return ApiResponse.ok(authService.login(bo));
    }

    @Operation(summary = "退出登录")
    @PostMapping("/logout")
    public ApiResponse logout(@RequestHeader(value = "Authorization", required = false) String authorization) {
        if (authorization != null && authorization.startsWith("Bearer ")) {
            authService.logout(authorization.substring(7).trim());
        }
        return ApiResponse.ok(true);
    }

    @Operation(summary = "当前登录用户与角色权限")
    @GetMapping("/current")
    public ApiResponse current() {
        LoginUser user = AuthContext.get();
        return ApiResponse.ok(authService.currentUser(user));
    }
}
