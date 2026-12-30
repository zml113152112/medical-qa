package com.medical.vo;

import lombok.Data;

/**
 * 系统信息响应（GET /api/v1/system/info）。
 */
@Data
public class SystemInfoVO {

    private String name;
    private String version;
    private String stage;
    private String description;
    private String provider;
    private String javaVersion;
    private String apiPrefix;
}
