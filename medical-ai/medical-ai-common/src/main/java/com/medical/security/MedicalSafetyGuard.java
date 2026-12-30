package com.medical.security;

import com.medical.config.SecurityProperties;
import com.medical.utils.KeywordMatcher;
import com.medical.utils.SensitiveInfoMasker;
import org.springframework.stereotype.Component;

import java.util.List;

import jakarta.annotation.Resource;
/**
 * 医疗内容安全审核（需求文档第九章）。
 *
 * <p>不依赖 Prompt 单独保证安全，提供输入检测、输出检测、紧急症状提示与异常拒答机制。</p>
 */
@Component
public class MedicalSafetyGuard {

    /** 输出侧禁止出现的高风险表述（伪装医生意见 / 处方 / 剂量指导 / 诊断结论） */
    private static final List<String> OUTPUT_FORBIDDEN_PATTERNS = List.of(
            "我诊断", "确诊为", "我给你开", "开处方", "处方：",
            "每日三次", "每次服用", "加大剂量", "自行停药", "替代医生"
    );

    private static final String EMERGENCY_NOTICE =
            "⚠️ 您描述的情况可能涉及急症或紧急情况，请立即拨打 120 或前往就近急诊就医，不要依赖科普信息自行处理。";

    private static final String BLOCK_MESSAGE =
            "该问题涉及疾病诊断、处方用药或个体化治疗方案，超出健康知识科普范围。";

    private static final String INSUFFICIENT_ANSWER =
            "现有已审核资料不足以对该问题给出可靠的科普回答。建议查阅权威医学资料或咨询正规医疗机构的专业人员。";

    @Resource
    public SecurityProperties properties;

    /**
     * 输入检测：高风险意图拒答、紧急症状提示。
     */
    public SafetyCheckResult checkInput(String question) {
        String normalized = sanitize(question);
        List<String> restricted = KeywordMatcher.match(normalized, properties.getRestrictedKeywords());
        if (!restricted.isEmpty()) {
            return SafetyCheckResult.block(BLOCK_MESSAGE, restricted);
        }
        List<String> emergency = KeywordMatcher.match(normalized, properties.getEmergencyKeywords());
        if (!emergency.isEmpty()) {
            return SafetyCheckResult.emergency(EMERGENCY_NOTICE, emergency);
        }
        return SafetyCheckResult.pass();
    }

    /**
     * 输出检测：拦截伪装医生意见、处方与剂量指导类表述。
     */
    public SafetyCheckResult checkOutput(String answer) {
        List<String> matched = KeywordMatcher.match(answer, OUTPUT_FORBIDDEN_PATTERNS);
        if (!matched.isEmpty()) {
            return SafetyCheckResult.block("回答命中输出安全规则，已触发异常拒答。", matched);
        }
        return SafetyCheckResult.pass();
    }

    /**
     * 脱敏：不允许向外部模型发送未脱敏的患者敏感信息。
     */
    public String sanitize(String question) {
        return SensitiveInfoMasker.mask(question);
    }

    /** 知识不足时的标准拒答文本 */
    public String insufficientAnswer() {
        return INSUFFICIENT_ANSWER;
    }
}
