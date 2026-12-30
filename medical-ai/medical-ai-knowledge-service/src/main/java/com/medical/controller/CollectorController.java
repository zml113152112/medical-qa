package com.medical.controller;

import com.medical.bo.CollectorRunBo;
import com.medical.collector.CollectorService;
import com.medical.common.ApiResponse;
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
/** 医疗数据采集管理接口：采集状态、手动触发一次采集（写操作仅 ADMIN）。 */
@Tag(name = "医疗数据采集", description = "后台采集医学疾病/问答数据并入库 → 向量化 → ES 可搜")
@Validated
@RequireRole({"ADMIN", "REVIEWER", "AI_REVIEWER"})
@Controller
@ResponseBody
@RequestMapping("/api/v1/knowledge/collector")
public class CollectorController {

    @Resource
    public CollectorService collectorService;

    @Operation(summary = "采集服务状态与最近一次运行结果")
    @GetMapping("/status")
    public ApiResponse status() {
        return ApiResponse.ok(collectorService.status());
    }

    @Operation(summary = "手动触发采集（可指定数据源、本次最大入库条数与是否自动发布；不传则采集全部启用源）")
    @RequireRole("ADMIN")
    @PostMapping("/run")
    public ApiResponse run(@RequestBody(required = false) CollectorRunBo bo) {
        String source = bo == null ? null : bo.getSource();
        Integer limit = bo == null ? null : bo.getLimit();
        Boolean autoPublish = bo == null ? null : bo.getAutoPublish();
        return ApiResponse.ok(collectorService.run(source, limit, autoPublish));
    }
}
