package com.medical.rag.es;

/** ES 单路检索命中：切片 ID 与 ES 原始得分（向量路为 kNN 归一化分，词法路为 BM25 分）。 */
public record EsHit(String chunkId, double rawScore) {
}
