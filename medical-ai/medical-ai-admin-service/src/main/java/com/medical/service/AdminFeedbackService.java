package com.medical.service;

import com.medical.vo.QaFeedbackVO;
import java.util.List;

/**
 * 管理后台反馈查询服务（只读 qa_feedback 表；写入由 mini-service 在提交反馈时完成）。
 */
public interface AdminFeedbackService {

    List<QaFeedbackVO> recent(int limit);

}
