package com.medical.bo;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 用户反馈提交请求（第四阶段）。
 */
@Data
public class QaFeedbackBo {

    /** 对应 AI 回答消息 ID（ChatResponse.messageId，雪花 ID） */
    @NotNull(message = "消息 ID 不能为空")
    private Long messageId;

    /** 1 满意 / 0 不满意；扩展支持 1~5 分 */
    @NotNull(message = "评分不能为空")
    @Min(value = 0, message = "评分不能小于 0")
    @Max(value = 5, message = "评分不能大于 5")
    private Integer rating;

    @Size(max = 1024, message = "反馈内容不能超过 1024 字符")
    private String comment;
}
