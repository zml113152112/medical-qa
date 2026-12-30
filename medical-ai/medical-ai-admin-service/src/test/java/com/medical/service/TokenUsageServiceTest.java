package com.medical.service;

import com.medical.service.impl.TokenUsageServiceImpl;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.medical.bo.TokenCountBo;
import com.medical.entity.QaMessage;
import com.medical.mapper.QaMessageMapper;
import com.medical.vo.TokenCountVO;
import com.medical.vo.TokenUsageVO;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

/** 管理端 Token 统计服务单测：计算器明细 + 按日消耗聚合。 */
class TokenUsageServiceTest {

    @Test
    void countReturnsEstimatorBreakdown() {
        TokenUsageServiceImpl service = service(Mockito.mock(QaMessageMapper.class));
        TokenCountBo request = new TokenCountBo();
        request.setText("痛风 ABCDEFGH");
        request.setModel("deepseek-chat");

        TokenCountVO vo = service.count(request);

        assertEquals(11, vo.getTextLength());
        assertEquals(11, vo.getCharacters());
        assertEquals(2, vo.getCjkCharacters());
        assertEquals(8, vo.getOtherCharacters());
        assertEquals(4, vo.getEstimatedTokens());
        assertEquals("deepseek-chat", vo.getModel());
        assertTrue(vo.getRule().contains("token"));
    }

    @Test
    void usageAggregatesByDayAndFillsZeroDays() {
        QaMessageMapper mapper = Mockito.mock(QaMessageMapper.class);
        LocalDate today = LocalDate.now();
        LocalDate yesterday = today.minusDays(1);
        // 昨天：USER "高血压" 3 个中文=3 tokens，ASSISTANT 12 个英文=3 tokens；今天：USER 2 中文=2，ASSISTANT 3 中文=3
        when(mapper.selectUsageRows(any(LocalDateTime.class))).thenReturn(List.of(
                msg(11L, "USER", "高血压", yesterday.atTime(10, 0)),
                msg(11L, "ASSISTANT", "ABCDEFGHIJKL", yesterday.atTime(10, 1)),
                msg(12L, "USER", "痛风", today.atTime(9, 0)),
                msg(12L, "ASSISTANT", "多喝水", today.atTime(9, 1))
        ));

        TokenUsageVO vo = service(mapper).usage(3);

        assertEquals(3, vo.getDays());
        assertEquals(yesterday.minusDays(1).toString(), vo.getStartDate());
        assertEquals(today.toString(), vo.getEndDate());
        assertEquals(3, vo.getDaily().size());
        assertEquals(5L, vo.getPromptTokens());
        assertEquals(6L, vo.getCompletionTokens());
        assertEquals(11L, vo.getTotalTokens());
        assertEquals(2L, vo.getQaCount());
        assertEquals(2L, vo.getSessionCount());
        assertTrue(vo.getEstimated());

        TokenUsageVO.DailyUsage first = vo.getDaily().get(0);
        assertEquals(yesterday.minusDays(1).toString(), first.getDate());
        assertEquals(0L, first.getTotalTokens());
        TokenUsageVO.DailyUsage second = vo.getDaily().get(1);
        assertEquals(3L, second.getPromptTokens());
        assertEquals(3L, second.getCompletionTokens());
        assertEquals(6L, second.getTotalTokens());
        assertEquals(1L, second.getQaCount());
    }

    @Test
    void usageClampsDaysToValidRange() {
        QaMessageMapper mapper = Mockito.mock(QaMessageMapper.class);
        when(mapper.selectUsageRows(any(LocalDateTime.class))).thenReturn(List.of());
        TokenUsageServiceImpl service = service(mapper);

        assertEquals(90, service.usage(999).getDays());
        assertEquals(1, service.usage(0).getDays());
        assertEquals(0L, service.usage(7).getTotalTokens());
    }

    @Test
    void usagePrefersRealModelUsageAndFallsBackToEstimate() {
        QaMessageMapper mapper = Mockito.mock(QaMessageMapper.class);
        LocalDateTime now = LocalDateTime.now();
        QaMessage realUser = msg(21L, "USER", "高血压怎么吃", now.minusMinutes(2));
        realUser.setPromptTokens(180L);
        realUser.setModel("deepseek-chat");
        QaMessage realAssistant = msg(21L, "ASSISTANT", "低盐饮食", now.minusMinutes(1));
        realAssistant.setCompletionTokens(88L);
        realAssistant.setTotalTokens(268L);
        realAssistant.setModel("deepseek-chat");
        when(mapper.selectUsageRows(any(LocalDateTime.class))).thenReturn(List.of(
                realUser, realAssistant,
                msg(22L, "USER", "痛风", now),
                msg(22L, "ASSISTANT", "多喝水", now.plusSeconds(1))
        ));

        TokenUsageVO vo = service(mapper).usage(1);

        assertEquals(180L + 2L, vo.getPromptTokens());
        assertEquals(88L + 3L, vo.getCompletionTokens());
        assertEquals(268L + 5L, vo.getTotalTokens());
        assertEquals(268L, vo.getRealTokenCount());
        assertEquals(5L, vo.getEstimatedTokenCount());
        assertTrue(vo.getEstimated());
        assertFalse(vo.getRule().contains("按消息正文估算 Token"));
    }

    @Test
    void usageMarksEstimatedFalseWhenAllRowsHaveRealUsage() {
        QaMessageMapper mapper = Mockito.mock(QaMessageMapper.class);
        LocalDateTime now = LocalDateTime.now();
        QaMessage user = msg(31L, "USER", "高血压", now);
        user.setPromptTokens(100L);
        QaMessage assistant = msg(31L, "ASSISTANT", "低盐", now.plusSeconds(1));
        assistant.setCompletionTokens(50L);
        when(mapper.selectUsageRows(any(LocalDateTime.class))).thenReturn(List.of(user, assistant));

        TokenUsageVO vo = service(mapper).usage(1);

        assertEquals(150L, vo.getTotalTokens());
        assertEquals(150L, vo.getRealTokenCount());
        assertEquals(0L, vo.getEstimatedTokenCount());
        assertFalse(vo.getEstimated());
    }


    private static TokenUsageServiceImpl service(QaMessageMapper mapper) {
        TokenUsageServiceImpl service = new TokenUsageServiceImpl();
        service.messageMapper = mapper;
        return service;
    }

    private static QaMessage msg(Long sessionId, String role, String content, LocalDateTime time) {
        QaMessage m = new QaMessage();
        m.setSessionId(sessionId);
        m.setRole(role);
        m.setContent(content);
        m.setCreateTime(time);
        return m;
    }
}
