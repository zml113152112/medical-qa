package com.medical.service;

import com.medical.common.PageResult;
import com.medical.entity.MedicalDocumentParseTask;
import com.medical.vo.ParseTaskVO;

/** 解析任务业务（接口设计 2.12）：状态查询、列表、失败重试。 */
public interface ParseTaskService {

    ParseTaskVO get(Long id);

    PageResult<ParseTaskVO> list(String documentId, String status, int pageNum, int pageSize);

    ParseTaskVO retry(Long id);

    ParseTaskVO toVO(MedicalDocumentParseTask task);

}
