package com.medical.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 搜索事件与平台操作日志的 ES 独立索引配置（medical.event-index.*）。
 * 两类事件均只写 ES，不落 PostgreSQL，且与知识切片 medical_chunk_v* 完全隔离。
 */
@ConfigurationProperties(prefix = "medical.event-index")
public class EventIndexProperties {

    /** 总开关：关闭后埋点直接跳过 */
    private boolean enabled = true;
    /** 异步有界队列容量，满时丢弃并计数告警 */
    private int queueCapacity = 2000;
    /** 单批 _bulk 最大条数 */
    private int batchSize = 100;
    /** 队列未满时的最大等待 flush 毫秒 */
    private int flushIntervalMs = 1000;
    /** 按月索引保留天数，超过后由定时任务删除 */
    private int retentionDays = 180;
    /** 索引名前缀（后接 YYYY.MM） */
    private String searchIndexPrefix = "medical_search_event-";
    private String auditIndexPrefix = "medical_audit_event-";
    private String searchWriteAlias = "medical_search_event_write";
    private String searchReadAlias = "medical_search_event_read";
    private String auditWriteAlias = "medical_audit_event_write";
    private String auditReadAlias = "medical_audit_event_read";
    /** 采集建议草稿落盘目录（人工确认后再移入 inbox，不自动采集发布） */
    private String suggestionDir = "./data/collector/suggestions";

    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }
    public int getQueueCapacity() { return queueCapacity; }
    public void setQueueCapacity(int queueCapacity) { this.queueCapacity = queueCapacity; }
    public int getBatchSize() { return batchSize; }
    public void setBatchSize(int batchSize) { this.batchSize = batchSize; }
    public int getFlushIntervalMs() { return flushIntervalMs; }
    public void setFlushIntervalMs(int flushIntervalMs) { this.flushIntervalMs = flushIntervalMs; }
    public int getRetentionDays() { return retentionDays; }
    public void setRetentionDays(int retentionDays) { this.retentionDays = retentionDays; }
    public String getSearchIndexPrefix() { return searchIndexPrefix; }
    public void setSearchIndexPrefix(String searchIndexPrefix) { this.searchIndexPrefix = searchIndexPrefix; }
    public String getAuditIndexPrefix() { return auditIndexPrefix; }
    public void setAuditIndexPrefix(String auditIndexPrefix) { this.auditIndexPrefix = auditIndexPrefix; }
    public String getSearchWriteAlias() { return searchWriteAlias; }
    public void setSearchWriteAlias(String searchWriteAlias) { this.searchWriteAlias = searchWriteAlias; }
    public String getSearchReadAlias() { return searchReadAlias; }
    public void setSearchReadAlias(String searchReadAlias) { this.searchReadAlias = searchReadAlias; }
    public String getAuditWriteAlias() { return auditWriteAlias; }
    public void setAuditWriteAlias(String auditWriteAlias) { this.auditWriteAlias = auditWriteAlias; }
    public String getAuditReadAlias() { return auditReadAlias; }
    public void setAuditReadAlias(String auditReadAlias) { this.auditReadAlias = auditReadAlias; }
    public String getSuggestionDir() { return suggestionDir; }
    public void setSuggestionDir(String suggestionDir) { this.suggestionDir = suggestionDir; }
}
