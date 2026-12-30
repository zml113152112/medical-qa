package com.medical.service.impl;

import org.springframework.transaction.annotation.Transactional;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.medical.common.BusinessException;
import com.medical.common.ResultCode;
import com.medical.bo.QaFeedbackBo;
import com.medical.entity.QaFeedback;
import com.medical.entity.QaMessage;
import com.medical.entity.QaSession;
import com.medical.mapper.QaFeedbackMapper;
import com.medical.mapper.QaMessageMapper;
import com.medical.mapper.QaSessionMapper;
import com.medical.security.AuthContext;
import com.medical.security.LoginUser;
import com.medical.vo.QaFeedbackVO;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import com.medical.service.QaFeedbackService;

import com.medical.utils.TimeUtil;
import jakarta.annotation.Resource;
/**
 * 用户反馈服务（第四阶段）：仅关联消息/会话 ID，不采集患者身份信息。
 */
@Service
public class QaFeedbackServiceImpl implements QaFeedbackService {

    @Resource
    public QaFeedbackMapper feedbackMapper;
    @Resource
    public QaMessageMapper messageMapper;
    @Resource
    public QaSessionMapper sessionMapper;

    /** 提交反馈，返回反馈记录 ID */
    @Transactional(rollbackFor = Exception.class)
    public Long submit(QaFeedbackBo request) {
        QaMessage message = messageMapper.selectById(request.getMessageId());
        if (message == null || !ownsMessage(message)) {
            throw new BusinessException(ResultCode.MESSAGE_NOT_FOUND);
        }
        QaFeedback feedback = new QaFeedback();
        feedback.setId(IdWorker.getId());
        feedback.setMessageId(message.getId());
        feedback.setSessionId(message.getSessionId());
        feedback.setRating(request.getRating());
        feedback.setComment(request.getComment());
        feedback.setCreateTime(LocalDateTime.now());
        feedbackMapper.insert(feedback);
        return feedback.getId();
    }

    public List<QaFeedbackVO> listByMessage(Long messageId) {
        if (messageId == null) {
            return List.of();
        }
        QaMessage message = messageMapper.selectById(messageId);
        if (message == null || !ownsMessage(message)) {
            throw new BusinessException(ResultCode.MESSAGE_NOT_FOUND);
        }
        return toVOs(feedbackMapper.selectList(new LambdaQueryWrapper<QaFeedback>()
                .eq(QaFeedback::getMessageId, messageId)
                .orderByDesc(QaFeedback::getCreateTime)));
    }

    /** 校验消息所属会话归属于当前登录用户（ADMIN 可跨用户查看） */
    private boolean ownsMessage(QaMessage message) {
        LoginUser user = AuthContext.get();
        if (user == null || user.getId() == null) {
            return false;
        }
        if ("ADMIN".equalsIgnoreCase(user.getRoleCode())) {
            return true;
        }
        if (message.getSessionId() == null) {
            return false;
        }
        QaSession session = sessionMapper.selectById(message.getSessionId());
        return session != null && user.getId().equals(session.getUserId());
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
