package com.medical.bo;

import lombok.Data;

/** GET /api/v1/knowledge/document/page 与 /knowledge/review/todo 查询参数 */
@Data
public class DocumentQueryBo {

    private int pageNum = 1;
    private int pageSize = 20;
    private String title;
    private String categoryId;
    private String categoryType;
    private String reviewStatus;
    private String status;
    private String parseStatus;
    private String tagId;
    private String source;
    private String publisher;
    private boolean expireSoon;
    private String createTimeStart;
    private String createTimeEnd;
    private String sortField = "create_time";
    private String sortOrder = "desc";
}
