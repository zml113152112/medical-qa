package com.medical.config;

import com.medical.knowledge.VectorizationService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

import jakarta.annotation.Resource;
/**
 * 向量化回填的启动/定时触发（pgvector 与 es 模式均注册；mock/H2 测试 profile 不加载）。
 * 手动触发由 POST /knowledge/vectorization/backfill 提供，三者共用 VectorizationService.backfill。
 */
@Configuration
@EnableScheduling
@ConditionalOnExpression("'${medical.rag.retriever:pgvector}' != 'mock'")
@Slf4j
public class VectorizationScheduler {

    @Resource
    public VectorizationService vectorizationService;
    @Resource
    public RagProperties ragProperties;

    @EventListener(ApplicationReadyEvent.class)
    public void onApplicationReady() {
        RagProperties.Vectorization cfg = ragProperties.getVectorization();
        if (cfg.isEnabled() && cfg.isOnStartup()) {
            log.info("应用启动完成，触发一次异步增量向量化回填");
            vectorizationService.backfillAsync();
        }
    }

    @Scheduled(fixedDelayString = "${medical.rag.vectorization.interval-ms:300000}")
    public void scheduledBackfill() {
        RagProperties.Vectorization cfg = ragProperties.getVectorization();
        if (!cfg.isEnabled()) return;
        try {
            vectorizationService.backfill(false, cfg.getBatchSize());
        } catch (Exception e) {
            log.warn("定时向量化回填跳过: {}", e.getMessage());
        }
    }
}
