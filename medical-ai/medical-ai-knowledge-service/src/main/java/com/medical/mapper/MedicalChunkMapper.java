package com.medical.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.medical.entity.MedicalChunk;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

@Mapper
public interface MedicalChunkMapper extends BaseMapper<MedicalChunk> {

    /**
     * RAG 检索白名单查询：仅返回审核通过、已发布、未过期、已启用的知识切片。
     * 第三阶段可在此基础上叠加 pgvector 向量检索。
     */
    List<MedicalChunk> selectEligibleByKeyword(@Param("keyword") String keyword,
                                               @Param("limit") int limit);
}
