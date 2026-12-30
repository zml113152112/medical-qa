package com.medical.bo;

import lombok.Data;

/** GET /api/v1/knowledge/parse/tasks 查询参数。 */
@Data
public class ParseTaskQueryBo {

    private String documentId;
    private String status;
    private int pageNum = 1;
    private int pageSize = 20;
}
