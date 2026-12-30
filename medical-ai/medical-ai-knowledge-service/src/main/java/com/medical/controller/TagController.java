package com.medical.controller;

import com.medical.bo.TagBo;
import com.medical.bo.TagListQueryBo;
import com.medical.bo.TagMergeBo;
import com.medical.common.ApiResponse;
import com.medical.security.RequireRole;
import com.medical.service.TagService;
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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;

import jakarta.annotation.Resource;
/** 标签管理接口（接口设计 2.14 的 26~28）。 */
@Tag(name = "标签管理", description = "标签列表、新增、修改、删除")
@Validated
@RequireRole({"ADMIN", "REVIEWER", "AI_REVIEWER"})
@Controller
@ResponseBody
@RequestMapping("/api/v1/knowledge")
public class TagController {

    @Resource
    public TagService tagService;

    @Operation(summary = "26. 标签分页（支持 keyword 前缀匹配）")
    @GetMapping("/tag")
    public ApiResponse page(@Valid @ModelAttribute TagListQueryBo bo) {
        return ApiResponse.ok(tagService.page(bo));
    }

    @Operation(summary = "26.1 标签选项（远程搜索，limit 上限 50）")
    @GetMapping("/tag/options")
    public ApiResponse options(@RequestParam(value = "keyword", required = false) String keyword,
                               @RequestParam(value = "limit", required = false, defaultValue = "20") Integer limit) {
        return ApiResponse.ok(tagService.options(keyword, limit));
    }

    @Operation(summary = "27. 新增标签")
    @RequireRole("ADMIN")
    @PostMapping("/tag")
    public ApiResponse create(@Valid @RequestBody TagBo bo) {
        return ApiResponse.ok(tagService.create(bo));
    }

    @Operation(summary = "28. 修改标签")
    @RequireRole("ADMIN")
    @PutMapping("/tag/{id}")
    public ApiResponse update(@PathVariable("id") Long id, @Valid @RequestBody TagBo bo) {
        return ApiResponse.ok(tagService.update(id, bo));
    }

    @Operation(summary = "28. 删除标签（被引用返回 3014）")
    @RequireRole("ADMIN")
    @DeleteMapping("/tag/{id}")
    public ApiResponse delete(@PathVariable("id") Long id) {
        return ApiResponse.ok(tagService.delete(id));
    }

    @Operation(summary = "28.1 清理无引用自动标签（COLLECT_ 前缀；默认宽限 7 天，支持 dryRun）")
    @RequireRole("ADMIN")
    @PostMapping("/tag/cleanup-orphans")
    public ApiResponse cleanupOrphans(@RequestParam(value = "graceDays", required = false) Integer graceDays,
                                      @RequestParam(value = "dryRun", required = false, defaultValue = "false") boolean dryRun) {
        return ApiResponse.ok(tagService.cleanupOrphanAutoTags(graceDays, dryRun));
    }

    @Operation(summary = "28.2 合并标签（源标签关联迁移到目标并删除源标签，支持 dryRun）")
    @RequireRole("ADMIN")
    @PostMapping("/tag/merge")
    public ApiResponse merge(@Valid @RequestBody TagMergeBo bo) {
        return ApiResponse.ok(tagService.merge(bo.getSourceId(), bo.getTargetId(), Boolean.TRUE.equals(bo.getDryRun())));
    }

    @Operation(summary = "28.3 标签容量统计与热度 Top N（hotLimit 上限 50，含阈值预警）")
    @GetMapping("/tag/stats")
    public ApiResponse stats(@RequestParam(value = "hotLimit", required = false) Integer hotLimit) {
        return ApiResponse.ok(tagService.stats(hotLimit));
    }
}
