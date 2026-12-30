package com.medical.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.medical.common.BusinessException;
import com.medical.common.PageResult;
import com.medical.common.ResultCode;
import com.medical.bo.PasswordResetBo;
import com.medical.bo.RolePermissionBo;
import com.medical.bo.RoleBo;
import com.medical.bo.UserCreateBo;
import com.medical.bo.UserStatusBo;
import com.medical.bo.UserUpdateBo;
import com.medical.entity.SysPermission;
import com.medical.entity.SysRole;
import com.medical.entity.SysRolePermission;
import com.medical.entity.SysUser;
import com.medical.mapper.SysPermissionMapper;
import com.medical.mapper.SysRoleMapper;
import com.medical.mapper.SysRolePermissionMapper;
import com.medical.mapper.SysUserMapper;
import com.medical.security.AuthContext;
import com.medical.security.LoginUser;
import com.medical.service.AuthService;
import com.medical.vo.SysPermissionVO;
import com.medical.vo.SysRoleVO;
import com.medical.vo.SysUserVO;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import com.medical.service.RbacAdminService;

import com.medical.common.enums.EnableStatusEnum;
import com.medical.common.enums.RoleCodeEnum;
import jakarta.annotation.Resource;
/**
 * 管理后台 RBAC：用户管理、角色管理、权限点查询与角色授权。
 *
 * <p>数据表：sys_user / sys_role / sys_permission / sys_role_permission（V5 迁移 + init 种子）。
 * 密码仅以 BCrypt 哈希写入 sys_user.password_hash，任何接口与日志均不返回/打印明文；
 * 停用、删除、重置密码、变更角色后立即吊销该用户的 Redis 共享令牌。</p>
 */
@Service
@Slf4j
public class RbacAdminServiceImpl implements RbacAdminService {

    /** 内置超级管理员账号：不可删除/停用 */
    private static final String BUILTIN_ADMIN_USERNAME = "admin";

    @Resource
    public SysUserMapper userMapper;
    @Resource
    public SysRoleMapper roleMapper;
    @Resource
    public SysPermissionMapper permissionMapper;
    @Resource
    public SysRolePermissionMapper rolePermissionMapper;
    @Resource
    public AuthService authService;

    // ==================== 用户管理 ====================

    public PageResult<SysUserVO> pageUsers(int pageNum, int pageSize, String keyword, String roleCode, String status) {
        int current = Math.max(1, pageNum);
        int size = Math.min(100, Math.max(1, pageSize));
        LambdaQueryWrapper<SysUser> wrapper = new LambdaQueryWrapper<>();
        if (keyword != null && !keyword.isBlank()) {
            String kw = keyword.trim();
            wrapper.and(w -> w.like(SysUser::getUsername, kw).or().like(SysUser::getNickname, kw));
        }
        if (roleCode != null && !roleCode.isBlank()) {
            SysRole role = findRoleByCode(roleCode.trim());
            if (role == null) {
                return PageResult.of(new ArrayList<>(), 0, current, size);
            }
            wrapper.eq(SysUser::getRoleId, role.getId());
        }
        if (status != null && !status.isBlank()) {
            wrapper.eq(SysUser::getStatus, status.trim().toUpperCase());
        }
        wrapper.orderByDesc(SysUser::getCreateTime).orderByDesc(SysUser::getId);
        Page<SysUser> page = userMapper.selectPage(new Page<>(current, size), wrapper);

        Map<Long, SysRole> roleMap = new HashMap<>();
        for (SysRole role : roleMapper.selectList(null)) {
            roleMap.put(role.getId(), role);
        }
        List<SysUserVO> records = page.getRecords().stream()
                .map(u -> toUserVO(u, roleMap.get(u.getRoleId())))
                .toList();
        return PageResult.of(records, page.getTotal(), page.getCurrent(), page.getSize());
    }

