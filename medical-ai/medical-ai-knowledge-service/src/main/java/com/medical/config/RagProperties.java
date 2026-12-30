package com.medical.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** 第三阶段 RAG 检索与向量化配置（medical.rag.*），见 docs/phase3-rag-design.md 第 7 节。 */
@ConfigurationProperties(prefix = "medical.rag")
@Getter
@Setter
public class RagProperties {

    /** pgvector（真实混合检索） | mock（第一阶段离线语料） */
    private String retriever = "pgvector";
    /** hybrid | mock */
    private String rerank = "hybrid";
    /** 单路召回候选数 */
    private int candidateSize = 20;
    private double lexicalWeight = 0.45d;
    private double vectorWeight = 0.55d;
    /** 融合分低于该值的候选丢弃 */
    private double minScore = 0.12d;
    /** 查询向量 Redis 缓存开关（减少重复 Embedding 推理，默认开启） */
    private boolean queryVectorCacheEnabled = true;
    /** 查询向量缓存 TTL（秒） */
    private long queryVectorCacheTtlSeconds = 1800L;
    /** 召回结果 Redis 缓存开关（相同问题直接返回命中列表，不访问 ES） */
    private boolean recallCacheEnabled = true;
    /** 召回结果缓存 TTL（秒） */
    private long recallCacheTtlSeconds = 60L;

    private final Vectorization vectorization = new Vectorization();

    @Getter
    @Setter
    public static class Vectorization {
        private boolean enabled = true;
        private boolean onStartup = true;
        /** 定时回填间隔（毫秒） */
        private long intervalMs = 300000L;
        private int batchSize = 100;
        private int maxRetry = 3;

    }
}
