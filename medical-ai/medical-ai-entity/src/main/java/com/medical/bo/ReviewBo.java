package com.medical.bo;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/** POST /api/v1/knowledge/document/{id}/review */
@Data
public class ReviewBo {

    /** APPROVED / REJECTED */
    @NotBlank(message = "审核结论不能为空")
    private String result;

    @Size(max = 1024, message = "审核意见不能超过 1024 字符")
    private String opinion;

    private String versionNo;
}
