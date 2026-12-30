package com.medical.bo;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 小程序登录请求（POST /api/v1/mini/auth/login）。
 * 微信小程序：code 为 wx.login 返回的临时登录凭证；
 * H5 演示环境（后端未配置微信 AppID 且开启开发登录）：code 为本地设备标识。
 */
@Data
public class MiniLoginBo {

    @NotBlank(message = "登录凭证 code 不能为空")
    @Size(max = 512, message = "登录凭证过长")
    private String code;

    /** mp-weixin / h5；为空时按 mp-weixin 处理 */
    @Size(max = 16, message = "平台标识过长")
    private String platform;

    /**
     * 可选：客户端本地生成的稳定设备标识（UUID）。
     * 仅在后端未配置微信 AppID/Secret、走开发登录时用于生成稳定的伪 openid；
     * 正式微信登录始终使用 code 换取的 openid，不依赖该字段。
     */
    @Size(max = 128, message = "设备标识过长")
    private String deviceId;

    /** 可选：登录时一并上报的昵称（用户主动填写才传） */
    @Size(max = 64, message = "昵称不能超过 64 字符")
    private String nickname;

    /** 可选：登录时一并上报的头像地址 */
    @Size(max = 512, message = "头像地址过长")
    private String avatarUrl;

    /** 可选：0 未知 / 1 男 / 2 女 */
    @Min(value = 0, message = "性别取值非法")
    @Max(value = 2, message = "性别取值非法")
    private Integer gender;
}
