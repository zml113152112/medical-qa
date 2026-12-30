package com.medical.config;

import com.medical.collector.CollectorService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;

import jakarta.annotation.Resource;
/**
 * 医疗数据采集的后台触发：定时采集（cron 取 medical.collector.cron，默认每小时整点）与可选启动采集。
 *
 * <p>与向量化调度一致，在 test/mock profile 不加载；手动触发由
 * {@code POST /api/v1/knowledge/collector/run} 提供，二者共用 {@link CollectorService#run(String, Integer)}。</p>
 */
@Configuration
@ConditionalOnExpression("'${medical.collector.enabled:false}' == 'true' and '${medical.rag.retriever:pgvector}' != 'mock'")
@Slf4j
public class CollectorScheduler {

    @Resource
    public CollectorService collectorService;
    @Resource
    public MedicalCollectorProperties properties;

    @EventListener(ApplicationReadyEvent.class)
    public void onApplicationReady() {
        if (!properties.isEnabled() || !properties.isRunOnStartup()) {
            return;
        }
        log.info("数据采集配置 run-on-startup=true，启动完成后执行一次采集");
        collectorService.scheduledRun();
    }

    @Scheduled(cron = "${medical.collector.cron:0 0 * * * *}")
    public void scheduledCollect() {
        log.debug("定时数据采集触发");
        collectorService.scheduledRun();
    }
}
