package com.medical.mapper;

import lombok.Getter;
import lombok.Setter;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/**
 * ES 索引同步专用查询：从 PostgreSQL 真源读取「合规且已向量化」的切片（v_rag_eligible_chunks + embedding）。
 *
 * <p>只与 scripts/es-import.js --from-db 的字段口径一致；H2 单测环境不执行这些 SQL
 * （测试 profile 中 ES 同步开关关闭）。SQL 统一维护在 mapper/EsSyncMapper.xml。</p>
 */
@Mapper
public interface EsSyncMapper {

    /** 单文档的合规且已向量化切片（按 chunk_index 排序）。 */
    List<EsChunkRow> selectEligibleByDocument(@Param("documentId") Long documentId);

    /** 全部合规且已向量化切片（全量重建用）。 */
    List<EsChunkRow> selectAllEligible();

    /** PG 侧合规切片的 (chunk_id, document_id, content_hash)，定时补偿与 ES 副本比对用。 */
    List<EsChunkHashRow> selectEligibleHashes();

    /** 索引文档行（字段与 ES 文档字段一一对应）。 */
    @Getter
    @Setter
    class EsChunkRow {
        private String chunkId;
        private String documentId;
        private Integer chunkIndex;
        private String chunkTitle;
        private String content;
        private String sectionPath;
        private String sourcePage;
        private String documentTitle;
        private Long categoryId;
        private String reviewStatus;
        private String status;
        private Integer tokenCount;
        private String source;
        private String publisher;
        private String sourceUrl;
        private String version;
        private String publishDate;
        private String effectiveDate;
        private String expireDate;
        private String contentHash;
        private String embeddingText;

    }

    /** 补偿比对行。 */
    @Getter
    @Setter
    class EsChunkHashRow {
        private String chunkId;
        private String documentId;
        private String contentHash;

    }
}
