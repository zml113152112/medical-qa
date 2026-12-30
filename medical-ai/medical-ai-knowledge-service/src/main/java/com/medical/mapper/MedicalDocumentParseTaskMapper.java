package com.medical.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.medical.entity.MedicalDocumentParseTask;
import org.apache.ibatis.annotations.Mapper;

/** medical_document_parse_task（V2 新增表，8 章解析流程） */
@Mapper
public interface MedicalDocumentParseTaskMapper extends BaseMapper<MedicalDocumentParseTask> {
}