    @Transactional(rollbackFor = Exception.class)
    public SysUserVO createUser(UserCreateBo request) {
        String username = request.getUsername().trim();
        long exists = userMapper.selectCount(new LambdaQueryWrapper<SysUser>().eq(SysUser::getUsername, username));
        if (exists > 0) {
            throw new BusinessException(ResultCode.PARAM_INVALID, "用户名已存在");
        }
        SysRole role = requireRole(request.getRoleCode());
        String status = normalizeStatus(request.getStatus(), EnableStatusEnum.ENABLED.name());
        LocalDateTime now = LocalDateTime.now();
        SysUser user = new SysUser();
        user.setUsername(username);
        user.setNickname(request.getNickname() == null || request.getNickname().isBlank()
                ? username : request.getNickname().trim());
        user.setRoleId(role.getId());
        user.setStatus(status);
        user.setPasswordHash(authService.passwordEncoder().encode(request.getPassword()));
        user.setCreateTime(now);
        user.setUpdateTime(now);
        userMapper.insert(user);
        log.info("新建后台用户: username={}, role={}, status={}, operator={}",
                username, role.getRoleCode(), status, currentOperator());
        return toUserVO(user, role);
    }

    @Transactional(rollbackFor = Exception.class)
    public SysUserVO updateUser(Long id, UserUpdateBo request) {
        SysUser user = requireUser(id);
        SysRole role = requireRole(request.getRoleCode());
        String status = normalizeStatus(request.getStatus(), user.getStatus());
        boolean self = isCurrentUser(user.getUsername());
        if (self && !Objects.equals(user.getRoleId(), role.getId())) {
            throw new BusinessException(ResultCode.PARAM_INVALID, "不能修改当前登录账号自身的角色");
        }
        if (self && EnableStatusEnum.isDisabled(status)) {
            throw new BusinessException(ResultCode.PARAM_INVALID, "不能停用当前登录账号");
        }
        if (BUILTIN_ADMIN_USERNAME.equals(user.getUsername()) && EnableStatusEnum.isDisabled(status)) {
            throw new BusinessException(ResultCode.PARAM_INVALID, "内置管理员账号不可停用");
        }
        boolean roleChanged = !Objects.equals(user.getRoleId(), role.getId());
        String oldHash = user.getPasswordHash();
        user.setNickname(request.getNickname() == null || request.getNickname().isBlank()
                ? user.getNickname() : request.getNickname().trim());
        user.setRoleId(role.getId());
        user.setStatus(status);
        user.setUpdateTime(LocalDateTime.now());
        // updateById 默认忽略 null 字段，这里显式保持原密码哈希不变
        user.setPasswordHash(oldHash);
        userMapper.updateById(user);
        if (roleChanged || EnableStatusEnum.isDisabled(status)) {
            authService.revokeUserTokens(user.getUsername());
        }
        log.info("修改后台用户: username={}, role={}, status={}, operator={}",
                user.getUsername(), role.getRoleCode(), status, currentOperator());
        return toUserVO(user, role);
    }

    @Transactional(rollbackFor = Exception.class)
    public void updateUserStatus(Long id, UserStatusBo request) {
        SysUser user = requireUser(id);
        String status = normalizeStatus(request.getStatus(), null);
        if (EnableStatusEnum.isDisabled(status)) {
            if (isCurrentUser(user.getUsername())) {
                throw new BusinessException(ResultCode.PARAM_INVALID, "不能停用当前登录账号");
            }
            if (BUILTIN_ADMIN_USERNAME.equals(user.getUsername())) {
                throw new BusinessException(ResultCode.PARAM_INVALID, "内置管理员账号不可停用");
            }
        }
        user.setStatus(status);
        user.setUpdateTime(LocalDateTime.now());
        userMapper.updateById(user);
        if (EnableStatusEnum.isDisabled(status)) {
            authService.revokeUserTokens(user.getUsername());
        }
        log.info("变更用户状态: username={}, status={}, operator={}", user.getUsername(), status, currentOperator());
    }

    @Transactional(rollbackFor = Exception.class)
    public void resetPassword(Long id, PasswordResetBo request) {
        SysUser user = requireUser(id);
        user.setPasswordHash(authService.passwordEncoder().encode(request.getPassword()));
        user.setUpdateTime(LocalDateTime.now());
        userMapper.updateById(user);
        authService.revokeUserTokens(user.getUsername());
        log.info("重置用户密码: username={}, operator={}", user.getUsername(), currentOperator());
    }

