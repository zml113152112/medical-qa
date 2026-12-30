package com.medical.vo;

import java.util.Map;
import lombok.Data;

/** GET /api/v1/knowledge/document/{id}/chunks 的 records[] 元素 */
@Data
public class ChunkVO {

    private String id;
    private Integer chunkIndex;
    private String title;
    private String content;
    private String contentPreview;
    private Integer tokenCount;
    private Integer overlapTokenCount;
    private String sectionPath;
    private Map<String, Object> contextMeta;
    private String sourcePage;
    private String status;
    private String contentHash;
    private String embeddingStatus;
    private String createTime;
}
