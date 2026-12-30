package com.medical.service;

import com.medical.common.PageResult;
import com.medical.bo.PasswordResetBo;
import com.medical.bo.RolePermissionBo;
import com.medical.bo.RoleBo;
import com.medical.bo.UserCreateBo;
import com.medical.bo.UserStatusBo;
import com.medical.bo.UserUpdateBo;
import com.medical.vo.SysPermissionVO;
import com.medical.vo.SysRoleVO;
import com.medical.vo.SysUserVO;
import java.util.List;

/**
 * 管理后台 RBAC：用户管理、角色管理、权限点查询与角色授权。
 *
 * <p>数据表：sys_user / sys_role / sys_permission / sys_role_permission（V5 迁移 + init 种子）。
 * 密码仅以 BCrypt 哈希写入 sys_user.password_hash，任何接口与日志均不返回/打印明文；
 * 停用、删除、重置密码、变更角色后立即吊销该用户的 Redis 共享令牌。</p>
 */
public interface RbacAdminService {

    PageResult<SysUserVO> pageUsers(int pageNum, int pageSize, String keyword, String roleCode, String status);

    SysUserVO createUser(UserCreateBo request);

    SysUserVO updateUser(Long id, UserUpdateBo request);

    void updateUserStatus(Long id, UserStatusBo request);

    void resetPassword(Long id, PasswordResetBo request);

    void deleteUser(Long id);

    List<SysRoleVO> listRoles();

    SysRoleVO createRole(RoleBo request);

    SysRoleVO updateRole(Long id, RoleBo request);

    void deleteRole(Long id);

    SysRoleVO assignPermissions(Long id, RolePermissionBo request);

    List<SysPermissionVO> listPermissions();

}
