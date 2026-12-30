package com.medical.config;

import com.medical.service.TagService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.Scheduled;

import java.util.Map;

import jakarta.annotation.Resource;
/**
 * 无引用自动标签的定时清理：每日 03:50（采集整点之后）清理 tag_code 为 COLLECT_ 前缀、
 * 创建时间早于宽限期且无 medical_document_tag 关联的标签；手工创建标签不清理。
 * 手动触发由 POST /api/v1/knowledge/tag/cleanup-orphans 提供，共用 TagService.cleanupOrphanAutoTags。
 * 与向量化/采集调度一致，test/mock profile 不加载。
 */
@Configuration
@ConditionalOnExpression("'${medical.rag.retriever:pgvector}' != 'mock'")
@Slf4j
public class TagCleanupScheduler {

    @Resource
    public TagService tagService;
    @Resource
    public KnowledgeProperties properties;

    @Scheduled(cron = "${medical.knowledge.tag-cleanup.cron:0 50 3 * * *}")
    public void scheduledCleanup() {
        KnowledgeProperties.TagCleanup cfg = properties.getTagCleanup();
        if (!cfg.isEnabled()) {
            return;
        }
        try {
            Map<String, Object> result = tagService.cleanupOrphanAutoTags(cfg.getGraceDays(), false);
            log.info("定时清理无引用自动标签完成: {}", result);
        } catch (Exception e) {
            log.warn("定时清理无引用自动标签跳过: {}", e.getMessage());
        }
    }
}
