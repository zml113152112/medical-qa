package com.medical.controller;

import com.medical.bo.QaFeedbackBo;
import com.medical.bo.QaFeedbackMessageBo;
import com.medical.common.ApiResponse;
import com.medical.service.QaFeedbackService;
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
 * 用户反馈接口（第四阶段）。
 */
@Tag(name = "AI 问答反馈接口", description = "对 AI 回答提交满意度评分与文字反馈")
@Validated
@Controller
@ResponseBody
@RequestMapping("/api/v1/ai/feedback")
public class QaFeedbackController {

    @Resource
    public QaFeedbackService feedbackService;

    @Operation(summary = "提交反馈", description = "记录对某条 AI 回答的评分（0~5）与意见，不采集身份信息")
    @PostMapping
    public ApiResponse submit(@Valid @RequestBody QaFeedbackBo bo) {
        // 雪花 ID 以字符串返回，避免前端 JS 数字精度丢失
        return ApiResponse.ok(String.valueOf(feedbackService.submit(bo)));
    }

    @Operation(summary = "查询某条回答的反馈")
    @GetMapping
    public ApiResponse byMessage(@Valid @ModelAttribute QaFeedbackMessageBo bo) {
        return ApiResponse.ok(feedbackService.listByMessage(bo.getMessageId()));
    }
}
