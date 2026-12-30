package com.medical.rag;

import com.medical.ai.ChatTurn;
import com.medical.ai.KnowledgeCandidate;
import com.medical.config.QaProperties;
import org.springframework.stereotype.Component;

import java.util.List;

import com.medical.common.enums.MessageRoleEnum;
import jakarta.annotation.Resource;
/**
 * Prompt 管理模板（第四阶段支持系统规则配置化与连续对话历史注入）。
 *
 * <p>安全约束同时写入 Prompt，但系统不单独依赖 Prompt 保证医疗安全，
 * 另有 {@link com.medical.security.MedicalSafetyGuard} 做输入/输出检测。</p>
 */
@Component
public class PromptTemplate {

    @Resource
    public QaProperties qaProperties = new QaProperties();

    /** 构建带检索上下文的 Prompt（无历史对话，兼容第一阶段调用） */
    public String build(String question, List<KnowledgeCandidate> context, String disclaimer) {
        return build(question, context, disclaimer, List.of());
    }

    /** 构建带检索上下文与连续对话历史的 Prompt */
    public String build(String question, List<KnowledgeCandidate> context,
                        String disclaimer, List<ChatTurn> history) {
        StringBuilder sb = new StringBuilder();
        String systemRule = qaProperties.getSystemPrompt();
        sb.append(systemRule == null || systemRule.isBlank()
                ? QaProperties.DEFAULT_SYSTEM_PROMPT : systemRule).append("\n");

        if (history != null && !history.isEmpty()) {
            sb.append("\n【历史对话】（仅供理解上下文与指代关系，不得据此超出已审核资料范围作答）\n");
            for (ChatTurn turn : history) {
                sb.append(MessageRoleEnum.USER.matches(turn.role()) ? "用户：" : "助手：")
                        .append(turn.content()).append("\n");
            }
        }
        sb.append("\n【已审核参考资料】\n");
        if (context == null || context.isEmpty()) {
            sb.append("（无可用参考资料，请明确说明资料不足）\n");
        } else {
            for (int i = 0; i < context.size(); i++) {
                KnowledgeCandidate c = context.get(i);
                sb.append("[").append(i + 1).append("] ")
                        .append(c.title()).append("｜资料：").append(nullToEmpty(c.source()))
                        .append("｜发布机构：").append(nullToEmpty(c.publisher()))
                        .append("｜版本：").append(nullToEmpty(c.version()))
                        .append("｜页码/章节：").append(nullToEmpty(c.sourcePage())).append("\n")
                        .append("内容：").append(nullToEmpty(c.content())).append("\n");
            }
        }
        sb.append("\n【用户问题】\n").append(question).append("\n");
        sb.append("\n【回答要求】\n请基于上述参考资料生成科普回答，并在结尾附加声明：").append(disclaimer);
        return sb.toString();
    }

    private String nullToEmpty(String value) {
        return value == null ? "" : value;
    }
}
