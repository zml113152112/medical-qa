package com.medical.config;

import com.medical.entity.SysUser;
import com.medical.mapper.SysUserMapper;
import com.medical.service.AuthService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;

import com.medical.common.enums.EnableStatusEnum;
import jakarta.annotation.Resource;
/**
 * 演示环境初始化管理员：仅当 sys_user 为空时创建 admin（BCrypt 加盐哈希）。
 * H2 测试 profile 无 sys_user 表，异常被捕获后跳过，不影响 Spring 上下文启动。
 */
@Component
@Slf4j
public class AdminInitializer implements ApplicationRunner {

    @Resource
    public SysUserMapper userMapper;
    @Resource
    public AuthService authService;
    @Resource
    public KnowledgeProperties properties;

    @Override
    public void run(ApplicationArguments args) {
        if (!properties.getAuth().isInitAdmin()) {
            return;
        }
        String password = properties.getAuth().getDefaultAdminPassword();
        if (password == null || password.isBlank()) {
            throw new IllegalStateException("已开启 INIT_ADMIN，但未提供 DEFAULT_ADMIN_PASSWORD，拒绝创建空口令管理员");
        }
        try {
            Long count = userMapper.selectCount(null);
            if (count != null && count > 0) {
                return;
            }
            SysUser admin = new SysUser();
            admin.setUsername("admin");
            admin.setNickname("系统管理员");
            admin.setRoleId(1L);
            admin.setStatus(EnableStatusEnum.ENABLED.name());
            admin.setPasswordHash(authService.passwordEncoder().encode(password));
            admin.setCreateTime(LocalDateTime.now());
            admin.setUpdateTime(LocalDateTime.now());
            userMapper.insert(admin);
            log.info("已初始化管理员 admin（密码取自 DEFAULT_ADMIN_PASSWORD 环境变量）");
        } catch (Exception e) {
            log.warn("跳过管理员初始化（当前环境无 sys_user 表或不可用）: {}", e.getMessage());
        }
    }
}
