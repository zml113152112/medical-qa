package com.medical.vo;

import lombok.Data;

/** GET /api/v1/knowledge/parse/task/{id} 响应与任务列表元素 */
@Data
public class ParseTaskVO {

    private String id;
    private String documentId;
    private String fileId;
    private String status;
    private String stage;
    private Integer progress;
    private Integer retryCount;
    private Integer maxRetry;
    private Integer chunkCount;
    private Integer tokenTotal;
    private String errorMessage;
    private String startTime;
    private String finishTime;
    private String createTime;
}
