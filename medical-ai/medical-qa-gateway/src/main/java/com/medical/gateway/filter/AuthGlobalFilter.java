package com.medical.gateway.filter;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.medical.gateway.config.AuthProperties;
import com.medical.gateway.support.AuthRules;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;

import jakarta.annotation.Resource;
/**
 * 网关统一鉴权过滤器（登录保护 + 角色权限校验）。
 *
 * <ol>
 *   <li>OPTIONS 预检、白名单（permit-paths）直接放行；</li>
 *   <li>其余请求必须携带 {@code Authorization: Bearer <token>}；</li>
 *   <li>从 Redis 读取后端登录时写入的 {@code medical:auth:token:<token>}；
 *       /api/v1/ai/** 额外兼容小程序 C 端令牌 {@code medical:mini:token:<token>}（映射为 USER 角色），
 *       不存在 / 已过期 → 401；</li>
 *   <li>按 Nacos 配置的角色规则（gateway.auth.rules）校验角色，未授权 → 403；</li>
 *   <li>鉴权通过后写入 X-Auth-User / X-Auth-Role 请求头（先移除客户端传入的同名头，防止伪造）。</li>
 * </ol>
 *
 * <p>响应体格式与后端 ApiResponse 保持一致：HTTP 200 + {@code {"httpCode":401,"code":401,"success":false,"message":"...","data":null,"timestamp":...}}，
 * 管理后台/小程序前端依据 body.code（或 httpCode）触发重新登录与错误提示。</p>
 */
@Component
@Slf4j
public class AuthGlobalFilter implements GlobalFilter, Ordered {

    private static final Duration REDIS_TIMEOUT = Duration.ofSeconds(3);
    /** Redis 查询失败（超时/连接异常/解析异常）时使用的哨兵值 */
    private static final String REDIS_ERROR = "__REDIS_ERROR__";
    private static final String HEADER_USER = "X-Auth-User";
    private static final String HEADER_ROLE = "X-Auth-Role";

    @Resource
    public AuthProperties properties;
    @Resource
    public ReactiveStringRedisTemplate redis;
    @Resource
    public ObjectMapper objectMapper;

    /** 规则缓存：Nacos 配置刷新会替换 properties 内的列表对象，引用变化时重新编译 PathPattern */
    private volatile AuthRules cachedRules;
    private volatile Object cachedPermitRef;
    private volatile Object cachedPermitRulesRef;
    private volatile Object cachedRulesRef;

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        if (!properties.isEnabled()) {
            return chain.filter(exchange);
        }
        ServerHttpRequest request = exchange.getRequest();
        String path = request.getPath().pathWithinApplication().value();
        String method = request.getMethod() == null ? "GET" : request.getMethod().name();

        if ("OPTIONS".equalsIgnoreCase(method)) {
            return chain.filter(exchange);
        }
        AuthRules rules = rules();
        if (rules.isPermitted(path, method)) {
            return chain.filter(exchange);
        }

        String authorization = request.getHeaders().getFirst(HttpHeaders.AUTHORIZATION);
        if (authorization == null || !authorization.startsWith("Bearer ") || authorization.substring(7).isBlank()) {
            return reject(exchange, 401, "未登录或登录已过期");
        }
        String token = authorization.substring(7).trim();
        // C 端 AI 接口同时接受后台共享令牌与小程序 C 端令牌；其他路径仅接受后台令牌
        boolean miniTokenAllowed = path.startsWith("/api/v1/ai/");

        Mono<String> lookup = lookupToken(properties.getTokenKeyPrefix() + token)
                .flatMap(json -> !json.isEmpty() || !miniTokenAllowed
                        ? Mono.just(json)
                        : lookupToken(properties.getMiniTokenKeyPrefix() + token));

