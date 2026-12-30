package com.medical.knowledge;

import com.medical.ai.EmbeddingProvider;
import com.medical.vo.BackfillResultVO;
import com.medical.vo.VectorizationStatusVO;

/**
 * 第三阶段：Embedding 向量化回填（增量 / 全量）。
 *
 * <p>扫描 medical_chunk 中启用且未向量化的切片，用当前 EmbeddingProvider 生成 1536 维向量，
 * 通过 VectorStringTypeHandler 写入 vector(1536) 列并回写 INDEXED / indexed_time / content_hash。
 * 检索侧（PgVectorKnowledgeRetriever）使用同一个 EmbeddingProvider，保证向量空间一致。</p>
 */
public interface VectorizationService {

    VectorizationStatusVO status();

    void backfillAsync();

    BackfillResultVO backfill(boolean force, Integer limit);

    BackfillResultVO reindex(Integer limit);

}
