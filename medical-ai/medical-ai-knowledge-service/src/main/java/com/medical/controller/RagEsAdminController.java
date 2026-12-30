package com.medical.controller;

import com.medical.common.ApiResponse;
import com.medical.rag.es.EsSyncService;
import com.medical.security.RequireRole;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.stereotype.Controller;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseBody;

import jakarta.annotation.Resource;
/** RAG ES 索引管理接口：同步状态、全量重建、手动补偿（写操作仅 ADMIN）。 */
@Tag(name = "RAG ES 索引管理", description = "ES 索引同步状态 / 全量重建 / 手动补偿")
@Validated
@RequireRole({"ADMIN", "REVIEWER", "AI_REVIEWER"})
@Controller
@ResponseBody
@RequestMapping("/api/v1/knowledge/rag/es")
public class RagEsAdminController {

    @Resource
    public EsSyncService esSyncService;

    @Operation(summary = "ES 索引同步状态（当前召回引擎、上次补偿结果与耗时）")
    @GetMapping("/sync-status")
    public ApiResponse syncStatus() {
        return ApiResponse.ok(esSyncService.status());
    }

    @Operation(summary = "手动触发一次补偿（修复缺失/变脏/多余副本）")
    @RequireRole("ADMIN")
    @PostMapping("/compensate")
    public ApiResponse compensate() {
        esSyncService.compensate();
        return ApiResponse.ok(esSyncService.status());
    }

    @Operation(summary = "全量重建 ES 索引（清空后重灌全部合规切片）")
    @RequireRole("ADMIN")
    @PostMapping("/reindex")
    public ApiResponse reindex() {
        return ApiResponse.ok(esSyncService.reindex());
    }
}
