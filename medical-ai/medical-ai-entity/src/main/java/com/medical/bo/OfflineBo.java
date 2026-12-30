package com.medical.bo;

import jakarta.validation.constraints.Size;
import lombok.Data;

/** POST /api/v1/knowledge/document/{id}/offline */
@Data
public class OfflineBo {

    @Size(max = 1024, message = "下线原因不能超过 1024 字符")
    private String reason;
}
