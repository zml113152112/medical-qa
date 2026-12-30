package com.medical.service;

import com.medical.common.PageResult;
import com.medical.vo.CategoryTreeVO;
import com.medical.vo.PublicDocumentVO;
import com.medical.vo.PublicSearchVO;
import java.util.List;

/**
 * C 端公开只读接口（接口设计 2.16）：只返回审核通过、已发布、有效期内且启用的知识。
 * 数据走 v_rag_eligible_chunks 白名单视图，不返回草稿/驳回/下线/过期内容与解析日志。
 */
public interface PublicKnowledgeService {

    List<CategoryTreeVO> categories(String categoryType);

    PublicDocumentVO document(Long id);

    PageResult<PublicSearchVO> search(String keyword, String categoryType, int pageNum, int pageSize);

}
