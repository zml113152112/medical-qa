package com.medical.collector;

import com.medical.knowledge.DocumentParseService;

/**
 * 采集条目入库：把 {@link CollectedItem} 写成标准知识文档（文档 → 版本 → 切片 → 标签 → 审核记录）。
 *
 * <p>复用现有链路与约束：切片由 {@link DocumentParseService#rebuildChunks} 生成（章节优先切分、
 * 写入 content_hash 与 context_meta）；去重按 source_url 与标题；autoPublish=true 时直接置为
 * APPROVED + PUBLISHED 并写入自动审核记录、审计日志，事务提交后发布 REFRESH 事件同步 ES；
 * autoPublish=false 时落为 PENDING + DRAFT 待人工审核。</p>
 */
public interface CollectorIngestService {

    /** 入库结果：skipped=true 表示命中幂等去重，未新建文档。 */
    public record Outcome(Long documentId, int chunkCount, boolean skipped, boolean published) {
    }

    Outcome ingest(CollectedItem item, boolean autoPublish, String operator);

}
