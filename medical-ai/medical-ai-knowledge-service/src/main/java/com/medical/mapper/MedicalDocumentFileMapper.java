package com.medical.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.medical.entity.MedicalDocumentFile;
import org.apache.ibatis.annotations.Mapper;

/** medical_document_file（V2 新增表，SHA-256 去重） */
@Mapper
public interface MedicalDocumentFileMapper extends BaseMapper<MedicalDocumentFile> {
}
