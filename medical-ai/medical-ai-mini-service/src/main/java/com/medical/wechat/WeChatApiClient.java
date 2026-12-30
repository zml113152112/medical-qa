package com.medical.wechat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.util.UriComponentsBuilder;

import java.util.Map;
import java.util.regex.Pattern;

import jakarta.annotation.Resource;
/**
 * 微信小程序服务端 HTTP 接口封装（仅服务端调用，AppSecret 不出本服务）。
 *
 * <ul>
 *   <li>{@code /sns/jscode2session}：wx.login 的 code 换取 openid / unionid / session_key；</li>
 *   <li>{@code /cgi-bin/token}：获取接口调用凭据 access_token（定时刷新任务调用）；</li>
 *   <li>{@code /wxa/business/getuserphonenumber}：用一次性 code + access_token 换取手机号。</li>
 * </ul>
 */
@Component
@Slf4j
public class WeChatApiClient {

    @Resource
    public WeChatProperties properties;
    @Resource
    public ObjectMapper objectMapper;

    private final RestClient restClient = buildRestClient();

    /**  exception 消息中可能带完整 URL，统一脱敏 query 中的凭据参数 */
    private static final Pattern SENSITIVE_QUERY = Pattern.compile(
            "([?&](?:secret|access_token|js_code)=)[^&\\s]+", Pattern.CASE_INSENSITIVE);

    private static RestClient buildRestClient() {
        org.springframework.http.client.SimpleClientHttpRequestFactory factory =
                new org.springframework.http.client.SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(5000);
        factory.setReadTimeout(10000);
        return RestClient.builder().requestFactory(factory).build();
    }

    /** jscode2session 返回结果（session_key 只在内存中流转，不落库、不写日志） */
    public record JsCodeSession(String openid, String unionid, String sessionKey) {
    }

    /** /cgi-bin/token 返回结果 */
    public record AccessToken(String accessToken, long expiresInSeconds) {
    }

    /** wx.login / jscode2session：用临时登录凭证换取 openid（可选 unionid） */
    public JsCodeSession jscode2session(String code) {
        requireConfigured();
        String uri = UriComponentsBuilder.fromUriString(properties.getApiBaseUrl())
                .path("/sns/jscode2session")
                .queryParam("appid", properties.getAppid())
                .queryParam("secret", properties.getSecret())
                .queryParam("js_code", code)
                .queryParam("grant_type", "authorization_code")
                .build().encode().toUriString();
        JsonNode node = getJson("sns/jscode2session", uri);
        int errcode = node.path("errcode").asInt(0);
        if (errcode != 0) {
            throw new WeChatApiException(errcode, node.path("errmsg").asText(""));
        }
        String openid = node.path("openid").asText("");
        if (openid.isBlank()) {
            throw new WeChatApiException(-1, "jscode2session 未返回 openid");
        }
        return new JsCodeSession(openid, node.path("unionid").asText(null),
                node.path("session_key").asText(null));
    }

    /** /cgi-bin/token：获取接口调用凭据（client_credential 模式） */
    public AccessToken fetchAccessToken() {
        requireConfigured();
        String uri = UriComponentsBuilder.fromUriString(properties.getApiBaseUrl())
                .path("/cgi-bin/token")
                .queryParam("grant_type", "client_credential")
                .queryParam("appid", properties.getAppid())
                .queryParam("secret", properties.getSecret())
                .build().encode().toUriString();
        JsonNode node = getJson("cgi-bin/token", uri);
        int errcode = node.path("errcode").asInt(0);
        if (errcode != 0) {
            throw new WeChatApiException(errcode, node.path("errmsg").asText(""));
        }
        String token = node.path("access_token").asText("");
        if (token.isBlank()) {
            throw new WeChatApiException(-1, "未返回 access_token");
        }
        long expiresIn = node.path("expires_in").asLong(7200L);
        return new AccessToken(token, expiresIn);
    }

    /** /wxa/business/getuserphonenumber：用按钮回调 code 换手机号 */
    public String getPhoneNumber(String accessToken, String code) {
        String uri = UriComponentsBuilder.fromUriString(properties.getApiBaseUrl())
                .path("/wxa/business/getuserphonenumber")
                .queryParam("access_token", accessToken)
                .build().encode().toUriString();
        JsonNode node = postJson("wxa/business/getuserphonenumber", uri, Map.of("code", code));
        int errcode = node.path("errcode").asInt(0);
        if (errcode != 0) {
            throw new WeChatApiException(errcode, node.path("errmsg").asText(""));
        }
        JsonNode phoneInfo = node.path("phone_info");
        String phone = phoneInfo.path("purePhoneNumber").asText("");
        if (phone.isBlank()) {
            phone = phoneInfo.path("phoneNumber").asText("");
        }
        if (phone.isBlank()) {
            throw new WeChatApiException(-1, "未返回手机号");
        }
        return phone;
    }

    private JsonNode getJson(String endpoint, String uri) {
        try {
            String body = restClient.get().uri(uri).accept(MediaType.APPLICATION_JSON).retrieve().body(String.class);
            return objectMapper.readTree(body == null ? "{}" : body);
        } catch (RestClientException e) {
            log.warn("调用微信接口 {} 失败: {}", endpoint, safeMessage(e));
            throw new WeChatApiException(-1, "网络或响应异常");
        } catch (Exception e) {
            log.warn("解析微信接口 {} 响应失败: {}", endpoint, safeMessage(e));
            throw new WeChatApiException(-1, "响应解析异常");
        }
    }

    private JsonNode postJson(String endpoint, String uri, Object payload) {
        try {
            String body = restClient.post().uri(uri)
                    .contentType(MediaType.APPLICATION_JSON)
                    .accept(MediaType.APPLICATION_JSON)
                    .body(payload)
                    .retrieve().body(String.class);
            return objectMapper.readTree(body == null ? "{}" : body);
        } catch (RestClientException e) {
            log.warn("调用微信接口 {} 失败: {}", endpoint, safeMessage(e));
            throw new WeChatApiException(-1, "网络或响应异常");
        } catch (Exception e) {
            log.warn("解析微信接口 {} 响应失败: {}", endpoint, safeMessage(e));
            throw new WeChatApiException(-1, "响应解析异常");
        }
    }

    /** 异常消息常包含完整请求 URL，必须脱敏 AppSecret / access_token / js_code */
    private String safeMessage(Exception e) {
        String message = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
        return SENSITIVE_QUERY.matcher(message).replaceAll("$1***");
    }

    private void requireConfigured() {
        if (!properties.isConfigured()) {
            throw new WeChatApiException(-1, "微信 AppID/AppSecret 未配置");
        }
    }
}
