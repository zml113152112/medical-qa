package com.medical.vo;

import lombok.Data;

/** POST /api/v1/knowledge/document/upload 响应 */
@Data
public class UploadResultVO {

    private String documentId;
    private String fileId;
    private String parseTaskId;
    private String version;
    private String parseStatus;
    private String reviewStatus;
    private String status;
    private String fileHash;
}
