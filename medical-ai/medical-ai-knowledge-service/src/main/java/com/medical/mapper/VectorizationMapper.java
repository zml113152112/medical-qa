package com.medical.mapper;

import lombok.Getter;
import lombok.Setter;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 第三阶段向量化回填专用 SQL（pgvector / PostgreSQL 16）。
 * 仅在 medical.rag.retriever=pgvector 时被调用；H2 单测上下文不会执行这些语句。
 * SQL 统一维护在 mapper/VectorizationMapper.xml。
 */
@Mapper
public interface VectorizationMapper {

    /** 增量：启用切片中尚未完成向量化的部分。 */
    List<PendingChunk> selectPending(@Param("limit") int limit);

    /** 全量重建（切换 Embedding 模型后）：所有启用切片。 */
    List<PendingChunk> selectAllEnabled(@Param("limit") int limit);

    /** 写入配置维度的向量并置 INDEXED；维度由 medical.ai.embedding.dimension 注入，须与列类型一致。 */
    int updateEmbedding(@Param("id") Long id, @Param("vector") String vector,
                        @Param("indexedTime") LocalDateTime indexedTime,
                        @Param("contentHash") String contentHash,
                        @Param("dimension") int dimension);

    /** 读取 pgvector 列的实际类型（如 vector(512)），用于维度一致性核对。 */
    String selectEmbeddingColumnType();

    int markFailed(@Param("id") Long id);

    /** 回填覆盖率统计（仅启用切片，白名单命中数单列）。 */
    Stats stats();

    @Getter
    @Setter
    class PendingChunk {
        private Long chunkId;
        private Long documentId;
        private String title;
        private String content;
        private String contentHash;
        private String embeddingStatus;
        private LocalDateTime createTime;

    }

    @Getter
    @Setter
    class Stats {
        private long total;
        private long indexed;
        private long pending;
        private long failed;
        private long eligible;

    }
}
