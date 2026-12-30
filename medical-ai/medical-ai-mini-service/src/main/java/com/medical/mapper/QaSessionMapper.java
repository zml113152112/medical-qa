package com.medical.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.medical.entity.QaSession;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/** 问答会话；活跃会话列表见 mapper/QaSessionMapper.xml */
@Mapper
public interface QaSessionMapper extends BaseMapper<QaSession> {

    /** userId 为空时不按归属过滤（管理端/无归属场景）；非空时仅返回该用户的会话 */
    List<QaSession> selectActiveSessions(@Param("limit") int limit, @Param("userId") Long userId);
}
