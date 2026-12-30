package com.medical.bo;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

/** POST / PUT /api/v1/knowledge/category */
@Data
public class CategoryBo {

    private String parentId = "0";

    @NotBlank(message = "分类编码不能为空")
    private String categoryCode;

    @NotBlank(message = "分类名称不能为空")
    private String categoryName;

    /** DISEASE / DRUG / EXAMINATION / ARTICLE / OTHER */
    @NotBlank(message = "分类类型不能为空")
    private String categoryType;

    private Integer sortOrder = 0;
}
