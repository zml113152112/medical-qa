package com.medical.rag.es.impl;


import com.medical.rag.es.ChunkIndexEvent;
import com.medical.rag.es.EsIndexService;
import com.medical.common.BusinessException;
import com.medical.common.ResultCode;
import com.medical.config.EsProperties;
import com.medical.config.RagProperties;
import com.medical.service.AuditService;
import com.medical.utils.TimeUtil;
import com.medical.vo.RagEsReindexVO;
import com.medical.rag.RecallResultCache;
import com.medical.vo.RagEsSyncStatusVO;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.time.LocalDateTime;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import com.medical.rag.es.EsSyncService;

import com.medical.common.enums.AuditTargetTypeEnum;
import jakarta.annotation.Resource;
/**
 * ES 索引同步编排：写路径事务提交后的事件同步 + 定时补偿 + 全量重建 + 状态查询。
 *
 * <p>ES 是检索副本而非真源：事件同步失败只记日志（{@code lastResult=FAIL: ...}），
 * 不影响知识库写操作；漏掉的差异由定时补偿（默认 5 分钟）自动修复。</p>
 */
@Service
@Slf4j
public class EsSyncServiceImpl implements EsSyncService {

    @Resource
    public EsIndexService esIndexService;
    @Resource
    public EsProperties esProperties;
    @Resource
    public RagProperties ragProperties;
    @Resource
    public AuditService auditService;
    @Resource
    public RecallResultCache recallResultCache;

    private final AtomicBoolean running = new AtomicBoolean(false);
    private final AtomicReference<String> lastResult = new AtomicReference<>("NONE");

    private volatile String lastCompensateTime;
    private volatile int lastUpserted;
    private volatile long lastDeleted;
    private volatile long lastDurationMs;


    /**
     * 写路径事件：业务事务提交后刷新/删除该文档的 ES 副本（无事务时立即执行）。
     */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onChunkIndexEvent(ChunkIndexEvent event) {
        if (!enabled() || event == null || event.documentId() == null) {
            return;
        }
        try {
            if (event.type() == ChunkIndexEvent.Type.DELETE) {
                esIndexService.deleteDocument(event.documentId());
            } else {
                esIndexService.refreshDocument(event.documentId());
            }
            lastResult.set("OK");
            bumpRecallCache();
        } catch (Exception e) {
            lastResult.set("FAIL: " + e.getMessage());
            log.warn("ES 索引同步失败（文档 {}，{}），将由定时补偿修复: {}",
                    event.documentId(), event.type(), e.getMessage());
        }
    }

    /** 定时补偿（默认每 5 分钟）：修复漏写 / 变脏 / 多余副本。 */
    @Scheduled(cron = "${medical.rag.es.sync.compensate-cron:0 */5 * * * *}")
    public void scheduledCompensate() {
        if (!enabled() || !running.compareAndSet(false, true)) {
            return;
        }
        try {
            doCompensate();
        } catch (Exception e) {
            lastResult.set("FAIL: " + e.getMessage());
            log.warn("ES 定时补偿失败: {}", e.getMessage());
        } finally {
            running.set(false);
        }
    }

    /** 手动补偿（管理接口 / 验收脚本调用）。 */
    public EsIndexService.CompensateResult compensate() {
        if (!running.compareAndSet(false, true)) {
            throw new BusinessException(ResultCode.BUSINESS_ERROR, "ES 同步任务正在执行，请稍后重试");
        }
        try {
            return doCompensate();
        } finally {
            running.set(false);
        }
    }

    /** 全量重建：清空读别名下全部文档后重灌全部合规切片（管理接口调用，写审计日志）。 */
    public RagEsReindexVO reindex() {
        if (!running.compareAndSet(false, true)) {
            throw new BusinessException(ResultCode.BUSINESS_ERROR, "ES 同步任务正在执行，请稍后重试");
        }
        long start = System.currentTimeMillis();
        try {
            int indexed = esIndexService.reindexAll();
            long cost = System.currentTimeMillis() - start;
            lastCompensateTime = TimeUtil.format(LocalDateTime.now());
            lastUpserted = indexed;
            lastDeleted = 0L;
            lastDurationMs = cost;
            lastResult.set("OK");
            bumpRecallCache();
            auditService.record("ES_REINDEX", AuditTargetTypeEnum.INDEX.name(), null,
                    "ES 全量重建完成: 写入 " + indexed + " 条, " + cost + "ms");
            RagEsReindexVO vo = new RagEsReindexVO();
            vo.setIndexed(indexed);
            vo.setDurationMs(cost);
            vo.setFinishTime(lastCompensateTime);
            return vo;
        } catch (Exception e) {
            lastResult.set("FAIL: " + e.getMessage());
            throw new BusinessException(ResultCode.BUSINESS_ERROR, "ES 全量重建失败: " + e.getMessage());
        } finally {
            running.set(false);
        }
    }

    /** 同步状态（管理接口 / 验收脚本观测）。 */
    public RagEsSyncStatusVO status() {
        RagEsSyncStatusVO vo = new RagEsSyncStatusVO();
        vo.setRetriever(ragProperties.getRetriever());
        vo.setSyncEnabled(enabled());
        vo.setCompensateCron(esProperties.getSync().getCompensateCron());
        vo.setRunning(running.get());
        vo.setLastResult(lastResult.get());
        vo.setLastCompensateTime(lastCompensateTime);
        vo.setLastUpserted(lastUpserted);
        vo.setLastDeleted(lastDeleted);
        vo.setLastDurationMs(lastDurationMs);
        return vo;
    }

    private EsIndexService.CompensateResult doCompensate() {
        long start = System.currentTimeMillis();
        EsIndexService.CompensateResult result = esIndexService.compensate();
        long cost = System.currentTimeMillis() - start;
        lastCompensateTime = TimeUtil.format(LocalDateTime.now());
        lastUpserted = result.upserted();
        lastDeleted = result.deleted();
        lastDurationMs = cost;
        lastResult.set(result.failed() > 0 ? "PARTIAL: " + result.failed() + " 个文档补写失败" : "OK");
        if (result.missing() > 0 || result.extra() > 0) {
            log.info("ES 补偿完成: 缺失/变脏 {} 条 → 补写 {} 条（{} 个文档），多余 {} 条 → 删除 {} 条，{}ms",
                    result.missing(), result.upserted(), result.dirtyDocuments(), result.extra(), result.deleted(), cost);
        }
        if (result.upserted() > 0 || result.deleted() > 0) {
            bumpRecallCache();
        }
        return result;
    }

    /** ES 副本变化后使召回结果缓存失效（递增全局版本号，旧 key 依赖 TTL 回收）。 */
    private void bumpRecallCache() {
        if (recallResultCache != null) {
            recallResultCache.bumpVersion();
        }
    }

    private boolean enabled() {
        return esProperties.getSync().isEnabled();
    }
}
