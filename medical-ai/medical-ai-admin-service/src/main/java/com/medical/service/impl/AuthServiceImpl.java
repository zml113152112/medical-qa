package com.medical.service.impl;

import org.springframework.transaction.annotation.Transactional;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.medical.common.BusinessException;
import com.medical.common.ResultCode;
import com.medical.config.KnowledgeProperties;
import com.medical.bo.LoginBo;
import com.medical.entity.SysPermission;
import com.medical.entity.SysRole;
import com.medical.entity.SysRolePermission;
import com.medical.entity.SysUser;
import com.medical.mapper.SysPermissionMapper;
import com.medical.mapper.SysRoleMapper;
import com.medical.mapper.SysRolePermissionMapper;
import com.medical.mapper.SysUserMapper;
import com.medical.security.LoginUser;
import com.medical.security.TokenResolver;
import com.medical.vo.CurrentUserVO;
import com.medical.vo.LoginVO;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import com.medical.service.AuthService;

import com.medical.common.enums.EnableStatusEnum;
import com.medical.common.enums.RoleCodeEnum;
import jakarta.annotation.Resource;
/**
 * 后台认证（接口设计第 1 节）：用户名密码 + 共享令牌。
 *
 * <p>第五阶段微服务改造：令牌写入 Redis（key 为 {@code medical:auth:token:<token>}，TTL 与
 * {@code medical.knowledge.auth.token-ttl-seconds} 一致），Spring Cloud Gateway 网关据此跨进程
 * 校验登录态与角色权限；同时保留内存 Map 作为 Redis 不可用（单元测试 / 无 Redis 的原生模式）时的兜底。
 * 密码用 BCrypt 加盐哈希存 sys_user.password_hash，禁止明文，不写入日志与审计 detail。</p>
 */
@Service
@Slf4j
public class AuthServiceImpl implements AuthService, TokenResolver {

    /** 令牌在 Redis 中的 key 前缀，必须与网关 Nacos 配置 gateway.auth.token-key-prefix 一致 */
    public static final String TOKEN_KEY_PREFIX = "medical:auth:token:";

    /** username → token 集合索引：吊销用户令牌时按集合精确删除，避免 KEYS 全库扫描阻塞 Redis（CR-008） */
    public static final String USER_TOKENS_KEY_PREFIX = "medical:auth:user-tokens:";

    /** Redis 失败后的熔断窗口：期间直接走内存兜底，避免每个请求都等待连接超时 */
    private static final long REDIS_BACKOFF_MILLIS = 10_000L;

    private final Map<String, LoginUser> tokens = new ConcurrentHashMap<>();
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();
    @Resource
    public SysUserMapper userMapper;
    @Resource
    public SysRoleMapper roleMapper;
    @Resource
    public SysPermissionMapper permissionMapper;
    @Resource
    public SysRolePermissionMapper rolePermissionMapper;
    @Resource
    public KnowledgeProperties properties;
    @Resource
    public ObjectProvider<StringRedisTemplate> redisProvider;
    @Resource
    public ObjectMapper objectMapper;

    private volatile long redisRetryAfter = 0L;

    @Transactional(rollbackFor = Exception.class)
    public LoginVO login(LoginBo request) {
        SysUser user = userMapper.selectOne(new LambdaQueryWrapper<SysUser>()
                .eq(SysUser::getUsername, request.getUsername()).last("LIMIT 1"));
        if (user == null || !EnableStatusEnum.isEnabled(user.getStatus())
                || user.getPasswordHash() == null
                || !encoder.matches(request.getPassword(), user.getPasswordHash())) {
            throw new BusinessException(ResultCode.UNAUTHORIZED, "用户名或密码错误");
        }
        SysRole role = user.getRoleId() == null ? null : roleMapper.selectById(user.getRoleId());
        String roleCode = role == null ? RoleCodeEnum.USER.name() : role.getRoleCode();
        String roleName = role == null ? "小程序用户" : role.getRoleName();

        LoginUser loginUser = new LoginUser();
        loginUser.setId(user.getId());
        loginUser.setRoleId(user.getRoleId());
        loginUser.setUsername(user.getUsername());
        loginUser.setNickname(user.getNickname());
        loginUser.setRoleCode(roleCode);
        loginUser.setRoleName(roleName);
        long ttl = properties.getAuth().getTokenTtlSeconds();
        loginUser.setToken(UUID.randomUUID().toString().replace("-", ""));
        loginUser.setExpireAt(LocalDateTime.now().plusSeconds(ttl));

        user.setLastLoginTime(LocalDateTime.now());
        userMapper.updateById(user);
        // CR-023：只在事务提交后发布令牌，避免事务回滚后残留可登录的共享/内存令牌
        publishTokenAfterCommit(loginUser, ttl);

        LoginVO vo = new LoginVO();
        vo.setToken(loginUser.getToken());
        vo.setTokenType("Bearer");
        vo.setExpiresIn(ttl);
        LoginVO.UserInfo info = new LoginVO.UserInfo();
        info.setId(String.valueOf(user.getId()));
        info.setUsername(user.getUsername());
        info.setNickname(user.getNickname());
        info.setRoleCode(roleCode);
        info.setRoleName(roleName);
        info.setPermissions(permissionCodes(user.getRoleId(), roleCode));
        vo.setUser(info);
        return vo;
    }