    @Transactional(rollbackFor = Exception.class)
    public void deleteUser(Long id) {
        SysUser user = requireUser(id);
        if (isCurrentUser(user.getUsername())) {
            throw new BusinessException(ResultCode.PARAM_INVALID, "不能删除当前登录账号");
        }
        if (BUILTIN_ADMIN_USERNAME.equals(user.getUsername())) {
            throw new BusinessException(ResultCode.PARAM_INVALID, "内置管理员账号不可删除");
        }
        userMapper.deleteById(id);
        authService.revokeUserTokens(user.getUsername());
        log.info("删除后台用户: username={}, operator={}", user.getUsername(), currentOperator());
    }

    // ==================== 角色管理 ====================

    public List<SysRoleVO> listRoles() {
        List<SysRole> roles = roleMapper.selectList(new LambdaQueryWrapper<SysRole>().orderByAsc(SysRole::getId));
        List<SysPermission> permissions = listPermissionEntities();
        Map<Long, String> permCodeById = new LinkedHashMap<>();
        for (SysPermission p : permissions) {
            permCodeById.put(p.getId(), p.getPermCode());
        }
        Map<Long, List<Long>> rolePermIds = new HashMap<>();
        for (SysRolePermission rp : rolePermissionMapper.selectList(null)) {
            rolePermIds.computeIfAbsent(rp.getRoleId(), k -> new ArrayList<>()).add(rp.getPermissionId());
        }
        Map<Long, Long> userCounts = countUsersByRole();
        List<SysRoleVO> result = new ArrayList<>();
        for (SysRole role : roles) {
            result.add(toRoleVO(role, rolePermIds.getOrDefault(role.getId(), List.of()), permCodeById,
                    userCounts.getOrDefault(role.getId(), 0L)));
        }
        return result;
    }

    @Transactional(rollbackFor = Exception.class)
    public SysRoleVO createRole(RoleBo request) {
        String roleCode = request.getRoleCode().trim().toUpperCase();
        long exists = roleMapper.selectCount(new LambdaQueryWrapper<SysRole>().eq(SysRole::getRoleCode, roleCode));
        if (exists > 0) {
            throw new BusinessException(ResultCode.PARAM_INVALID, "角色编码已存在");
        }
        LocalDateTime now = LocalDateTime.now();
        SysRole role = new SysRole();
        role.setRoleCode(roleCode);
        role.setRoleName(request.getRoleName().trim());
        role.setDescription(request.getDescription() == null ? null : request.getDescription().trim());
        role.setCreateTime(now);
        role.setUpdateTime(now);
        roleMapper.insert(role);
        log.info("新建角色: roleCode={}, roleName={}, operator={}", roleCode, role.getRoleName(), currentOperator());
        return toRoleVO(role, List.of(), Map.of(), 0L);
    }

    @Transactional(rollbackFor = Exception.class)
    public SysRoleVO updateRole(Long id, RoleBo request) {
        SysRole role = requireRoleById(id);
        String roleCode = request.getRoleCode().trim().toUpperCase();
        boolean builtin = RoleCodeEnum.isBuiltin(role.getRoleCode());
        boolean codeChanged = !Objects.equals(role.getRoleCode(), roleCode);
        if (builtin && codeChanged) {
            throw new BusinessException(ResultCode.PARAM_INVALID, "内置角色不可修改角色编码");
        }
        if (codeChanged) {
            long exists = roleMapper.selectCount(new LambdaQueryWrapper<SysRole>()
                    .eq(SysRole::getRoleCode, roleCode).ne(SysRole::getId, id));
            if (exists > 0) {
                throw new BusinessException(ResultCode.PARAM_INVALID, "角色编码已存在");
            }
        }
        role.setRoleCode(roleCode);
        role.setRoleName(request.getRoleName().trim());
        role.setDescription(request.getDescription() == null ? null : request.getDescription().trim());
        role.setUpdateTime(LocalDateTime.now());
        roleMapper.updateById(role);
        if (codeChanged) {
            // 角色编码变更后，持有旧角色编码令牌的用户需重新登录
            for (SysUser u : userMapper.selectList(new LambdaQueryWrapper<SysUser>().eq(SysUser::getRoleId, id))) {
                authService.revokeUserTokens(u.getUsername());
            }
        }
        log.info("修改角色: roleCode={}, roleName={}, operator={}", roleCode, role.getRoleName(), currentOperator());
        return toRoleVO(role, permissionIdsOfRole(id), permissionCodeMap(), countUsersByRole().getOrDefault(id, 0L));
    }

