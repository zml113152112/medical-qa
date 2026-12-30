package com.medical.config;

import lombok.Getter;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.ArrayList;
import java.util.List;

/**
 * 医疗安全规则配置（medical.security.*）。
 * 满足"不得仅依赖 Prompt 控制医疗安全"：输入检测与输出检测使用可配置关键词规则。
 */
@ConfigurationProperties(prefix = "medical.security")
@Getter
public class SecurityProperties {

    /** 紧急症状关键词，命中时提示立即寻求急救或医疗帮助 */
    private List<String> emergencyKeywords = new ArrayList<>();

    /** 高风险意图关键词，命中时拒绝提供个体化诊疗/处方类回答 */
    private List<String> restrictedKeywords = new ArrayList<>();

    public void setEmergencyKeywords(List<String> emergencyKeywords) {
        this.emergencyKeywords = emergencyKeywords == null ? new ArrayList<>() : emergencyKeywords;
    }

    public void setRestrictedKeywords(List<String> restrictedKeywords) {
        this.restrictedKeywords = restrictedKeywords == null ? new ArrayList<>() : restrictedKeywords;
    }
}
