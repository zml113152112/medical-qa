package com.medical.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.ArrayList;
import java.util.List;

/**
 * Elasticsearch 召回与索引同步配置（medical.rag.es.*）。
 *
 * <p>仅在 {@code medical.rag.retriever=es} 时参与召回；索引同步由 {@code sync.enabled} 独立控制，
 * 便于在切换召回引擎之前先让 ES 副本保持同步。</p>
 */
@ConfigurationProperties(prefix = "medical.rag.es")
@Getter
@Setter
public class EsProperties {

    /** ES 地址（容器内 http://elasticsearch:9200，宿主机 http://127.0.0.1:9200） */
    private String baseUrl = "http://127.0.0.1:9200";
    /** 读别名：只读检索入口，指向当前物理索引 */
    private String indexReadAlias = "medical_chunk_read";
    /** 写别名：只写入口（is_write_index=true） */
    private String indexWriteAlias = "medical_chunk_write";
    /** 导入管道（清洗 / 状态大写 / 日期标准化 / indexed_at） */
    private String pipeline = "medical_chunk_pipeline";
    /** 连接超时（毫秒） */
    private int connectTimeoutMs = 300;
    /** 读取超时（毫秒，检索路径）：单路查询超时即只降级该路 */
    private int readTimeoutMs = 800;
    /**
     * 写入/扫描读取超时（毫秒）：bulk 带 refresh=wait_for、delete_by_query 带 refresh=true
     * 需要等待 ES 刷新段，耗时远高于查询，不能与检索共用 800ms。
     */
    private int writeReadTimeoutMs = 5000;
    /** kNN 候选数（num_candidates），需不小于 k；50 约 2.5×k，兼顾召回率与 ES CPU */
    private int numCandidates = 50;
    /** BM25 检索字段与权重（与 scripts/verify-es.js 的 multi_match 口径一致） */
    private List<String> fields = new ArrayList<>(
            List.of("chunk_title^3", "document_title^2", "section_path^2", "content^1"));
    /** 两路均失败（或无可用候选）时的降级引擎：pgvector（默认）| none */
    private String fallback = "pgvector";

    private final Sync sync = new Sync();

    /** 索引同步（写路径事件 + 定时补偿 + 全量重建） */
    @Getter
    @Setter
    public static class Sync {
        /** 总开关：为 false 时写路径事件与定时补偿均不访问 ES */
        private boolean enabled = true;
        /** 定时补偿 cron（默认每 5 分钟） */
        private String compensateCron = "0 */5 * * * *";

    }
}
