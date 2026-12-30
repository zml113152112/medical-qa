package com.medical.controller;

import com.medical.bo.PublicCategoryQueryBo;
import com.medical.bo.PublicSearchBo;
import com.medical.common.ApiResponse;
import com.medical.service.PublicKnowledgeService;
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
/** C 端公开只读接口（接口设计 2.16 的 32~34），免认证，强制白名单过滤。 */
@Tag(name = "C 端知识库（公开只读）", description = "小程序百科数据源：分类、文档详情、知识搜索")
@Validated
@Controller
@ResponseBody
@RequestMapping("/api/v1/knowledge/public")
public class PublicController {

    @Resource
    public PublicKnowledgeService publicKnowledgeService;

    @Operation(summary = "32. C 端分类树（仅启用分类）")
    @GetMapping("/categories")
    public ApiResponse categories(@Valid @ModelAttribute PublicCategoryQueryBo bo) {
        return ApiResponse.ok(publicKnowledgeService.categories(bo.getCategoryType()));
    }

    @Operation(summary = "33. C 端文档详情（仅已发布、审核通过、有效期内）")
    @GetMapping("/document/{id}")
    public ApiResponse document(@PathVariable("id") Long id) {
        return ApiResponse.ok(publicKnowledgeService.document(id));
    }

    @Operation(summary = "34. C 端知识搜索（命中切片摘要，带科普声明）")
    @GetMapping("/search")
    public ApiResponse search(@Valid @ModelAttribute PublicSearchBo bo) {
        return ApiResponse.ok(publicKnowledgeService.search(bo.getKeyword(), bo.getCategoryType(),
                bo.getPageNum(), bo.getPageSize()));
    }
}
