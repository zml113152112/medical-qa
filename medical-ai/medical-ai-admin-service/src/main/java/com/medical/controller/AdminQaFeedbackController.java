package com.medical.controller;

import com.medical.bo.FeedbackListBo;
import com.medical.common.ApiResponse;
import com.medical.security.RequireRole;
import com.medical.service.AdminFeedbackService;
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
/**
 * 管理端用户反馈查询（原单体 QaFeedbackController#recent 拆分到 admin-service）。
 * 反馈提交与按消息查询仍由 mini-service 的 QaFeedbackController 提供。
 */
@Tag(name = "AI 问答反馈接口（管理端）", description = "管理后台查看近期用户反馈")
@Validated
@Controller
@ResponseBody
@RequestMapping("/api/v1/ai/feedback")
public class AdminQaFeedbackController {

    @Resource
    public AdminFeedbackService feedbackService;

    @Operation(summary = "查询近期反馈（管理端）")
    @RequireRole({"ADMIN"})
    @GetMapping("/list")
    public ApiResponse recent(@Valid @ModelAttribute FeedbackListBo bo) {
        return ApiResponse.ok(feedbackService.recent(bo.getLimit()));
    }
}
