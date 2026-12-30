package com.medical.controller;

import com.medical.common.ApiResponse;
import com.medical.service.SystemService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseBody;

import jakarta.annotation.Resource;
/**
 * 系统接口（需求文档 7.1）。
 */
@Tag(name = "系统接口", description = "健康检查与系统信息")
@Controller
@ResponseBody
@RequestMapping("/api/v1/system")
public class SystemController {

    @Resource
    public SystemService systemService;

    @Operation(summary = "健康检查", description = "返回应用状态 UP，并附数据库/Redis/模型供应商探测明细")
    @GetMapping("/health")
    public ApiResponse health() {
        return ApiResponse.ok(systemService.health());
    }

    @Operation(summary = "系统信息")
    @GetMapping("/info")
    public ApiResponse info() {
        return ApiResponse.ok(systemService.info());
    }
}
