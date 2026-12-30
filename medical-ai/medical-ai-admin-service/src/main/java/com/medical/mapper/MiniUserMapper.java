package com.medical.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.medical.entity.MiniUser;
import org.apache.ibatis.annotations.Mapper;

/** 小程序用户 Mapper（admin-service 侧：管理端列表/启停/删除）。 */
@Mapper
public interface MiniUserMapper extends BaseMapper<MiniUser> {
}
