package com.medical.vo;

import lombok.Data;

/** GET /api/v1/knowledge/public/search 命中切片摘要 */
@Data
public class PublicSearchVO {

    private String id;
    private String documentId;
    private String documentTitle;
    private String chunkTitle;
    private String contentPreview;
    private String sectionPath;
    private String sourcePage;
    private String publisher;
    private String version;
    private String sourceUrl;
    private String categoryId;
    private String disclaimer;
}
