package com.medical.bo;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/** POST /api/v1/system/token/count（管理端 Token 计算器）。 */
@Data
public class TokenCountBo {

    @NotBlank(message = "文本不能为空")
    @Size(max = 100000, message = "文本不能超过 100000 字符")
    private String text;

    /** 可选：目标模型名称，仅原样回显（估算规则与模型无关） */
    @Size(max = 128, message = "模型名称不能超过 128 字符")
    private String model;
}
