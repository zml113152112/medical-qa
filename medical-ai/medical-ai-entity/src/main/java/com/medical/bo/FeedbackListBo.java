package com.medical.bo;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.Data;

/** GET /api/v1/ai/feedback/list 查询参数（管理端近期反馈）。 */
@Data
public class FeedbackListBo {

    /** 返回条数，1~100，默认 50 */
    @Min(value = 1, message = "limit 不能小于 1")
    @Max(value = 100, message = "limit 不能超过 100")
    private int limit = 50;
}
