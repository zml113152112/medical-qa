package com.medical.bo;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 小程序手机号绑定（POST /api/v1/mini/user/phone）。
 * code 来自微信 button open-type="getPhoneNumber" 的回调，后端用定时刷新的 access_token 换取手机号。
 */
@Data
public class MiniPhoneBindBo {

    @NotBlank(message = "手机号授权 code 不能为空")
    @Size(max = 512, message = "授权 code 过长")
    private String code;
}
