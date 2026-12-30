package com.medical.knowledge.impl;

import com.medical.utils.HashUtil;
import com.medical.ai.EmbeddingProvider;
import com.medical.common.BusinessException;
import com.medical.common.ResultCode;
import com.medical.config.EmbeddingProperties;
import com.medical.config.RagProperties;
import com.medical.mapper.VectorizationMapper;
import com.medical.rag.es.ChunkIndexEvent;
import com.medical.service.AuditService;
import com.medical.vo.BackfillResultVO;
import com.medical.vo.VectorizationStatusVO;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import com.medical.knowledge.VectorizationService;

import com.medical.common.enums.AuditTargetTypeEnum;
import jakarta.annotation.Resource;
/**
 * 第三阶段：Embedding 向量化回填（增量 / 全量）。
 *
 * <p>扫描 medical_chunk 中启用且未向量化的切片，用当前 EmbeddingProvider 生成
 * {@code medical.ai.embedding.dimension} 配置维度（默认 512）的向量，通过 VectorStringTypeHandler
 * 写入对应维度的 pgvector 列并回写 INDEXED / indexed_time / content_hash。
 * 检索侧（PgVectorKnowledgeRetriever）使用同一个 EmbeddingProvider，保证向量空间一致。</p>
 */
@Service
@Slf4j
public class VectorizationServiceImpl implements VectorizationService {

    @Resource
    public VectorizationMapper vectorizationMapper;
    @Resource
    public EmbeddingProvider embeddingProvider;
    @Resource
    public EmbeddingProperties embeddingProperties;
    @Resource
    public RagProperties ragProperties;
    @Resource
    public AuditService auditService;
    /** 索引同步事件发布器：回填完成后刷新涉及文档的 ES 副本 */
    @Resource
    public ApplicationEventPublisher eventPublisher;
    /** 失败重试计数缓存上限，超过后淘汰最久未更新的条目，避免长期运行内存无界增长（CR-021） */
    private static final int MAX_ATTEMPT_TRACKING = 10_000;

    private final AtomicBoolean running = new AtomicBoolean(false);
    private final Map<Long, AttemptCounter> attempts = new ConcurrentHashMap<>();
    private volatile BackfillResultVO lastResult;

    private record AttemptCounter(int count, long lastSeenMillis) {
    }

    /** 当前回填统计与配置，供管理后台展示。 */
    public VectorizationStatusVO status() {
        VectorizationMapper.Stats stats = vectorizationMapper.stats();
        VectorizationStatusVO vo = new VectorizationStatusVO();
        vo.setTotal(stats.getTotal());
        vo.setIndexed(stats.getIndexed());
        vo.setPending(stats.getPending());
        vo.setFailed(stats.getFailed());
        vo.setEligible(stats.getEligible());
        vo.setCoverage(stats.getTotal() == 0 ? 100.0d
                : Math.round(stats.getIndexed() * 10000.0d / stats.getTotal()) / 100.0d);
        vo.setProvider(embeddingProvider.getProviderName());
        vo.setDimension(embeddingProperties.getDimension());
        try {
            vo.setDbVectorType(vectorizationMapper.selectEmbeddingColumnType());
        } catch (Exception e) {
            log.debug("读取 pgvector 列类型失败（非 PostgreSQL 环境）: {}", e.getMessage());
        }
        vo.setRetriever(ragProperties.getRetriever());
        vo.setRunning(running.get());
        vo.setLastResult(lastResult);
        return vo;
    }

    /** 异步触发（启动事件 / 后台按钮可选用），避免阻塞应用启动。 */
    @Async("parseTaskExecutor")
    public void backfillAsync() {
        try {
            // @Scheduled 首次执行与 ApplicationReadyEvent 几乎同时，稍作延迟避免撞上同一把回填锁
            Thread.sleep(1500L);
            backfill(false, null);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            log.warn("启动自动回填跳过: {}", e.getMessage());
        }
    }