    /**
     * 由拦截器与网关调用：解析 token，过期或无效返回 null。
     * Redis 可用时以 Redis 为准（登出 / 过期立即生效，且与网关看到同一份登录态）；Redis 不可用时回退内存。
     */
    public LoginUser resolve(String token) {
        if (token == null || token.isBlank()) {
            return null;
        }
        StringRedisTemplate redis = usableRedis();
        if (redis != null) {
            try {
                String json = redis.opsForValue().get(TOKEN_KEY_PREFIX + token);
                if (json == null) {
                    // Redis 可用但令牌不存在：已登出或已过期，清除本地副本，不再回退内存
                    tokens.remove(token);
                    return null;
                }
                LoginUser shared = parseSharedToken(json);
                if (shared == null || shared.getExpireAt().isBefore(LocalDateTime.now())) {
                    redis.delete(TOKEN_KEY_PREFIX + token);
                    removeFromIndex(redis, shared == null ? tokens.get(token) : shared, token);
                    tokens.remove(token);
                    return null;
                }
                tokens.put(token, shared);
                return shared;
            } catch (Exception e) {
                markRedisFailure(e);
            }
        }
        LoginUser local = tokens.get(token);
        if (local == null || local.getExpireAt().isBefore(LocalDateTime.now())) {
            tokens.remove(token);
            return null;
        }
        return local;
    }

    public void logout(String token) {
        if (token == null || token.isBlank()) {
            return;
        }
        LoginUser removed = tokens.remove(token);
        StringRedisTemplate redis = redisProvider.getIfAvailable();
        if (redis != null) {
            try {
                redis.delete(TOKEN_KEY_PREFIX + token);
                removeFromIndex(redis, removed, token);
            } catch (Exception e) {
                markRedisFailure(e);
            }
        }
    }

    public CurrentUserVO currentUser(LoginUser user) {
        CurrentUserVO vo = new CurrentUserVO();
        vo.setId(String.valueOf(user.getId()));
        vo.setUsername(user.getUsername());
        vo.setNickname(user.getNickname());
        vo.setRoleCode(user.getRoleCode());
        vo.setRoleName(user.getRoleName());
        vo.setPermissions(permissionCodes(user.getRoleId(), user.getRoleCode()));
        return vo;
    }

    /**
     * 查询角色拥有的权限编码列表（RBAC）。
     * ADMIN 默认拥有全部权限点；其余角色按 sys_role_permission 关联查询。
     * 权限表尚未初始化（如 H2 单元测试）时降级为角色编码，保证登录与鉴权不中断。
     */
    public List<String> permissionCodes(Long roleId, String roleCode) {
        try {
            if (RoleCodeEnum.isAdmin(roleCode)) {
                List<SysPermission> all = permissionMapper.selectList(null);
                List<SysPermission> sorted = new ArrayList<>(all);
                sorted.sort(Comparator
                        .comparing(SysPermission::getSortOrder, Comparator.nullsLast(Integer::compareTo))
                        .thenComparing(SysPermission::getPermCode, Comparator.nullsLast(String::compareTo)));
                return sorted.stream().map(SysPermission::getPermCode).distinct().toList();
            }
            if (roleId == null) {
                return List.of();
            }
            List<SysRolePermission> bindings = rolePermissionMapper.selectList(
                    new LambdaQueryWrapper<SysRolePermission>().eq(SysRolePermission::getRoleId, roleId));
            if (bindings == null || bindings.isEmpty()) {
                return List.of();
            }
            List<Long> permissionIds = bindings.stream()
                    .map(SysRolePermission::getPermissionId).filter(java.util.Objects::nonNull).distinct().toList();
            if (permissionIds.isEmpty()) {
                return List.of();
            }
            List<SysPermission> perms = permissionMapper.selectBatchIds(permissionIds);
            List<SysPermission> sorted = new ArrayList<>(perms);
            sorted.sort(Comparator
                    .comparing(SysPermission::getSortOrder, Comparator.nullsLast(Integer::compareTo))
                    .thenComparing(SysPermission::getPermCode, Comparator.nullsLast(String::compareTo)));
            return sorted.stream().map(SysPermission::getPermCode).distinct().toList();
        } catch (Exception e) {
            log.warn("查询角色权限失败，降级为角色编码: {}", e.getMessage());
            return roleCode == null ? List.of() : List.of(roleCode);
        }
    }

