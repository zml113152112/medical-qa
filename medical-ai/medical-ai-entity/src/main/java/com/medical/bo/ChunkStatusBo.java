package com.medical.bo;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

/** PUT /api/v1/knowledge/chunk/{id}/status */
@Data
public class ChunkStatusBo {

    /** ENABLED / DISABLED */
    @NotBlank(message = "状态不能为空")
    private String status;
}
