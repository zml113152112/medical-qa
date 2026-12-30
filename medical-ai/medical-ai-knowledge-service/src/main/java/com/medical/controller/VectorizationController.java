package com.medical.controller;

import com.medical.bo.BackfillBo;
import com.medical.common.ApiResponse;
import com.medical.knowledge.VectorizationService;
import com.medical.security.RequireRole;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.stereotype.Controller;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseBody;

import jakarta.annotation.Resource;
/** 第三阶段向量化回填管理接口（docs/phase3-rag-design.md 第 8 节）。 */
@Tag(name = "向量化回填", description = "回填状态、增量回填、全量重建")
@Validated
@RequireRole({"ADMIN", "REVIEWER", "AI_REVIEWER"})
@Controller
@ResponseBody
@RequestMapping("/api/v1/knowledge/vectorization")
public class VectorizationController {

    @Resource
    public VectorizationService vectorizationService;

    @Operation(summary = "向量化状态与覆盖率")
    @GetMapping("/status")
    public ApiResponse status() {
        return ApiResponse.ok(vectorizationService.status());
    }

    @Operation(summary = "增量回填（force=true 时全量重算）")
    @RequireRole("ADMIN")
    @PostMapping("/backfill")
    public ApiResponse backfill(@RequestBody(required = false) BackfillBo bo) {
        BackfillBo req = bo == null ? new BackfillBo() : bo;
        return ApiResponse.ok(vectorizationService.backfill(req.isForce(), req.getLimit()));
    }

    @Operation(summary = "全量强制重建（切换 Embedding 模型后）")
    @RequireRole("ADMIN")
    @PostMapping("/reindex")
    public ApiResponse reindex(@RequestBody(required = false) BackfillBo bo) {
        BackfillBo req = bo == null ? new BackfillBo() : bo;
        return ApiResponse.ok(vectorizationService.reindex(req.getLimit()));
    }
}
