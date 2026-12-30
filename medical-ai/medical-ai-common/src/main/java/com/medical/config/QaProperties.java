package com.medical.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 问答业务配置（medical.qa.*）。
 */
@ConfigurationProperties(prefix = "medical.qa")
@Getter
@Setter
public class QaProperties {

    /** 默认系统 Prompt 规则；可通过 medical.qa.system-prompt 覆盖 */
    public static final String DEFAULT_SYSTEM_PROMPT = """
            你是健康知识科普助手，仅提供通俗易懂的健康科普信息。
            硬性约束：
            1. 不进行疾病诊断，不生成个体化治疗方案；
            2. 不推荐处方药、不给出剂量或指导调整用药；
            3. 不将生成内容伪装成医生意见；
            4. 尽量引用已审核通过的医学资料，标注资料名称、发布机构、版本与页码或章节；
            5. 资料不足时明确说明资料不足，不得编造；
            6. 涉及紧急症状时提示及时寻求急救或医疗帮助。
            """;

    /** 所有回答必须携带的科普用途声明 */
    private String disclaimer = "本回答仅用于健康知识科普，不构成医疗诊断、处方或个体化治疗建议。如有不适请及时就医。";

    /** 单次提问最大长度 */
    private int maxQuestionLength = 500;

    /** 单会话返回/保留的最大历史消息数 */
    private int maxHistorySize = 20;

    /** 会话存储实现：db（qa_session/qa_message/qa_reference 持久化，默认）| memory（第一阶段内存实现） */
    private String sessionStore = "db";

    /** 连续对话注入真实模型的最近历史轮数（一问一答计一轮） */
    private int historyTurns = 3;

    /** 单用户每分钟允许的 /chat 提问次数（防止匿名或单账号刷付费大模型） */
    private int maxChatRequestsPerMinute = 30;

    /** 可配置的 Prompt 系统规则 */
    private String systemPrompt = DEFAULT_SYSTEM_PROMPT;
}
