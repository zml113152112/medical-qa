package com.medical.rag.es;

import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * ES 访问抽象（检索 + 索引写入）。生产实现为 {@link RestEsClient}，单测用桩实现隔离真实 ES。
 */
public interface EsClient {

    /** 词法召回（BM25 + IK 分词），返回命中与原始 BM25 分。 */
    List<EsHit> bm25(String question, List<String> fields, int size);

    /** 向量召回（kNN，cosine），返回命中与 ES kNN 原始分（=(1+cos)/2）。 */
    List<EsHit> knn(float[] queryVector, int k, int numCandidates);

    /** 批量写入（index 覆盖，带 ingest pipeline 与 refresh=wait_for），返回成功条数。 */
    int indexDocuments(List<Map<String, Object>> docs);

    /** 按 document_id 删除整篇文档的切片副本，返回删除条数。 */
    long deleteByDocument(String documentId);

    /**
     * 删除某文档下「不在 keepChunkIds 中」的过期副本，返回删除条数。
     * 用于「先写入新副本再清理旧副本」，避免先删后写造成检索空窗（CR-010）。
     */
    long deleteByDocumentExcluding(String documentId, Collection<String> keepChunkIds);

    /** 按 chunk_id 列表删除（补偿清理用），返回删除条数。 */
    long deleteByChunkIds(Collection<String> chunkIds);

    /** 清空读别名下全部文档（全量重建用），返回删除条数。 */
    long deleteAll();

    /** 读取当前索引全部文档的 chunk_id → content_hash（定时补偿比对用）。 */
    Map<String, String> chunkHashes();
}
