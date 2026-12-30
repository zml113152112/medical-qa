package com.medical.ai;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * 第一阶段 Mock 大模型实现：不调用任何真实模型 API，不使用任何 API Key。
 *
 * <p>通过 {@code medical.ai.provider=mock} 启用（默认启用）。</p>
 */
@Component
@ConditionalOnProperty(prefix = "medical.ai", name = "provider", havingValue = "mock", matchIfMissing = true)
public class MockModelProvider implements ModelProvider {

    private static final int MAX_QUESTION_DISPLAY_LENGTH = 80;

    @Override
    public String chat(String question) {
        String topic = question == null ? "" : question.trim();
        if (topic.length() > MAX_QUESTION_DISPLAY_LENGTH) {
            topic = topic.substring(0, MAX_QUESTION_DISPLAY_LENGTH) + "…";
        }
        return "关于「" + topic + "」，以下为基于已审核医学知识资料整理的健康科普说明（第一阶段 Mock 生成，未调用真实大模型）：\n"
                + "1. 基本概念：该主题属于常见健康科普范畴，具体定义请以权威医学资料与医生说明为准。\n"
                + "2. 常见常识：保持规律作息、均衡饮食、适度运动，并按需进行正规体检。\n"
                + "3. 就医提示：如出现持续或加重的不适，请及时到正规医疗机构就诊。\n"
                + "4. 资料说明：正式版本将返回可追溯的参考资料（资料名称、发布机构、版本及页码或章节）。";
    }

    @Override
    public String getProviderName() {
        return "mock";
    }
}
