package com.medical.service;

import com.medical.bo.QaFeedbackBo;
import com.medical.vo.QaFeedbackVO;
import java.util.List;

/**
 * 用户反馈服务（第四阶段）：仅关联消息/会话 ID，不采集患者身份信息。
 */
public interface QaFeedbackService {

    Long submit(QaFeedbackBo request);

    List<QaFeedbackVO> listByMessage(Long messageId);

}