    @Transactional(rollbackFor = Exception.class)
    public void deleteRole(Long id) {
        SysRole role = requireRoleById(id);
        if (RoleCodeEnum.isBuiltin(role.getRoleCode())) {
            throw new BusinessException(ResultCode.PARAM_INVALID, "内置角色不可删除");
        }
        Long users = userMapper.selectCount(new LambdaQueryWrapper<SysUser>().eq(SysUser::getRoleId, id));
        if (users != null && users > 0) {
            throw new BusinessException(ResultCode.PARAM_INVALID, "该角色下仍有用户，无法删除");
        }
        rolePermissionMapper.delete(new LambdaQueryWrapper<SysRolePermission>().eq(SysRolePermission::getRoleId, id));
        roleMapper.deleteById(id);
        log.info("删除角色: roleCode={}, operator={}", role.getRoleCode(), currentOperator());
    }

    @Transactional(rollbackFor = Exception.class)
    public SysRoleVO assignPermissions(Long id, RolePermissionBo request) {
        SysRole role = requireRoleById(id);
        if (RoleCodeEnum.isAdmin(role.getRoleCode())) {
            throw new BusinessException(ResultCode.PARAM_INVALID, "ADMIN 角色默认拥有全部权限，无需单独分配");
        }
        Set<Long> ids = new HashSet<>();
        if (request.getPermissionIds() != null) {
            for (Long pid : request.getPermissionIds()) {
                if (pid != null) {
                    ids.add(pid);
                }
            }
        }
        if (!ids.isEmpty()) {
            List<SysPermission> found = permissionMapper.selectBatchIds(ids);
            if (found.size() != ids.size()) {
                throw new BusinessException(ResultCode.PARAM_INVALID, "存在无效的权限 ID");
            }
        }
        rolePermissionMapper.delete(new LambdaQueryWrapper<SysRolePermission>().eq(SysRolePermission::getRoleId, id));
        LocalDateTime now = LocalDateTime.now();
        for (Long pid : ids) {
            SysRolePermission rp = new SysRolePermission();
            rp.setRoleId(id);
            rp.setPermissionId(pid);
            rp.setCreateTime(now);
            rolePermissionMapper.insert(rp);
        }
        role.setUpdateTime(now);
        roleMapper.updateById(role);
        log.info("分配角色权限: roleCode={}, permissionCount={}, operator={}",
                role.getRoleCode(), ids.size(), currentOperator());
        return toRoleVO(role, new ArrayList<>(ids), permissionCodeMap(),
                countUsersByRole().getOrDefault(id, 0L));
    }

    // ==================== 权限点 ====================

    public List<SysPermissionVO> listPermissions() {
        return listPermissionEntities().stream().map(this::toPermissionVO).toList();
    }

    private List<SysPermission> listPermissionEntities() {
        List<SysPermission> list = new ArrayList<>(permissionMapper.selectList(null));
        list.sort(Comparator
                .comparing(SysPermission::getSortOrder, Comparator.nullsLast(Integer::compareTo))
                .thenComparing(SysPermission::getId, Comparator.nullsLast(Long::compareTo)));
        return list;
    }

    // ==================== 内部工具 ====================

    private Map<Long, String> permissionCodeMap() {
        Map<Long, String> map = new LinkedHashMap<>();
        for (SysPermission p : listPermissionEntities()) {
            map.put(p.getId(), p.getPermCode());
        }
        return map;
    }

    private List<Long> permissionIdsOfRole(Long roleId) {
        return rolePermissionMapper.selectList(
                        new LambdaQueryWrapper<SysRolePermission>().eq(SysRolePermission::getRoleId, roleId))
                .stream().map(SysRolePermission::getPermissionId).distinct().toList();
    }

    private Map<Long, Long> countUsersByRole() {
        Map<Long, Long> counts = new HashMap<>();
        for (SysUserMapper.RoleUserCount row : userMapper.countUsersByRole()) {
            if (row.getRoleId() != null) {
                counts.put(row.getRoleId(), row.getUserCount() == null ? 0L : row.getUserCount());
            }
        }
        return counts;
    }

