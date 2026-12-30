package com.medical.mapper;

import lombok.Getter;
import lombok.Setter;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/**
 * 第三阶段混合检索 SQL（PostgreSQL 16 + pgvector + pg_trgm）。
 * 两路召回都以 v_rag_eligible_chunks 为入口/内连接，落实知识权限过滤（需求 5.4）。
 * SQL 统一维护在 mapper/RagSearchMapper.xml。
 */
@Mapper
public interface RagSearchMapper {

    /** 词法召回：pg_trgm 相似度 + ILIKE 子串（中文无需分词器）。 */
    List<RagHit> lexicalSearch(@Param("question") String question,
                               @Param("keyword") String keyword,
                               @Param("threshold") double threshold,
                               @Param("limit") int limit);

    /** 向量召回：HNSW 余弦距离排序，INNER JOIN 白名单视图保证合规。 */
    List<RagHit> vectorSearch(@Param("qv") String queryVector,
                              @Param("limit") int limit,
                              @Param("dimension") int dimension);

    @Getter
    @Setter
    class RagHit {
        private Long chunkId;
        private Long documentId;
        private String chunkTitle;
        private String content;
        private String documentTitle;
        private String source;
        private String publisher;
        private String version;
        private String sourcePage;
        private String sectionPath;
        private Double lexicalScore;
        private Double vectorScore;

    }
}
