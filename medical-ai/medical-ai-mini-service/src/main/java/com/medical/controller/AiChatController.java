package com.medical.controller;

import com.medical.bo.AiHistoryBo;
import com.medical.bo.ChatBo;
import com.medical.common.ApiResponse;
import com.medical.common.BusinessException;
import com.medical.common.ResultCode;
import com.medical.service.QaService;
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
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseBody;

import jakarta.annotation.Resource;
/**
 * AI 问答接口（需求文档 7.2）。
 */
@Tag(name = "AI 问答接口", description = "第一阶段 Mock 问答与会话历史")
@Validated
@Controller
@ResponseBody
@RequestMapping("/api/v1/ai")
public class AiChatController {

    @Resource
    public QaService qaService;

    @Operation(summary = "提交问题", description = "执行安全检测与 Mock RAG 流程，返回科普回答及参考资料")
    @PostMapping("/chat")
    public ApiResponse chat(@Valid @RequestBody ChatBo bo) {
        return ApiResponse.ok(qaService.chat(bo));
    }

    @Operation(summary = "查询历史记录")
    @GetMapping("/history")
    public ApiResponse history(@Valid @ModelAttribute AiHistoryBo bo) {
        return ApiResponse.ok(qaService.history(bo.getLimit()));
    }

    @Operation(summary = "查询会话")
    @GetMapping("/session/{id}")
    public ApiResponse session(@PathVariable("id") String id) {
        return ApiResponse.ok(qaService.getSession(id));
    }

    @Operation(summary = "删除会话")
    @DeleteMapping("/session/{id}")
    public ApiResponse deleteSession(@PathVariable("id") String id) {
        if (!qaService.deleteSession(id)) {
            throw new BusinessException(ResultCode.SESSION_NOT_FOUND);
        }
        return ApiResponse.ok(true);
    }
}
