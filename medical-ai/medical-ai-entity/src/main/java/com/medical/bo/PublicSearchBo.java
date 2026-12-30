package com.medical.bo;

import jakarta.validation.constraints.Size;
import lombok.Data;

/** GET /api/v1/knowledge/public/search 查询参数（C 端知识搜索）。 */
@Data
public class PublicSearchBo {

    @Size(max = 100, message = "关键词不能超过 100 字符")
    private String keyword;
    /** 分类类型筛选，可空 */
    private String categoryType;
    private int pageNum = 1;
    private int pageSize = 20;
}
