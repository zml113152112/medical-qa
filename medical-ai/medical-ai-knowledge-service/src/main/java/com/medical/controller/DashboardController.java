package com.medical.controller;

import com.medical.bo.AuditLogQueryBo;
import com.medical.common.ApiResponse;
import com.medical.security.RequireRole;
import com.medical.service.DashboardService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.stereotype.Controller;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseBody;

import jakarta.annotation.Resource;
/** 统计看板与审计日志（接口设计 2.15 的 30~31）。 */
@Tag(name = "统计与审计", description = "知识库统计看板、操作日志分页")
@Validated
@RequireRole("ADMIN")
@Controller
@ResponseBody
@RequestMapping("/api/v1/knowledge")
public class DashboardController {

    @Resource
    public DashboardService dashboardService;

    @Operation(summary = "30. 知识库统计看板")
    @GetMapping("/dashboard/overview")
    public ApiResponse overview() {
        return ApiResponse.ok(dashboardService.overview());
    }

    @Operation(summary = "31. 审计日志分页（detail 已脱敏）")
    @GetMapping("/audit-log/page")
    public ApiResponse auditLog(@Valid @ModelAttribute AuditLogQueryBo bo) {
        return ApiResponse.ok(dashboardService.auditLogPage(bo.getOperator(), bo.getOperation(),
                bo.getTargetType(), bo.getStartTime(), bo.getEndTime(), bo.getPageNum(), bo.getPageSize()));
    }
}
