package com.medical.bo;

import lombok.Data;

/** GET /api/v1/knowledge/category/tree 查询参数。 */
@Data
public class CategoryTreeQueryBo {

    /** 分类类型筛选，可空 */
    private String categoryType;
}
