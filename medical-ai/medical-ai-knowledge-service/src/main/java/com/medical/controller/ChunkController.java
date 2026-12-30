package com.medical.controller;

import com.medical.bo.ChunkPageBo;
import com.medical.bo.ChunkRebuildBo;
import com.medical.bo.ChunkStatusBo;
import com.medical.bo.ChunkUpdateBo;
import com.medical.common.ApiResponse;
import com.medical.security.RequireRole;
import com.medical.service.ChunkService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.stereotype.Controller;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseBody;

import jakarta.annotation.Resource;
/** 知识切片接口（接口设计 2.11 的 12~15）。 */
@Tag(name = "知识切片管理", description = "切片分页、重建、编辑、启停")
@Validated
@RequireRole({"ADMIN", "REVIEWER", "AI_REVIEWER"})
@Controller
@ResponseBody
@RequestMapping("/api/v1/knowledge")
public class ChunkController {

    @Resource
    public ChunkService chunkService;

    @Operation(summary = "12. 切片分页")
    @GetMapping("/document/{id}/chunks")
    public ApiResponse chunks(@PathVariable("id") Long id,
                              @Valid @ModelAttribute ChunkPageBo bo) {
        return ApiResponse.ok(chunkService.page(id, bo.getStatus(), bo.getPageNum(), bo.getPageSize()));
    }

    @Operation(summary = "13. 重新切片（500~800 Token / 80~120 重叠）")
    @RequireRole("ADMIN")
    @PostMapping("/document/{id}/chunk/rebuild")
    public ApiResponse rebuild(@PathVariable("id") Long id,
                               @RequestBody(required = false) ChunkRebuildBo bo) {
        return ApiResponse.ok(chunkService.rebuild(id, bo));
    }

    @Operation(summary = "14. 编辑切片")
    @RequireRole("ADMIN")
    @PutMapping("/chunk/{id}")
    public ApiResponse update(@PathVariable("id") Long id,
                              @Valid @RequestBody ChunkUpdateBo bo) {
        return ApiResponse.ok(chunkService.update(id, bo));
    }

    @Operation(summary = "15. 启用/停用切片")
    @RequireRole("ADMIN")
    @PutMapping("/chunk/{id}/status")
    public ApiResponse changeStatus(@PathVariable("id") Long id,
                                    @Valid @RequestBody ChunkStatusBo bo) {
        return ApiResponse.ok(chunkService.changeStatus(id, bo));
    }
}