    /**
     * 使某用户的登录令牌立即失效（停用、删除、重置密码、变更角色时调用）。
     * 同时清理 Redis 共享令牌与本地内存兜底令牌，网关侧随即返回 401。
     */
    public void revokeUserTokens(String username) {
        if (username == null || username.isBlank()) {
            return;
        }
        tokens.entrySet().removeIf(e -> username.equalsIgnoreCase(e.getValue().getUsername()));
        StringRedisTemplate redis = usableRedis();
        if (redis == null) {
            return;
        }
        try {
            String indexKey = USER_TOKENS_KEY_PREFIX + username;
            Set<String> issued = redis.opsForSet().members(indexKey);
            if (issued != null && !issued.isEmpty()) {
                for (String token : issued) {
                    redis.delete(TOKEN_KEY_PREFIX + token);
                }
            }
            redis.delete(indexKey);
        } catch (Exception e) {
            markRedisFailure(e);
        }
    }

    public BCryptPasswordEncoder passwordEncoder() {
        return encoder;
    }

    // ---------------- Redis 共享令牌 ----------------

    private void writeSharedToken(LoginUser user, long ttlSeconds) {
        StringRedisTemplate redis = usableRedis();
        if (redis == null) {
            return;
        }
        try {
            ObjectNode node = objectMapper.createObjectNode();
            node.put("id", String.valueOf(user.getId()));
            if (user.getRoleId() != null) {
                node.put("roleId", user.getRoleId());
            }
            node.put("username", user.getUsername());
            node.put("nickname", user.getNickname());
            node.put("roleCode", user.getRoleCode());
            node.put("roleName", user.getRoleName());
            node.put("token", user.getToken());
            node.put("expireAt", user.getExpireAt().atZone(ZoneId.systemDefault()).toInstant().toEpochMilli());
            redis.opsForValue().set(TOKEN_KEY_PREFIX + user.getToken(), node.toString(), Duration.ofSeconds(ttlSeconds));
            String username = user.getUsername();
            if (username != null && !username.isBlank()) {
                String indexKey = USER_TOKENS_KEY_PREFIX + username;
                redis.opsForSet().add(indexKey, user.getToken());
                // 索引比令牌晚 60 秒过期，保证令牌 TTL 到期后仍能完成一次清理
                redis.expire(indexKey, Duration.ofSeconds(ttlSeconds + 60));
            }
        } catch (Exception e) {
            markRedisFailure(e);
        }
    }

    /** 事务提交成功后才对外发布令牌（CR-023）。 */
    private void publishTokenAfterCommit(LoginUser user, long ttlSeconds) {
        Runnable publish = () -> {
            tokens.put(user.getToken(), user);
            writeSharedToken(user, ttlSeconds);
        };
        if (TransactionSynchronizationManager.isSynchronizationActive()
                && TransactionSynchronizationManager.isActualTransactionActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    publish.run();
                }
            });
        } else {
            publish.run();
        }
    }

    private void removeFromIndex(StringRedisTemplate redis, LoginUser user, String token) {
        String username = user == null ? null : user.getUsername();
        if (username != null && !username.isBlank()) {
            redis.opsForSet().remove(USER_TOKENS_KEY_PREFIX + username, token);
        }
    }

    private LoginUser parseSharedToken(String json) {
        try {
            JsonNode node = objectMapper.readTree(json);
            LoginUser u = new LoginUser();
            String id = node.path("id").asText(null);
            if (id != null && !id.isBlank()) {
                u.setId(Long.parseLong(id));
            }
            long roleId = node.path("roleId").asLong(0L);
            if (roleId > 0L) {
                u.setRoleId(roleId);
            }
            u.setUsername(node.path("username").asText(null));
            u.setNickname(node.path("nickname").asText(null));
            u.setRoleCode(node.path("roleCode").asText(RoleCodeEnum.USER.name()));
            u.setRoleName(node.path("roleName").asText(null));
            u.setToken(node.path("token").asText(null));
            long expireMillis = node.path("expireAt").asLong(0L);
            u.setExpireAt(LocalDateTime.ofInstant(Instant.ofEpochMilli(expireMillis), ZoneId.systemDefault()));
            return u;
        } catch (Exception e) {
            log.warn("解析 Redis 共享令牌失败: {}", e.getMessage());
            return null;
        }
    }

    private StringRedisTemplate usableRedis() {
        if (System.currentTimeMillis() < redisRetryAfter) {
            return null;
        }
        return redisProvider.getIfAvailable();
    }

    private void markRedisFailure(Exception e) {
        redisRetryAfter = System.currentTimeMillis() + REDIS_BACKOFF_MILLIS;
        log.warn("Redis 共享令牌暂不可用，{} 秒内回退内存令牌: {}", REDIS_BACKOFF_MILLIS / 1000, e.getMessage());
    }
}
