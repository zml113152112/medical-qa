package com.medical.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.medical.entity.MedicalDocumentTag;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;

/** medical_document_tag */
@Mapper
public interface MedicalDocumentTagMapper extends BaseMapper<MedicalDocumentTag> {

    @Select("SELECT COUNT(DISTINCT document_id) FROM medical_document_tag")
    long countDistinctDocuments();

    @Select("SELECT COALESCE(MAX(cnt), 0) FROM (SELECT COUNT(*) AS cnt FROM medical_document_tag GROUP BY document_id) s")
    long maxTagsPerDocument();
}
