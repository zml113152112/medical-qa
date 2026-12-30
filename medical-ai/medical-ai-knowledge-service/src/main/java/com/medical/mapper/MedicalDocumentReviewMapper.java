package com.medical.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.medical.entity.MedicalDocumentReview;
import org.apache.ibatis.annotations.Mapper;

/** medical_document_review（V2 新增表，审核可追溯） */
@Mapper
public interface MedicalDocumentReviewMapper extends BaseMapper<MedicalDocumentReview> {
}
