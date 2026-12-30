package com.medical.vo;

import lombok.Data;

/**
 * 可追溯的参考资料（文档 7.4 要求：资料名称、发布机构、版本、页码或章节）。
 */
@Data
public class ReferenceVO {

    private String documentId;
    private String chunkId;
    private String title;
    private String chunkTitle;
    private String source;
    private String publisher;
    private String version;
    private String sourcePage;
    private String sourceUrl;
}
