package com.medical.service.impl;

import org.springframework.transaction.annotation.Transactional;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.medical.common.BusinessException;
import com.medical.common.ResultCode;
import com.medical.bo.MiniLoginBo;
import com.medical.bo.MiniPhoneBindBo;
import com.medical.bo.MiniProfileUpdateBo;
import com.medical.entity.MiniUser;
import com.medical.mapper.MiniUserMapper;
import com.medical.vo.MiniLoginVO;
import com.medical.vo.MiniUserVO;
import com.medical.wechat.WeChatApiClient;
import com.medical.wechat.WeChatApiException;
import com.medical.wechat.WeChatProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.multipart.MultipartFile;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.util.HexFormat;
import com.medical.service.MiniAuthService;
import com.medical.service.MiniAvatarStore;
import com.medical.service.MiniTokenService;
import com.medical.service.WeChatAccessTokenService;

import com.medical.common.enums.EnableStatusEnum;
import com.medical.utils.TimeUtil;
import jakarta.annotation.Resource;
/**
 * 小程序用户服务：微信登录、资料维护、头像上传、手机号绑定、退出登录。
 *
 * <p>登录流程：wx.login 的 code → 微信 jscode2session 换 openid（服务端调用，AppSecret 不下发）→
 * 按 openid 幂等创建/更新 mini_user → 签发 C 端令牌（Redis medical:mini:token:*）。
 * 未配置 WECHAT_APPID/WECHAT_APP_SECRET 时，可通过 dev-login-enabled 使用设备标识生成 dev_ 伪 openid
 * 便于 H5 预览与本地联调；正式环境配置凭据后自动走真实微信登录。</p>
 */
@Service
@Slf4j
public class MiniAuthServiceImpl implements MiniAuthService {


    @Resource
    public MiniUserMapper userMapper;
    @Resource
    public WeChatProperties properties;
    @Resource
    public WeChatApiClient weChatApiClient;
    @Resource
    public WeChatAccessTokenService accessTokenService;
    @Resource
    public MiniTokenService tokenService;
    @Resource
    public MiniAvatarStore avatarStore;

    /** 小程序登录（POST /api/v1/mini/auth/login） */
    @Transactional(rollbackFor = Exception.class)
    public MiniLoginVO login(MiniLoginBo request) {
        String platform = normalizePlatform(request.getPlatform());
        String openid;
        String unionid = null;

        if (properties.isConfigured()) {
            if ("h5".equals(platform)) {
                throw new BusinessException(ResultCode.WECHAT_AUTH_FAILED, "H5 预览环境不支持真实微信登录，请在小程序内使用");
            }
            try {
                WeChatApiClient.JsCodeSession session = weChatApiClient.jscode2session(request.getCode().trim());
                openid = session.openid();
                unionid = session.unionid();
            } catch (WeChatApiException e) {
                log.warn("小程序微信登录失败: {}", e.getMessage());
                throw new BusinessException(ResultCode.WECHAT_AUTH_FAILED);
            }
        } else {
            if (!properties.isDevLoginEnabled()) {
                throw new BusinessException(ResultCode.WECHAT_NOT_CONFIGURED);
            }
            String device = blankToNull(request.getDeviceId());
            String seed = device != null ? device : request.getCode().trim();
            openid = "dev_" + sha256Hex(platform + ":" + seed).substring(0, 28);
        }

        LocalDateTime now = LocalDateTime.now();
        MiniUser user = userMapper.selectOne(new LambdaQueryWrapper<MiniUser>()
                .eq(MiniUser::getOpenid, openid).last("LIMIT 1"));
        boolean newUser = user == null;
        if (newUser) {
            user = new MiniUser();
            user.setOpenid(openid);
            user.setUnionid(unionid);
            String nickname = blankToNull(request.getNickname());
            user.setNickname(nickname == null ? "微信用户" : nickname);
            user.setAvatarUrl(blankToNull(request.getAvatarUrl()));
            user.setGender(request.getGender() == null ? 0 : request.getGender());
            user.setPlatform(platform);
            user.setStatus(EnableStatusEnum.ENABLED.name());
            user.setLoginCount(1);
            user.setLastLoginTime(now);
            user.setCreateTime(now);
            user.setUpdateTime(now);
            userMapper.insert(user);
        } else {
            if (EnableStatusEnum.isDisabled(user.getStatus())) {
                throw new BusinessException(ResultCode.MINI_USER_DISABLED);
            }
            if (unionid != null && !unionid.isBlank()) {
                user.setUnionid(unionid);
            }
            String nickname = blankToNull(request.getNickname());
            if (nickname != null) {
                user.setNickname(nickname);
            }
            String avatarUrl = blankToNull(request.getAvatarUrl());
            if (avatarUrl != null) {
                user.setAvatarUrl(avatarUrl);
            }
            if (request.getGender() != null) {
                user.setGender(request.getGender());
            }
            user.setPlatform(platform);
            user.setLoginCount((user.getLoginCount() == null ? 0 : user.getLoginCount()) + 1);
            user.setLastLoginTime(now);
            user.setUpdateTime(now);
            userMapper.updateById(user);
        }

        MiniTokenService.IssuedToken issued = tokenService.issue(user.getId(), openid);
        MiniLoginVO vo = new MiniLoginVO();
        vo.setToken(issued.token());
        vo.setTokenType("Bearer");
        vo.setExpiresIn(issued.expiresInSeconds());
        vo.setNewUser(newUser);
        vo.setUser(toVO(user));
        return vo;
    }

