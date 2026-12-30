package com.medical.controller;

import com.medical.bo.SearchGapDraftBo;
import com.medical.common.ApiResponse;
import com.medical.security.RequireRole;
import com.medical.service.EventAnalyticsService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.stereotype.Controller;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;

import jakarta.annotation.Resource;
import java.util.Map;

/** ES 事件分析：搜索空白（采集方向）、采集建议草稿、平台操作日志查询 */
@Tag(name = "事件分析", description = "基于 ES 的搜索空白分析与平台操作日志")
@Validated
@RequireRole("ADMIN")
@Controller
@ResponseBody
@RequestMapping("/api/v1/knowledge")
public class EventAnalyticsController {

    @Resource
    public EventAnalyticsService eventAnalyticsService;

    @Operation(summary = "40.1 搜索空白与低命中词聚合（给后台提供采集方向）")
    @GetMapping("/analytics/search-gaps")
    public ApiResponse searchGaps(@RequestParam(defaultValue = "7") int days,
                                  @RequestParam(defaultValue = "2") int minCount,
                                  @RequestParam(defaultValue = "50") int size) {
        return ApiResponse.ok(eventAnalyticsService.searchGaps(days, minCount, size));
    }

    @Operation(summary = "40.2 由零命中词生成采集建议草稿（人工确认，不自动采集发布）")
    @PostMapping("/analytics/search-gap/draft")
    public ApiResponse createDraft(@Valid @RequestBody SearchGapDraftBo bo) {
        return ApiResponse.ok(eventAnalyticsService.createDraft(bo));
    }

    @Operation(summary = "40.3 ES 平台操作日志分页查询")
    @GetMapping("/audit/event-page")
    public ApiResponse auditPage(@RequestParam(defaultValue = "1") int pageNum,
                                 @RequestParam(defaultValue = "20") int pageSize,
                                 @RequestParam(required = false) String keyword,
                                 @RequestParam(required = false) String operation,
                                 @RequestParam(required = false) String operator,
                                 @RequestParam(required = false) String result,
                                 @RequestParam(defaultValue = "30") int days) {
        return ApiResponse.ok(eventAnalyticsService.auditPage(
                pageNum, pageSize, keyword, operation, operator, result, days));
    }
}
