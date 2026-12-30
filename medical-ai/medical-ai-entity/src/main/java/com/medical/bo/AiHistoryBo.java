package com.medical.bo;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.Data;

/** GET /api/v1/ai/history 查询参数。 */
@Data
public class AiHistoryBo {

    /** 返回会话条数，1~100，默认 20 */
    @Min(value = 1, message = "limit 不能小于 1")
    @Max(value = 100, message = "limit 不能超过 100")
    private int limit = 20;
}
