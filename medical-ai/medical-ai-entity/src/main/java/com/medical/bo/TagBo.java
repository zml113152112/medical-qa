package com.medical.bo;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

/** POST / PUT /api/v1/knowledge/tag */
@Data
public class TagBo {

    @NotBlank(message = "标签名称不能为空")
    private String tagName;

    @NotBlank(message = "标签编码不能为空")
    private String tagCode;
}
