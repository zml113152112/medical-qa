package com.medical.controller;

import com.medical.bo.ParseTaskQueryBo;
import com.medical.common.ApiResponse;
import com.medical.security.RequireRole;
import com.medical.service.ParseTaskService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.stereotype.Controller;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseBody;

import jakarta.annotation.Resource;
/** 解析任务接口（接口设计 2.12 的 16~18）。 */
@Tag(name = "文档解析任务", description = "任务状态、列表、失败重试")
@Validated
@RequireRole({"ADMIN", "REVIEWER", "AI_REVIEWER"})
@Controller
@ResponseBody
@RequestMapping("/api/v1/knowledge/parse")
public class ParseTaskController {

    @Resource
    public ParseTaskService parseTaskService;

    @Operation(summary = "16. 解析任务状态（前端轮询）")
    @GetMapping("/task/{id}")
    public ApiResponse task(@PathVariable("id") Long id) {
        return ApiResponse.ok(parseTaskService.get(id));
    }

    @Operation(summary = "17. 解析任务列表")
    @GetMapping("/tasks")
    public ApiResponse tasks(@Valid @ModelAttribute ParseTaskQueryBo bo) {
        return ApiResponse.ok(parseTaskService.list(bo.getDocumentId(), bo.getStatus(),
                bo.getPageNum(), bo.getPageSize()));
    }

    @Operation(summary = "18. 重试失败任务（不超过 maxRetry）")
    @RequireRole("ADMIN")
    @PostMapping("/task/{id}/retry")
    public ApiResponse retry(@PathVariable("id") Long id) {
        return ApiResponse.ok(parseTaskService.retry(id));
    }
}
