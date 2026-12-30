package com.medical.bo;

import lombok.Data;

/** GET /api/v1/knowledge/review/todo 查询参数（待审文档分页）。 */
@Data
public class ReviewTodoQueryBo {

    private int pageNum = 1;
    private int pageSize = 20;
    private String categoryId;
}
