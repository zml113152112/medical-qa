package com.medical.vo;

import lombok.Data;

/** GET /api/v1/knowledge/document/{id}/reviews 元素 */
@Data
public class ReviewRecordVO {

    private String versionNo;
    private String result;
    private String opinion;
    private String reviewer;
    private String reviewTime;
}
