package com.medical.controller;

import com.medical.bo.CategoryBo;
import com.medical.bo.CategoryStatusBo;
import com.medical.bo.CategoryTreeQueryBo;
import com.medical.common.ApiResponse;
import com.medical.security.RequireRole;
import com.medical.service.CategoryService;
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
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseBody;

import jakarta.annotation.Resource;
/** 知识分类接口（接口设计 2.14 的 21~25）。 */
@Tag(name = "知识分类管理", description = "分类树、增删改、启停")
@Validated
@RequireRole({"ADMIN", "REVIEWER", "AI_REVIEWER"})
@Controller
@ResponseBody
@RequestMapping("/api/v1/knowledge/category")
public class CategoryController {

    @Resource
    public CategoryService categoryService;

    @Operation(summary = "21. 分类树")
    @GetMapping("/tree")
    public ApiResponse tree(@Valid @ModelAttribute CategoryTreeQueryBo bo) {
        return ApiResponse.ok(categoryService.tree(bo.getCategoryType(), false));
    }

    @Operation(summary = "22. 新增分类")
    @RequireRole("ADMIN")
    @PostMapping
    public ApiResponse create(@Valid @RequestBody CategoryBo bo) {
        return ApiResponse.ok(categoryService.create(bo));
    }

    @Operation(summary = "23. 修改分类")
    @RequireRole("ADMIN")
    @PutMapping("/{id}")
    public ApiResponse update(@PathVariable("id") Long id,
                              @Valid @RequestBody CategoryBo bo) {
        return ApiResponse.ok(categoryService.update(id, bo));
    }

    @Operation(summary = "24. 删除分类")
    @RequireRole("ADMIN")
    @DeleteMapping("/{id}")
    public ApiResponse delete(@PathVariable("id") Long id) {
        return ApiResponse.ok(categoryService.delete(id));
    }

    @Operation(summary = "25. 启用/停用分类")
    @RequireRole("ADMIN")
    @PutMapping("/{id}/status")
    public ApiResponse changeStatus(@PathVariable("id") Long id,
                                    @Valid @RequestBody CategoryStatusBo bo) {
        return ApiResponse.ok(categoryService.changeStatus(id, bo));
    }
}
