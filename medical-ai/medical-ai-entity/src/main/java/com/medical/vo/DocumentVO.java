package com.medical.vo;

import lombok.Data;

/** GET /api/v1/knowledge/document/page 的 records[] 元素（接口设计 2.3） */
@Data
public class DocumentVO {

    private String id;
    private String title;
    private String categoryId;
    private String categoryName;
    private String source;
    private String publisher;
    private String sourceUrl;
    private String version;
    private String publishDate;
    private String effectiveDate;
    private String expireDate;
    private String reviewStatus;
    private String status;
    private String parseStatus;
    private Integer chunkCount;
    private Long fileSize;
    private String fileType;
    private String fileName;
    private String createdBy;
    private String createTime;
    private String updateTime;
    private String reviewBy;
    private String reviewTime;
}