        return lookup.flatMap(json -> {
            if (REDIS_ERROR.equals(json)) {
                return reject(exchange, 500, "认证服务暂不可用，请稍后重试");
            }
            if (json.isEmpty()) {
                return reject(exchange, 401, "未登录或登录已过期");
            }
            TokenUser user = parseToken(json);
            if (user == null || user.expired()) {
                return reject(exchange, 401, "未登录或登录已过期");
            }
            if (!rules.allowed(path, method, user.roleCode())) {
                return reject(exchange, 403, "无权限访问");
            }
            ServerHttpRequest mutated = request.mutate()
                    .headers(headers -> {
                        headers.remove(HEADER_USER);
                        headers.remove(HEADER_ROLE);
                        headers.set(HEADER_USER, user.username() == null ? "" : user.username());
                        headers.set(HEADER_ROLE, user.roleCode() == null ? "" : user.roleCode());
                    })
                    .build();
            return chain.filter(exchange.mutate().request(mutated).build());
        });
    }

    @Override
    public int getOrder() {
        // 早于路由转发与负载均衡过滤器执行
        return -100;
    }

    private AuthRules rules() {
        Object permitRef = properties.getPermitPaths();
        Object permitRulesRef = properties.getPermitRules();
        Object rulesRef = properties.getRules();
        AuthRules current = cachedRules;
        // Nacos 可能只刷新 permit-rules 一项，必须一并跟踪其引用，否则缓存不重建（CR-020）
        if (current == null || cachedPermitRef != permitRef
                || cachedPermitRulesRef != permitRulesRef || cachedRulesRef != rulesRef) {
            current = AuthRules.of(properties);
            cachedPermitRef = permitRef;
            cachedPermitRulesRef = permitRulesRef;
            cachedRulesRef = rulesRef;
            cachedRules = current;
        }
        return current;
    }

    private Mono<String> lookupToken(String key) {
        return Mono.defer(() -> redis.opsForValue().get(key))
                .timeout(REDIS_TIMEOUT)
                .onErrorResume(e -> {
                    log.warn("网关读取登录令牌失败: {}", e.getMessage());
                    return Mono.just(REDIS_ERROR);
                })
                .defaultIfEmpty("");
    }

    private TokenUser parseToken(String json) {
        try {
            JsonNode node = objectMapper.readTree(json);
            if (node.has("userId")) {
                long userId = node.path("userId").asLong(0L);
                if (userId <= 0L) {
                    return null;
                }
                return new TokenUser("mini:" + userId, "USER",
                        node.path("expireAtMillis").asLong(0L));
            }
            return new TokenUser(
                    node.path("username").asText(null),
                    node.path("roleCode").asText(null),
                    node.path("expireAt").asLong(0L));
        } catch (Exception e) {
            log.warn("网关解析登录令牌失败: {}", e.getMessage());
            return null;
        }
    }

    private Mono<Void> reject(ServerWebExchange exchange, int code, String message) {
        ServerHttpResponse response = exchange.getResponse();
        if (response.isCommitted()) {
            return Mono.empty();
        }
        response.setStatusCode(HttpStatus.OK);
        response.getHeaders().setContentType(MediaType.APPLICATION_JSON);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("httpCode", code);
        body.put("code", code);
        body.put("success", false);
        body.put("message", message);
        body.put("data", null);
        body.put("timestamp", System.currentTimeMillis());
        byte[] bytes;
        try {
            bytes = objectMapper.writeValueAsBytes(body);
        } catch (Exception e) {
            bytes = ("{\"httpCode\":" + code + ",\"code\":" + code
                    + ",\"success\":false,\"message\":\"" + message
                    + "\",\"data\":null,\"timestamp\":" + System.currentTimeMillis() + "}")
                    .getBytes(StandardCharsets.UTF_8);
        }
        return response.writeWith(Mono.just(response.bufferFactory().wrap(bytes)));
    }

    /** 网关侧解析出的登录用户（与后端 LoginUser 的共享令牌 JSON 字段对应） */
    private record TokenUser(String username, String roleCode, long expireAt) {
        boolean expired() {
            return expireAt <= System.currentTimeMillis();
        }
    }
}
