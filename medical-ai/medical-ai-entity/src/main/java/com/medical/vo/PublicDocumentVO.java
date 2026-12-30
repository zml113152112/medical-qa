package com.medical.vo;

import java.util.List;
import lombok.Data;

/** GET /api/v1/knowledge/public/document/{id} 响应（仅已发布、审核通过、有效期内） */
@Data
public class PublicDocumentVO {

    private String id;
    private String title;
    private String categoryId;
    private String source;
    private String publisher;
    private String sourceUrl;
    private String version;
    private String publishDate;
    private String effectiveDate;
    private String expireDate;
    private String disclaimer;
    private List<PublicChunk> chunks;

    @Data
    public static class PublicChunk {
        private String id;
        private Integer chunkIndex;
        private String title;
        private String content;
        private String sectionPath;
        private String sourcePage;
        private Integer tokenCount;

    }
}
