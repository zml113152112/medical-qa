package com.medical.vo;

import lombok.Data;

/** GET /api/v1/knowledge/document/{id}/versions 元素 */
@Data
public class VersionVO {

    private String versionNo;
    private String title;
    private String fileHash;
    private Integer chunkCount;
    private String changeNote;
    private String createdBy;
    private String createTime;
    private boolean current;
}
