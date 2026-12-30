package com.medical.bo;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

/** PUT /api/v1/knowledge/category/{id}/status */
@Data
public class CategoryStatusBo {

    /** ENABLED / DISABLED */
    @NotBlank(message = "状态不能为空")
    private String status;
}