    private SysUser requireUser(Long id) {
        SysUser user = userMapper.selectById(id);
        if (user == null) {
            throw new BusinessException(ResultCode.NOT_FOUND, "用户不存在");
        }
        return user;
    }

    private SysRole requireRole(String roleCode) {
        SysRole role = findRoleByCode(roleCode == null ? null : roleCode.trim());
        if (role == null) {
            throw new BusinessException(ResultCode.PARAM_INVALID, "角色不存在");
        }
        return role;
    }

    private SysRole requireRoleById(Long id) {
        SysRole role = id == null ? null : roleMapper.selectById(id);
        if (role == null) {
            throw new BusinessException(ResultCode.NOT_FOUND, "角色不存在");
        }
        return role;
    }

    private SysRole findRoleByCode(String roleCode) {
        if (roleCode == null || roleCode.isBlank()) {
            return null;
        }
        return roleMapper.selectOne(new LambdaQueryWrapper<SysRole>()
                .eq(SysRole::getRoleCode, roleCode).last("LIMIT 1"));
    }

    private String normalizeStatus(String status, String defaultStatus) {
        if (status == null || status.isBlank()) {
            return defaultStatus;
        }
        String normalized = status.trim().toUpperCase();
        if (!EnableStatusEnum.isValid(normalized)) {
            throw new BusinessException(ResultCode.PARAM_INVALID, "状态仅支持 ENABLED / DISABLED");
        }
        return normalized;
    }

    private boolean isCurrentUser(String username) {
        LoginUser current = AuthContext.get();
        return current != null && username != null && username.equalsIgnoreCase(current.getUsername());
    }

    private String currentOperator() {
        LoginUser current = AuthContext.get();
        return current == null ? "system" : current.getUsername();
    }

    private SysUserVO toUserVO(SysUser user, SysRole role) {
        SysUserVO vo = new SysUserVO();
        vo.setId(String.valueOf(user.getId()));
        vo.setUsername(user.getUsername());
        vo.setNickname(user.getNickname());
        vo.setRoleId(user.getRoleId() == null ? null : String.valueOf(user.getRoleId()));
        if (role != null) {
            vo.setRoleCode(role.getRoleCode());
            vo.setRoleName(role.getRoleName());
        }
        vo.setStatus(user.getStatus());
        vo.setLastLoginTime(user.getLastLoginTime());
        vo.setCreateTime(user.getCreateTime());
        vo.setUpdateTime(user.getUpdateTime());
        return vo;
    }

    private SysRoleVO toRoleVO(SysRole role, List<Long> rawPermIds, Map<Long, String> permCodeById, long userCount) {
        SysRoleVO vo = new SysRoleVO();
        vo.setId(String.valueOf(role.getId()));
        vo.setRoleCode(role.getRoleCode());
        vo.setRoleName(role.getRoleName());
        vo.setDescription(role.getDescription());
        vo.setBuiltin(RoleCodeEnum.isBuiltin(role.getRoleCode()));
        vo.setUserCount(userCount);
        vo.setCreateTime(role.getCreateTime());
        vo.setUpdateTime(role.getUpdateTime());
        if (RoleCodeEnum.isAdmin(role.getRoleCode())) {
            // ADMIN 默认拥有全部权限点
            List<Long> allIds = new ArrayList<>(permCodeById.keySet());
            vo.setPermissionIds(allIds);
            vo.setPermissionCodes(new ArrayList<>(permCodeById.values()));
        } else {
            List<Long> ids = rawPermIds.stream().filter(permCodeById::containsKey).distinct().toList();
            vo.setPermissionIds(ids);
            vo.setPermissionCodes(ids.stream().map(permCodeById::get).toList());
        }
        return vo;
    }

    private SysPermissionVO toPermissionVO(SysPermission p) {
        SysPermissionVO vo = new SysPermissionVO();
        vo.setId(p.getId());
        vo.setPermCode(p.getPermCode());
        vo.setPermName(p.getPermName());
        vo.setModule(p.getModule());
        vo.setPermType(p.getPermType());
        vo.setResource(p.getResource());
        vo.setHttpMethod(p.getHttpMethod());
        vo.setDescription(p.getDescription());
        vo.setSortOrder(p.getSortOrder());
        return vo;
    }
}
