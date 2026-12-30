package com.medical.bo;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 小程序用户资料修改（PUT /api/v1/mini/user/profile）。
 * 对应微信「头像昵称填写」能力：chooseAvatar + type=nickname 输入，用户主动提交后才保存。
 */
@Data
public class MiniProfileUpdateBo {

    @Size(max = 64, message = "昵称不能超过 64 字符")
    private String nickname;

    @Size(max = 512, message = "头像地址过长")
    private String avatarUrl;

    @Min(value = 0, message = "性别取值非法")
    @Max(value = 2, message = "性别取值非法")
    private Integer gender;

    @Size(max = 64, message = "省份不能超过 64 字符")
    private String province;

    @Size(max = 64, message = "城市不能超过 64 字符")
    private String city;
}
