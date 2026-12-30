package com.medical.service;

import com.medical.bo.MiniLoginBo;
import com.medical.bo.MiniPhoneBindBo;
import com.medical.bo.MiniProfileUpdateBo;
import com.medical.vo.MiniLoginVO;
import com.medical.vo.MiniUserVO;
import org.springframework.web.multipart.MultipartFile;

/**
 * 小程序用户服务：微信登录、资料维护、头像上传、手机号绑定、退出登录。
 *
 * <p>登录流程：wx.login 的 code → 微信 jscode2session 换 openid（服务端调用，AppSecret 不下发）→
 * 按 openid 幂等创建/更新 mini_user → 签发 C 端令牌（Redis medical:mini:token:*）。
 * 未配置 WECHAT_APPID/WECHAT_APP_SECRET 时，可通过 dev-login-enabled 使用设备标识生成 dev_ 伪 openid
 * 便于 H5 预览与本地联调；正式环境配置凭据后自动走真实微信登录。</p>
 */
public interface MiniAuthService {

    MiniLoginVO login(MiniLoginBo request);

    MiniUserVO me(String authorization);

    MiniUserVO updateProfile(String authorization, MiniProfileUpdateBo request);

    MiniUserVO uploadAvatar(String authorization, MultipartFile file);

    MiniUserVO bindPhone(String authorization, MiniPhoneBindBo request);

    boolean logout(String authorization);

}
