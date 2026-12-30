package com.medical.bo;

import jakarta.validation.constraints.NotNull;
import lombok.Data;

/** GET /api/v1/ai/feedback 查询参数（按消息查询反馈）。 */
@Data
public class QaFeedbackMessageBo {

    @NotNull(message = "消息 ID 不能为空")
    private Long messageId;
}
