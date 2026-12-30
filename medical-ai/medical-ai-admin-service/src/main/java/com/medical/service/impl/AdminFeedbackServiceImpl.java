package com.medical.service.impl;

import com.medical.entity.QaFeedback;
import com.medical.mapper.QaFeedbackMapper;
import com.medical.vo.QaFeedbackVO;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import com.medical.service.AdminFeedbackService;

import com.medical.utils.TimeUtil;
import jakarta.annotation.Resource;
/**
 * 管理后台反馈查询服务（只读 qa_feedback 表；写入由 mini-service 在提交反馈时完成）。
 */
@Service
public class AdminFeedbackServiceImpl implements AdminFeedbackService {

    @Resource
    public QaFeedbackMapper feedbackMapper;

    public List<QaFeedbackVO> recent(int limit) {
        int max = Math.max(1, Math.min(limit, 100));
        return toVOs(feedbackMapper.selectRecent(max));
    }

    private List<QaFeedbackVO> toVOs(List<QaFeedback> rows) {
        List<QaFeedbackVO> result = new ArrayList<>();
        for (QaFeedback row : rows) {
            QaFeedbackVO vo = new QaFeedbackVO();
            vo.setId(row.getId() == null ? null : String.valueOf(row.getId()));
            vo.setMessageId(row.getMessageId() == null ? null : String.valueOf(row.getMessageId()));
            vo.setSessionId(row.getSessionId() == null ? null : String.valueOf(row.getSessionId()));
            vo.setRating(row.getRating());
            vo.setComment(row.getComment());
            vo.setCreateTime(TimeUtil.formatOrEmpty(row.getCreateTime()));
            result.add(vo);
        }
        return result;
    }
}
