package com.medical.controller;

import com.medical.bo.TokenCountBo;
import com.medical.bo.TokenUsageQueryBo;
import com.medical.common.ApiResponse;
import com.medical.security.RequireRole;
import com.medical.service.TokenUsageService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.stereotype.Controller;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseBody;

import jakarta.annotation.Resource;
/**
 * 管理端 Token 统计接口：文本 Token 计算 + AI 问答 Token 消耗查询（仅 ADMIN；网关 /api/v1/system/** 规则同步限制）。
 */
@Tag(name = "Token 统计接口（管理端）", description = "计算文本 Token 估算值、查询 AI 问答 Token 消耗")
@Validated
@Controller
@ResponseBody
@RequestMapping("/api/v1/system/token")
public class TokenController {

    @Resource
    public TokenUsageService tokenUsageService;

    @Operation(summary = "计算文本 Token（估算）")
    @RequireRole({"ADMIN"})
    @PostMapping("/count")
    public ApiResponse count(@Valid @RequestBody TokenCountBo bo) {
        return ApiResponse.ok(tokenUsageService.count(bo));
    }

    @Operation(summary = "查询 AI 问答 Token 消耗（最近 N 天，按日）")
    @RequireRole({"ADMIN"})
    @GetMapping("/usage")
    public ApiResponse usage(@Valid @ModelAttribute TokenUsageQueryBo bo) {
        return ApiResponse.ok(tokenUsageService.usage(bo.getDays()));
    }
}
