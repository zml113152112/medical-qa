package com.medical.config;

import com.medical.rag.es.EsEventClient;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.Scheduled;

import jakarta.annotation.Resource;
/**
 * ES 搜索事件与平台操作日志的按月索引定时清理（每日 04:10）。
 * 按 medical.event-index.retention-days（默认 180 天）删除过期月份索引，写别名当前指向索引永不删除。
 * 与向量化/采集/标签清理调度一致，test/mock profile 不加载。
 */
@Configuration
@ConditionalOnExpression("'${medical.rag.retriever:pgvector}' != 'mock'")
@Slf4j
public class EventIndexCleanupScheduler {

    @Resource
    public EsEventClient eventClient;
    @Resource
    public EventIndexProperties properties;

    @Scheduled(cron = "${medical.event-index.cleanup-cron:0 10 4 * * *}")
    public void scheduledCleanup() {
        if (!properties.isEnabled()) {
            return;
        }
        int days = properties.getRetentionDays();
        int search = eventClient.cleanupExpiredIndices(
                properties.getSearchIndexPrefix(), properties.getSearchWriteAlias(), days);
        int audit = eventClient.cleanupExpiredIndices(
                properties.getAuditIndexPrefix(), properties.getAuditWriteAlias(), days);
        if (search > 0 || audit > 0) {
            log.info("ES 事件索引定时清理完成: 搜索={} 操作日志={}", search, audit);
        }
    }
}
