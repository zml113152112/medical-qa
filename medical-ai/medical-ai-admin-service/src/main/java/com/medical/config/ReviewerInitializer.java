package com.medical.config;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.medical.entity.SysRole;
import com.medical.entity.SysUser;
import com.medical.mapper.SysRoleMapper;
import com.medical.mapper.SysUserMapper;
import com.medical.service.AuthService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;

import com.medical.common.enums.EnableStatusEnum;
import com.medical.common.enums.RoleCodeEnum;
import jakarta.annotation.Resource;
/**
 * 启动时确保 AI 审核专用账号存在（幂等，仅在账号不存在时创建）。
 *
 * <p>用途：供 AI 辅助审核流程登录管理后台/网关，角色为 {@code AI_REVIEWER}（AI 智能审核员），
 * 拥有知识库只读与提交审核结论权限，无发布/写操作权限。密码以 BCrypt 哈希存入 sys_user.password_hash，
 * 取自 {@code medical.knowledge.auth.default-reviewer-password}（环境变量 DEFAULT_REVIEWER_PASSWORD）。
 * 已存在时不覆盖密码，管理员可在「用户管理」中重置。</p>
 */
@Component
@Slf4j
public class ReviewerInitializer implements ApplicationRunner {

    @Resource
    public SysUserMapper userMapper;
    @Resource
    public SysRoleMapper roleMapper;
    @Resource
    public AuthService authService;
    @Resource
    public KnowledgeProperties properties;

    @Override
    public void run(ApplicationArguments args) {
        KnowledgeProperties.Auth auth = properties.getAuth();
        if (!auth.isInitReviewer()) {
            return;
        }
        if (auth.getDefaultReviewerPassword() == null || auth.getDefaultReviewerPassword().isBlank()) {
            throw new IllegalStateException("已开启 INIT_REVIEWER，但未提供 DEFAULT_REVIEWER_PASSWORD，拒绝创建空口令审核账号");
        }
        try {
            String username = auth.getDefaultReviewerUsername() == null || auth.getDefaultReviewerUsername().isBlank()
                    ? "ai_reviewer" : auth.getDefaultReviewerUsername().trim();
            SysUser existing = userMapper.selectOne(new LambdaQueryWrapper<SysUser>()
                    .eq(SysUser::getUsername, username).last("LIMIT 1"));
            if (existing != null) {
                return;
            }
            String roleCode = auth.getDefaultReviewerRole() == null || auth.getDefaultReviewerRole().isBlank()
                    ? RoleCodeEnum.AI_REVIEWER.name() : auth.getDefaultReviewerRole().trim().toUpperCase();
            SysRole role = roleMapper.selectOne(new LambdaQueryWrapper<SysRole>()
                    .eq(SysRole::getRoleCode, roleCode).last("LIMIT 1"));
            if (role == null) {
                role = new SysRole();
                role.setRoleCode(roleCode);
                role.setRoleName("AI 智能审核员");
                role.setDescription("使用 AI 辅助审核知识内容的专用角色：知识库只读 + 提交审核结论");
                role.setCreateTime(LocalDateTime.now());
                role.setUpdateTime(LocalDateTime.now());
                roleMapper.insert(role);
                log.info("已补充创建角色 {}", roleCode);
            }
            SysUser reviewer = new SysUser();
            reviewer.setUsername(username);
            reviewer.setNickname("AI 智能审核");
            reviewer.setRoleId(role.getId());
            reviewer.setStatus(EnableStatusEnum.ENABLED.name());
            reviewer.setPasswordHash(authService.passwordEncoder().encode(auth.getDefaultReviewerPassword()));
            reviewer.setCreateTime(LocalDateTime.now());
            reviewer.setUpdateTime(LocalDateTime.now());
            userMapper.insert(reviewer);
            log.info("已初始化 AI 审核账号 {}（角色 {}，密码取自 medical.knowledge.auth.default-reviewer-password）",
                    username, role.getRoleCode());
        } catch (Exception e) {
            log.warn("跳过 AI 审核账号初始化（当前环境无 sys_user/sys_role 表或不可用）: {}", e.getMessage());
        }
    }
}
