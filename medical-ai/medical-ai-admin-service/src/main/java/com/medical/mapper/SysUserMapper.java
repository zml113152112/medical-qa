package com.medical.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.medical.entity.SysUser;
import lombok.Getter;
import lombok.Setter;
import org.apache.ibatis.annotations.Mapper;

import java.util.List;

/** sys_user（V2 含 password_hash / last_login_time）；聚合查询见 mapper/SysUserMapper.xml */
@Mapper
public interface SysUserMapper extends BaseMapper<SysUser> {

    /** 各角色下的用户数（按 role_id 分组） */
    List<RoleUserCount> countUsersByRole();

    @Getter
    @Setter
    class RoleUserCount {
        private Long roleId;
        private Long userCount;
    }
}
