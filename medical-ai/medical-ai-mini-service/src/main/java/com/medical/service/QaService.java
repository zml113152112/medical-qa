package com.medical.service;

import com.medical.bo.ChatBo;
import com.medical.vo.ChatResponse;
import com.medical.vo.HistoryVO;
import com.medical.vo.SessionVO;

/**
 * AI 问答业务接口。
 */
public interface QaService {

    /** 提交问题并返回 Mock 科普回答 */
    ChatResponse chat(ChatBo request);

    /** 查询历史会话 */
    HistoryVO history(int limit);

    /** 查询单个会话详情 */
    SessionVO getSession(String sessionId);

    /** 删除会话 */
    boolean deleteSession(String sessionId);
}
