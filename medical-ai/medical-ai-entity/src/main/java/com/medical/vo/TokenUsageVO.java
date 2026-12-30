package com.medical.vo;

import java.util.ArrayList;
import java.util.List;
import lombok.Data;

/** GET /api/v1/system/token/usage 返回：AI 问答 Token 消耗统计（优先真实模型 usage，历史按正文估算）。 */
@Data
public class TokenUsageVO {

    /** 统计窗口天数 */
    private Integer days;
    /** 起始日期 yyyy-MM-dd（含） */
    private String startDate;
    /** 结束日期 yyyy-MM-dd（含，今日） */
    private String endDate;
    /** true=窗口内存在按消息正文估算的记录（false=全部为模型返回的真实 usage） */
    private Boolean estimated;
    /** 统计口径说明 */
    private String rule;
    /** 来自大模型真实 usage 的 Token 数 */
    private Long realTokenCount;
    /** 由正文估算补齐的 Token 数 */
    private Long estimatedTokenCount;
    /** Prompt Token 合计（USER 消息估算） */
    private Long promptTokens;
    /** Completion Token 合计（ASSISTANT 消息估算） */
    private Long completionTokens;
    /** Token 合计 */
    private Long totalTokens;
    /** 问答次数（ASSISTANT 消息数） */
    private Long qaCount;
    /** 会话数（区间内去重 session_id） */
    private Long sessionCount;
    /** 按日明细（升序，无数据日期补 0） */
    private List<DailyUsage> daily = new ArrayList<>();

    /** 单日消耗。 */
    @Data
    public static class DailyUsage {
        private String date;
        private Long promptTokens;
        private Long completionTokens;
        private Long totalTokens;
        private Long qaCount;

    }
}
