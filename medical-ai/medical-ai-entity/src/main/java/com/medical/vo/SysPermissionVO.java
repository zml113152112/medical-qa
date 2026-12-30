package com.medical.vo;

import lombok.Data;

/** 管理端权限点视图 */
@Data
public class SysPermissionVO {

    private Long id;
    private String permCode;
    private String permName;
    private String module;
    private String permType;
    private String resource;
    private String httpMethod;
    private String description;
    private Integer sortOrder;
}
