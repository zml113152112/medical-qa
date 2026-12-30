package com.medical.service;

import com.medical.bo.SearchGapDraftBo;
import com.medical.common.PageResult;
import com.medical.vo.AuditEventVO;
import com.medical.vo.SearchGapVO;

import java.util.Map;

/** 基于 ES 事件索引的搜索空白分析与平台操作日志查询 */
public interface EventAnalyticsService {

    /** 近 N 天零命中/低命中词聚合，给后台提供采集方向 */
    SearchGapVO searchGaps(int days, int minCount, int size);

    /** ES 平台操作日志分页查询 */
    PageResult<AuditEventVO> auditPage(int pageNum, int pageSize, String keyword,
                                       String operation, String operator, String result, int days);

    /** 由零命中词生成采集建议草稿（仅落 suggestions 目录，不自动采集发布） */
    Map<String, Object> createDraft(SearchGapDraftBo bo);
}