    /**
     * 执行一次回填。
     *
     * @param force true 时忽略向量化状态，对全部启用切片重新生成（切换 Embedding 模型后必须执行）
     * @param limit 本轮最多处理条数，null 取配置 batch-size
     */
    public BackfillResultVO backfill(boolean force, Integer limit) {
        if (!running.compareAndSet(false, true)) {
            throw new BusinessException(ResultCode.VECTORIZATION_RUNNING);
        }
        long start = System.currentTimeMillis();
        BackfillResultVO result = new BackfillResultVO();
        result.setForce(force);
        result.setProvider(embeddingProvider.getProviderName());
        result.setDimension(embeddingProperties.getDimension());
        try {
            // 切换 Embedding 模型后必须先跑维度迁移：模型维度、配置维度、pgvector 列类型三者一致
            try {
                String columnType = vectorizationMapper.selectEmbeddingColumnType();
                String expected = "vector(" + embeddingProperties.getDimension() + ")";
                if (columnType != null && !columnType.equalsIgnoreCase(expected)) {
                    throw new BusinessException(ResultCode.EMBEDDING_DIMENSION_MISMATCH,
                            "pgvector 列类型为 " + columnType + "，当前模型需要 " + expected + "，请执行对应维度迁移脚本");
                }
            } catch (BusinessException e) {
                throw e;
            } catch (Exception e) {
                log.debug("跳过 pgvector 列维度核对（非 PostgreSQL 环境）: {}", e.getMessage());
            }
            int size = limit == null || limit <= 0
                    ? ragProperties.getVectorization().getBatchSize()
                    : Math.min(limit, 1000);
            List<VectorizationMapper.PendingChunk> chunks = force
                    ? vectorizationMapper.selectAllEnabled(size)
                    : vectorizationMapper.selectPending(size);
            result.setScanned(chunks.size());
            Set<Long> indexedDocuments = new LinkedHashSet<>();
            int maxRetry = Math.max(1, ragProperties.getVectorization().getMaxRetry());
            for (VectorizationMapper.PendingChunk chunk : chunks) {
                Long id = chunk.getChunkId();
                if (!force && failureCount(id) >= maxRetry) {
                    result.setSkipped(result.getSkipped() + 1);
                    continue;
                }
                try {
                    float[] vector = embeddingProvider.embed(embeddingText(chunk));
                    if (vector.length != embeddingProperties.getDimension()) {
                        throw new BusinessException(ResultCode.EMBEDDING_DIMENSION_MISMATCH,
                                "期望 " + embeddingProperties.getDimension() + " 维，实际 " + vector.length + " 维");
                    }
                    String contentHash = chunk.getContentHash();
                    if (contentHash == null || contentHash.isBlank()) {
                        contentHash = HashUtil.sha256(chunk.getContent() == null ? "" : chunk.getContent());
                    }
                    int updated = vectorizationMapper.updateEmbedding(id, toVectorLiteral(vector),
                            LocalDateTime.now(), contentHash, embeddingProperties.getDimension());
                    if (updated != 1) {
                        throw new BusinessException(ResultCode.BUSINESS_ERROR, "切片 " + id + " 向量写入未命中任何行");
                    }
                    result.setIndexed(result.getIndexed() + 1);
                    if (chunk.getDocumentId() != null) {
                        indexedDocuments.add(chunk.getDocumentId());
                    }
                    attempts.remove(id);
                } catch (Exception e) {
                    result.setFailed(result.getFailed() + 1);
                    trackFailure(id);
                    try {
                        vectorizationMapper.markFailed(id);
                    } catch (Exception ignored) {
                        // 状态回写失败不覆盖原始异常
                    }
                    log.warn("切片 {} 向量化失败: {}", id, e.getMessage());
                }
            }
            result.setDurationMs(System.currentTimeMillis() - start);
            result.setFinishTime(LocalDateTime.now());
            lastResult = result;
            auditService.record("VECTORIZATION_BACKFILL", AuditTargetTypeEnum.CHUNK.name(), null,
                    "provider=" + result.getProvider() + ",force=" + force + ",indexed=" + result.getIndexed()
                            + ",failed=" + result.getFailed());
            log.info("向量化回填完成: scanned={}, indexed={}, failed={}, skipped={}, force={}, {}ms",
                    result.getScanned(), result.getIndexed(), result.getFailed(), result.getSkipped(),
                    force, result.getDurationMs());
            // 新获得向量的切片可能已处于白名单内（已发布文档）：刷新涉及文档的 ES 副本
            for (Long documentId : indexedDocuments) {
                eventPublisher.publishEvent(ChunkIndexEvent.refresh(documentId));
            }
            return result;
        } finally {
            running.set(false);
        }
    }

    /** 全量重建（等价于 force=true，并清空失败重试计数）。 */
    public BackfillResultVO reindex(Integer limit) {
        attempts.clear();
        return backfill(true, limit);
    }

    private int failureCount(Long id) {
        AttemptCounter counter = attempts.get(id);
        return counter == null ? 0 : counter.count();
    }

    private void trackFailure(Long id) {
        attempts.compute(id, (key, old) -> new AttemptCounter(
                old == null ? 1 : old.count() + 1, System.currentTimeMillis()));
        trimAttempts();
    }

    /** 有界缓存：淘汰最久未失败的一半条目，保证重试上限语义的同时限制内存占用。 */
    private void trimAttempts() {
        int size = attempts.size();
        if (size <= MAX_ATTEMPT_TRACKING) {
            return;
        }
        attempts.entrySet().stream()
                .sorted(Map.Entry.comparingByValue(Comparator.comparingLong(AttemptCounter::lastSeenMillis)))
                .limit(size - MAX_ATTEMPT_TRACKING / 2)
                .forEach(entry -> attempts.remove(entry.getKey(), entry.getValue()));
    }

    private String embeddingText(VectorizationMapper.PendingChunk chunk) {
        String title = chunk.getTitle() == null ? "" : chunk.getTitle();
        String content = chunk.getContent() == null ? "" : chunk.getContent();
        return (title + "\n" + content).trim();
    }

    private String toVectorLiteral(float[] vector) {
        StringBuilder sb = new StringBuilder(vector.length * 9 + 2);
        sb.append('[');
        for (int i = 0; i < vector.length; i++) {
            if (i > 0) sb.append(',');
            sb.append(String.format(java.util.Locale.ROOT, "%.6f", vector[i]));
        }
        return sb.append(']').toString();
    }
}