    /** 当前登录用户（GET /api/v1/mini/user/me） */
    public MiniUserVO me(String authorization) {
        return toVO(requireUser(authorization));
    }

    /** 修改资料（PUT /api/v1/mini/user/profile） */
    @Transactional(rollbackFor = Exception.class)
    public MiniUserVO updateProfile(String authorization, MiniProfileUpdateBo request) {
        MiniUser user = requireUser(authorization);
        boolean changed = false;
        if (request.getNickname() != null) {
            String nickname = request.getNickname().trim();
            if (nickname.isEmpty()) {
                throw new BusinessException(ResultCode.PARAM_INVALID, "昵称不能为空");
            }
            user.setNickname(nickname);
            changed = true;
        }
        if (request.getAvatarUrl() != null) {
            String avatarUrl = request.getAvatarUrl().trim();
            if (!avatarUrl.isEmpty()) {
                user.setAvatarUrl(avatarUrl);
                changed = true;
            }
        }
        if (request.getGender() != null) {
            user.setGender(request.getGender());
            changed = true;
        }
        if (request.getProvince() != null) {
            user.setProvince(blankToNull(request.getProvince()));
            changed = true;
        }
        if (request.getCity() != null) {
            user.setCity(blankToNull(request.getCity()));
            changed = true;
        }
        if (!changed) {
            throw new BusinessException(ResultCode.PARAM_INVALID, "没有需要修改的资料");
        }
        user.setUpdateTime(LocalDateTime.now());
        userMapper.updateById(user);
        return toVO(user);
    }

    /** 上传并更新头像（POST /api/v1/mini/user/avatar） */
    @Transactional(rollbackFor = Exception.class)
    public MiniUserVO uploadAvatar(String authorization, MultipartFile file) {
        MiniUser user = requireUser(authorization);
        MiniAvatarStore.StoredAvatar stored = avatarStore.store(user.getId(), file);
        cleanupAvatarOnRollback(stored.filename());
        user.setAvatarUrl(stored.url());
        user.setUpdateTime(LocalDateTime.now());
        userMapper.updateById(user);
        return toVO(user);
    }

