package com.medical.controller;

import com.medical.bo.MiniLoginBo;
import com.medical.bo.MiniPhoneBindBo;
import com.medical.bo.MiniProfileUpdateBo;
import com.medical.common.ApiResponse;
import com.medical.service.MiniAuthService;
import com.medical.service.MiniAvatarStore;
import com.medical.service.WeChatAccessTokenService;
import com.medical.wechat.WeChatProperties;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.multipart.MultipartFile;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 小程序用户接口（C 端）：微信登录、当前用户、资料修改、头像上传、手机号绑定、退出登录。
 *
 * <p>登录接口免令牌；其余接口需请求头 {@code Authorization: Bearer <C端token>}
 * （令牌由 /api/v1/mini/auth/login 签发，存 Redis medical:mini:token:*，与后台令牌隔离）。
 * 网关对 /api/v1/mini/** 只做转发与限流，C 端令牌由本服务自行校验。</p>
 *
 * <p>接口返回统一为 {@link ApiResponse}；头像读取接口返回图片二进制流，不套用 JSON 包装。</p>
 */
@Tag(name = "小程序用户接口", description = "微信登录、用户资料、头像、手机号绑定")
@Validated
@Controller
@ResponseBody
@RequestMapping("/api/v1/mini")
public class MiniAuthController {

    private static final String HEADER_AUTH = "Authorization";

    @jakarta.annotation.Resource
    public MiniAuthService miniAuthService;
    @jakarta.annotation.Resource
    public MiniAvatarStore avatarStore;
    @jakarta.annotation.Resource
    public WeChatProperties weChatProperties;
    @jakarta.annotation.Resource
    public WeChatAccessTokenService accessTokenService;

    @Operation(summary = "小程序登录", description = "wx.login code → openid → 幂等创建/更新用户 → 返回 C 端令牌")
    @PostMapping("/auth/login")
    public ApiResponse login(@Valid @RequestBody MiniLoginBo bo) {
        return ApiResponse.ok(miniAuthService.login(bo));
    }

    @Operation(summary = "小程序登录配置探测", description = "返回微信用户系统是否已配置、是否允许开发登录、access_token 是否已缓存（不返回任何凭据）")
    @GetMapping("/auth/config")
    public ApiResponse config() {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("wechatConfigured", weChatProperties.isConfigured());
        data.put("devLoginEnabled", weChatProperties.isDevLoginEnabled());
        data.put("accessTokenCached", accessTokenService.hasCachedToken());
        data.put("userTokenTtlSeconds", weChatProperties.getUserTokenTtlSeconds());
        return ApiResponse.ok(data);
    }

    @Operation(summary = "退出登录", description = "吊销当前 C 端令牌")
    @PostMapping("/auth/logout")
    public ApiResponse logout(@RequestHeader(value = HEADER_AUTH, required = false) String authorization) {
        return ApiResponse.ok(miniAuthService.logout(authorization));
    }

    @Operation(summary = "当前用户信息")
    @GetMapping("/user/me")
    public ApiResponse me(@RequestHeader(value = HEADER_AUTH, required = false) String authorization) {
        return ApiResponse.ok(miniAuthService.me(authorization));
    }

    @Operation(summary = "修改用户资料", description = "昵称、头像地址、性别、省/市（用户主动填写后才保存）")
    @PutMapping("/user/profile")
    public ApiResponse updateProfile(
            @RequestHeader(value = HEADER_AUTH, required = false) String authorization,
            @Valid @RequestBody MiniProfileUpdateBo bo) {
        return ApiResponse.ok(miniAuthService.updateProfile(authorization, bo));
    }

    @Operation(summary = "上传头像", description = "multipart/form-data，字段名 file；仅支持 png/jpg/jpeg/webp/gif，≤2MB")
    @PostMapping(value = "/user/avatar", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ApiResponse uploadAvatar(
            @RequestHeader(value = HEADER_AUTH, required = false) String authorization,
            @RequestParam("file") MultipartFile file) {
        return ApiResponse.ok(miniAuthService.uploadAvatar(authorization, file));
    }

    @Operation(summary = "读取用户头像（返回图片二进制流）")
    @GetMapping("/user/avatar/{filename}")
    public ResponseEntity<Resource> avatar(@PathVariable("filename") String filename) {
        Resource resource = avatarStore.load(filename);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(avatarStore.contentTypeOf(filename)))
                // 禁止浏览器按内容嗅探 MIME，配合上传侧魔数校验防止图片被当作脚本执行（CR-017）
                .header("X-Content-Type-Options", "nosniff")
                .cacheControl(CacheControl.maxAge(Duration.ofDays(7)).cachePublic())
                .body(resource);
    }

    @Operation(summary = "绑定手机号", description = "微信 button open-type=getPhoneNumber 回调 code 换取手机号并保存")
    @PostMapping("/user/phone")
    public ApiResponse bindPhone(
            @RequestHeader(value = HEADER_AUTH, required = false) String authorization,
            @Valid @RequestBody MiniPhoneBindBo bo) {
        return ApiResponse.ok(miniAuthService.bindPhone(authorization, bo));
    }
}
