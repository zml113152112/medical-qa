package com.medical.vo;

import lombok.Data;

/** POST /api/v1/knowledge/document/{id}/publish 响应 */
@Data
public class PublishResultVO {

    private String documentId;
    private String status;
    private String publishTime;
    private int eligibleChunkCount;
}
