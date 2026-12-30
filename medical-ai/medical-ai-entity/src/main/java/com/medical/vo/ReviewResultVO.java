package com.medical.vo;

import lombok.Data;

/** POST /api/v1/knowledge/document/{id}/review 响应 */
@Data
public class ReviewResultVO {

    private String documentId;
    private String versionNo;
    private String result;
    private String reviewBy;
    private String reviewTime;
}
