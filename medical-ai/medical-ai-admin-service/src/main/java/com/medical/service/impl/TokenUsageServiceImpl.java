package com.medical.service.impl;

import com.medical.bo.TokenCountBo;
import com.medical.entity.QaMessage;
import com.medical.mapper.QaMessageMapper;
import com.medical.utils.TokenEstimator;
import com.medical.vo.TokenCountVO;
import com.medical.vo.TokenUsageVO;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import com.medical.service.TokenUsageService;

import com.medical.common.enums.MessageRoleEnum;
import com.medical.utils.TimeUtil;
import jakarta.annotation.Resource;
/**
 * 管理端 Token 计算与消耗统计。
 *
 * <p>问答消息落库时优先保存大模型真实 usage（prompt_tokens / completion_tokens），
 * 历史或 mock 消息缺少用量时按 {@link TokenEstimator} 估算补齐。</p>
 */
@Service
public class TokenUsageServiceImpl implements TokenUsageService {

    private static final String REAL_RULE = "真实用量（大模型 API 返回的 usage）";
    private static final String MIXED_RULE = "优先使用大模型返回的真实 usage；历史无用量消息按「中文/日韩/全角 1 字≈1 token，英文/数字/半角 4 字符≈1 token，空白不计费」估算";
    private static final int MAX_DAYS = 90;

    @Resource
    public QaMessageMapper messageMapper;

    /** 计算文本估算 Token 明细。 */
    public TokenCountVO count(TokenCountBo request) {
        String text = request == null || request.getText() == null ? "" : request.getText();
        TokenEstimator.Estimate est = TokenEstimator.estimate(text);
        TokenCountVO vo = new TokenCountVO();
        vo.setTextLength(text.length());
        vo.setCharacters(est.characters());
        vo.setCjkCharacters(est.cjkCharacters());
        vo.setOtherCharacters(est.otherCharacters());
        vo.setEstimatedTokens(est.tokens());
        vo.setModel(request == null || !StringUtils.hasText(request.getModel()) ? null : request.getModel().trim());
        vo.setRule(TokenEstimator.RULE);
        return vo;
    }

    /** 最近 days 天（含今日）AI 问答 Token 消耗：USER 消息计 Prompt，ASSISTANT 消息计 Completion。 */
    public TokenUsageVO usage(int days) {
        int window = Math.max(1, Math.min(days, MAX_DAYS));
        LocalDate today = LocalDate.now();
        LocalDate start = today.minusDays(window - 1L);

        Map<LocalDate, TokenUsageVO.DailyUsage> byDay = new LinkedHashMap<>();
        for (LocalDate cur = start; !cur.isAfter(today); cur = cur.plusDays(1)) {
            TokenUsageVO.DailyUsage day = new TokenUsageVO.DailyUsage();
            day.setDate(TimeUtil.format(cur));
            day.setPromptTokens(0L);
            day.setCompletionTokens(0L);
            day.setTotalTokens(0L);
            day.setQaCount(0L);
            byDay.put(cur, day);
        }

        List<QaMessage> rows = messageMapper.selectUsageRows(start.atStartOfDay());

        long promptTokens = 0L;
        long completionTokens = 0L;
        long realTokenCount = 0L;
        long estimatedTokenCount = 0L;
        long qaCount = 0L;
        Set<Long> sessions = new HashSet<>();
        for (QaMessage row : rows) {
            if (row == null || row.getCreateTime() == null) continue;
            TokenUsageVO.DailyUsage day = byDay.get(row.getCreateTime().toLocalDate());
            if (day == null) continue;
            if (row.getSessionId() != null) sessions.add(row.getSessionId());
            boolean user = MessageRoleEnum.USER.matches(row.getRole());
            if (!user && !MessageRoleEnum.ASSISTANT.matches(row.getRole())) continue;
            Long real = user ? row.getPromptTokens() : row.getCompletionTokens();
            boolean isReal = real != null && real >= 0;
            long tokens = isReal ? real : TokenEstimator.tokens(row.getContent());
            if (isReal) {
                realTokenCount += tokens;
            } else {
                estimatedTokenCount += tokens;
            }
            if (user) {
                day.setPromptTokens(day.getPromptTokens() + tokens);
                promptTokens += tokens;
            } else {
                day.setCompletionTokens(day.getCompletionTokens() + tokens);
                day.setQaCount(day.getQaCount() + 1);
                completionTokens += tokens;
                qaCount++;
            }
            day.setTotalTokens(day.getPromptTokens() + day.getCompletionTokens());
        }

        TokenUsageVO vo = new TokenUsageVO();
        vo.setDays(window);
        vo.setStartDate(TimeUtil.format(start));
        vo.setEndDate(TimeUtil.format(today));
        vo.setEstimated(estimatedTokenCount > 0);
        vo.setRule(estimatedTokenCount == 0 ? REAL_RULE : MIXED_RULE);
        vo.setRealTokenCount(realTokenCount);
        vo.setEstimatedTokenCount(estimatedTokenCount);
        vo.setPromptTokens(promptTokens);
        vo.setCompletionTokens(completionTokens);
        vo.setTotalTokens(promptTokens + completionTokens);
        vo.setQaCount(qaCount);
        vo.setSessionCount((long) sessions.size());
        vo.setDaily(new ArrayList<>(byDay.values()));
        return vo;
    }
}
