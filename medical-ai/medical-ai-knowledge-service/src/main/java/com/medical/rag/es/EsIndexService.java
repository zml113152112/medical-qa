package com.medical.rag.es;

/**
 * ES 索引写入（knowledge-service 写路径）：把 PostgreSQL 白名单切片同步到 ES 写别名。
 *
 * <p>所有方法幂等：文档级刷新 = 按 document_id 删除旧副本 + 重灌当前合规切片；
 * 全量重建 = 清空 + 重灌；定时补偿 = 以 PG（chunk_id + content_hash）为真源做差异修复
 * （只处理数字 chunk_id，外部/样例文档不自动删除，召回时也会被白名单回查丢弃）。</p>
 */
public interface EsIndexService {

    /**
     * 补偿结果。
     *
     * @param upserted       补写条数（按文档级刷新重灌）
     * @param deleted        删除的多余副本条数
     * @param dirtyDocuments 涉及补写的文档数
     * @param missing        PG 有但 ES 缺失或 content_hash 不一致的切片数
     * @param extra          ES 有但 PG 已无（下线/删除/过期/停用）的数字切片数
     * @param failed        补写失败的文档数（留待下次补偿重试，不计入 upserted）
     */
    public record CompensateResult(int upserted, long deleted, int dirtyDocuments, int missing, int extra, int failed) {
    }

    int refreshDocument(Long documentId);

    long deleteDocument(Long documentId);

    int reindexAll();

    CompensateResult compensate();

}
