package com.medical.service;

import com.medical.bo.TokenCountBo;
import com.medical.utils.TokenEstimator;
import com.medical.vo.TokenCountVO;
import com.medical.vo.TokenUsageVO;

/**
 * 管理端 Token 计算与消耗统计。
 *
 * <p>问答消息落库时优先保存大模型真实 usage（prompt_tokens / completion_tokens），
 * 历史或 mock 消息缺少用量时按 {@link TokenEstimator} 估算补齐。</p>
 */
public interface TokenUsageService {

    TokenCountVO count(TokenCountBo request);

    TokenUsageVO usage(int days);

}
