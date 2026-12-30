package com.medical.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.medical.entity.QaMessage;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/** 问答消息；最近消息查询见 mapper/QaMessageMapper.xml */
@Mapper
public interface QaMessageMapper extends BaseMapper<QaMessage> {

    List<QaMessage> selectRecentMessages(@Param("sessionId") Long sessionId, @Param("limit") int limit);
}
