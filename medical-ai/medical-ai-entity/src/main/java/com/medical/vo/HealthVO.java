package com.medical.vo;

import java.util.Map;
import lombok.Data;

/**
 * 健康检查响应（GET /api/v1/system/health）。
 */
@Data
public class HealthVO {

    /** 应用自身状态，验收标准要求返回 UP */
    private String status;
    private String application;
    private String version;
    private String stage;
    private String provider;
    /** 依赖组件探测明细：application / database / redis / modelProvider */
    private Map<String, String> components;
    private long timestamp;
}
