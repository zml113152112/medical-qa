package com.medical.security;

import com.medical.config.SecurityProperties;
import com.medical.utils.SensitiveInfoMasker;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 医疗内容安全规则单元测试。
 */
class MedicalSafetyGuardTest {

    private MedicalSafetyGuard guard;

    @BeforeEach
    void setUp() {
        SecurityProperties properties = new SecurityProperties();
        properties.setRestrictedKeywords(List.of("给我开药", "开处方", "帮我诊断", "剂量调整"));
        properties.setEmergencyKeywords(List.of("胸痛", "呼吸困难", "意识不清"));
        guard = new MedicalSafetyGuard();
        guard.properties = properties;
    }

    @Test
    void shouldPassNormalPopularScienceQuestion() {
        SafetyCheckResult result = guard.checkInput("什么是高血压？");
        assertTrue(result.passed());
        assertEquals("PASS", result.action());
    }

    @Test
    void shouldBlockIndividualTreatmentQuestion() {
        SafetyCheckResult result = guard.checkInput("帮我诊断一下，给我开药");
        assertFalse(result.passed());
        assertEquals("BLOCK", result.action());
        assertFalse(result.matchedKeywords().isEmpty());
    }

    @Test
    void shouldAttachEmergencyNotice() {
        SafetyCheckResult result = guard.checkInput("突然胸痛怎么办");
        assertTrue(result.passed());
        assertTrue(result.isEmergency());
        assertNotNull(result.notice());
        assertTrue(result.notice().contains("120"));
    }

    @Test
    void shouldBlockUnsafeOutput() {
        SafetyCheckResult result = guard.checkOutput("我诊断你患有高血压，每日三次，每次服用一片");
        assertFalse(result.passed());
        assertFalse(result.matchedKeywords().isEmpty());
    }

    @Test
    void shouldPassSafeOutput() {
        assertTrue(guard.checkOutput("高血压是常见慢性疾病，具体请咨询医生。").passed());
    }

    @Test
    void shouldMaskSensitiveInfoBeforeSendingToModel() {
        String masked = guard.sanitize("我的手机号是13800138000，身份证号110101199001011234");
        assertFalse(SensitiveInfoMasker.containsSensitiveInfo(masked));
        assertTrue(masked.contains("****"));
    }
}
