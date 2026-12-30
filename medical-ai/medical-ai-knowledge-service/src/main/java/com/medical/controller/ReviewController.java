package com.medical.controller;

import com.medical.bo.ReviewTodoQueryBo;
import com.medical.common.ApiResponse;
import com.medical.security.RequireRole;
import com.medical.service.DocumentService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.stereotype.Controller;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseBody;

import jakarta.annotation.Resource;
/** 审核中心接口（接口设计 2.13 的 19~20）。 */
@Tag(name = "审核中心", description = "待审列表与审核记录追溯")
@Validated
@RequireRole({"ADMIN", "REVIEWER", "AI_REVIEWER"})
@Controller
@ResponseBody
@RequestMapping("/api/v1/knowledge")
public class ReviewController {

    @Resource
    public DocumentService documentService;

    @Operation(summary = "19. 待审文档列表")
    @GetMapping("/review/todo")
    public ApiResponse todo(@Valid @ModelAttribute ReviewTodoQueryBo bo) {
        return ApiResponse.ok(documentService.reviewTodo(bo.getPageNum(), bo.getPageSize(), bo.getCategoryId()));
    }

    @Operation(summary = "20. 审核记录（多次审核可追溯）")
    @GetMapping("/document/{id}/reviews")
    public ApiResponse reviews(@PathVariable("id") Long id) {
        return ApiResponse.ok(documentService.reviewRecords(id));
    }
}
