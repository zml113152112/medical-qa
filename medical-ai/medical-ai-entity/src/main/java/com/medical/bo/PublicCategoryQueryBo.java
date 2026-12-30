package com.medical.bo;

import lombok.Data;

/** GET /api/v1/knowledge/public/categories 查询参数（C 端分类树）。 */
@Data
public class PublicCategoryQueryBo {

    /** 分类类型筛选，可空 */
    private String categoryType;
}
