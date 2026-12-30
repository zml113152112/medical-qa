package com.medical.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.medical.entity.MiniUser;
import org.apache.ibatis.annotations.Mapper;

/** 小程序用户 Mapper（mini-service 侧：登录、资料维护）。 */
@Mapper
public interface MiniUserMapper extends BaseMapper<MiniUser> {
}