    /** 头像文件先落盘后写 DB：事务回滚时清理文件，避免孤儿头像（CR-024）。 */
    private void cleanupAvatarOnRollback(String filename) {
        if (filename == null || !TransactionSynchronizationManager.isSynchronizationActive()) {
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                if (status == TransactionSynchronization.STATUS_ROLLED_BACK) {
                    avatarStore.delete(filename);
                }
            }
        });
    }

    /** 绑定手机号（POST /api/v1/mini/user/phone）：用微信回调 code + access_token 换取手机号 */
    @Transactional(rollbackFor = Exception.class)
    public MiniUserVO bindPhone(String authorization, MiniPhoneBindBo request) {
        MiniUser user = requireUser(authorization);
        if (!properties.isConfigured()) {
            throw new BusinessException(ResultCode.MINI_PHONE_NOT_ALLOWED,
                    "当前环境未配置微信小程序凭据，仅微信小程序内可授权手机号");
        }
        String phone = accessTokenService.resolvePhoneNumber(request.getCode().trim());
        try {
            user.setPhone(phone);
            user.setUpdateTime(LocalDateTime.now());
            userMapper.updateById(user);
        } catch (DuplicateKeyException e) {
            throw new BusinessException(ResultCode.PARAM_INVALID, "该手机号已绑定其他账号");
        }
        return toVO(user);
    }

    /** 退出登录（POST /api/v1/mini/auth/logout） */
    public boolean logout(String authorization) {
        String token = bearerToken(authorization);
        if (token != null) {
            tokenService.revoke(token);
        }
        return true;
    }

    /** 解析并校验 C 端令牌；无效/停用抛 401 / 6005 */
    MiniUser requireUser(String authorization) {
        String token = bearerToken(authorization);
        MiniTokenService.TokenPayload payload = tokenService.resolve(token);
        if (payload == null) {
            throw new BusinessException(ResultCode.UNAUTHORIZED);
        }
        MiniUser user = userMapper.selectById(payload.userId());
        if (user == null) {
            tokenService.revoke(token);
            throw new BusinessException(ResultCode.UNAUTHORIZED);
        }
        if (EnableStatusEnum.isDisabled(user.getStatus())) {
            tokenService.revoke(token);
            throw new BusinessException(ResultCode.MINI_USER_DISABLED);
        }
        return user;
    }

    MiniUserVO toVO(MiniUser user) {
        MiniUserVO vo = new MiniUserVO();
        vo.setId(user.getId() == null ? null : String.valueOf(user.getId()));
        vo.setOpenid(user.getOpenid());
        vo.setUnionid(user.getUnionid());
        vo.setNickname(user.getNickname());
        vo.setAvatarUrl(user.getAvatarUrl());
        vo.setGender(user.getGender());
        vo.setProvince(user.getProvince());
        vo.setCity(user.getCity());
        vo.setPhone(user.getPhone());
        vo.setPlatform(user.getPlatform());
        vo.setStatus(user.getStatus());
        vo.setLoginCount(user.getLoginCount());
        vo.setLastLoginTime(TimeUtil.format(user.getLastLoginTime()));
        vo.setCreateTime(TimeUtil.format(user.getCreateTime()));
        vo.setUpdateTime(TimeUtil.format(user.getUpdateTime()));
        return vo;
    }

    private String normalizePlatform(String platform) {
        String value = platform == null ? "" : platform.trim().toLowerCase();
        if (value.isEmpty() || "mp-weixin".equals(value) || "weixin".equals(value) || "mini".equals(value)) {
            return "mp-weixin";
        }
        if ("h5".equals(value) || "web".equals(value)) {
            return "h5";
        }
        throw new BusinessException(ResultCode.PARAM_INVALID, "不支持的小程序平台类型");
    }

    private String bearerToken(String authorization) {
        if (authorization == null) {
            return null;
        }
        String header = authorization.trim();
        if (header.length() > 7 && header.regionMatches(true, 0, "Bearer ", 0, 7)) {
            return header.substring(7).trim();
        }
        return null;
    }

    private String blankToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private String sha256Hex(String text) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }
}
