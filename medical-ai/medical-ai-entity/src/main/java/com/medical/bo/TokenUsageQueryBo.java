package com.medical.bo;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.Data;

/** GET /api/v1/system/token/usage 查询参数。 */
@Data
public class TokenUsageQueryBo {

    /** 最近天数，1~90，默认 7 */
    @Min(value = 1, message = "days 不能小于 1")
    @Max(value = 90, message = "days 不能超过 90")
    private int days = 7;
}
