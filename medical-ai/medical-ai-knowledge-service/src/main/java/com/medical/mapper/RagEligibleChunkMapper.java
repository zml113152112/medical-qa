package com.medical.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.medical.entity.RagEligibleChunk;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.Collection;
import java.util.List;

/**
 * 检索白名单视图（只读）。第三阶段 RAG 检索与 C 端公开只读接口直接使用追加列，
 * 无需再改视图；此处提供关键词检索示例，过滤条件由视图自身保证。
 * SQL 统一维护在 mapper/RagEligibleChunkMapper.xml。
 */
@Mapper
public interface RagEligibleChunkMapper extends BaseMapper<RagEligibleChunk> {

    List<RagEligibleChunk> selectEligibleByKeyword(@Param("keyword") String keyword,
                                                   @Param("limit") int limit);

    /** C 端公开搜索总数：下推到 SQL，避免拉取最多 1000 条全字段切片到内存统计。 */
    long countPublicSearch(@Param("keyword") String keyword, @Param("categoryType") String categoryType);

    /** C 端公开搜索分页：SQL 层完成分类过滤、预览截断（200 字）与 LIMIT/OFFSET。 */
    List<RagEligibleChunk> searchPublicPage(@Param("keyword") String keyword,
                                           @Param("categoryType") String categoryType,
                                           @Param("limit") int limit,
                                           @Param("offset") int offset);

    /**
     * 按切片 ID 批量回查白名单（ES 召回后的合规闸门）：查不到即视为已下线/已驳回/已过期/停用，
     * 命中切片的内容与元数据也以本查询返回的 PG 行为准。
     */
    List<RagEligibleChunk> selectEligibleByIds(@Param("ids") Collection<Long> ids);
}
