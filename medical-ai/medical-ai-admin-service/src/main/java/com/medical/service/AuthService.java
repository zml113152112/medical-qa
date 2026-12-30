package com.medical.service;

import com.medical.bo.LoginBo;
import com.medical.security.LoginUser;
import com.medical.security.TokenResolver;
import com.medical.vo.CurrentUserVO;
import com.medical.vo.LoginVO;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import java.util.List;
import java.util.Map;

/**
 * 后台认证（接口设计第 1 节）：用户名密码 + 共享令牌。
 *
 * <p>第五阶段微服务改造：令牌写入 Redis（key 为 {@code medical:auth:token:<token>}，TTL 与
 * {@code medical.knowledge.auth.token-ttl-seconds} 一致），Spring Cloud Gateway 网关据此跨进程
 * 校验登录态与角色权限；同时保留内存 Map 作为 Redis 不可用（单元测试 / 无 Redis 的原生模式）时的兜底。
 * 密码用 BCrypt 加盐哈希存 sys_user.password_hash，禁止明文，不写入日志与审计 detail。</p>
 */
public interface AuthService extends TokenResolver {

    LoginVO login(LoginBo request);

    LoginUser resolve(String token);

    void logout(String token);

    CurrentUserVO currentUser(LoginUser user);

    List<String> permissionCodes(Long roleId, String roleCode);

    void revokeUserTokens(String username);

    BCryptPasswordEncoder passwordEncoder();

}
