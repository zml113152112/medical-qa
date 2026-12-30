package com.medical.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.medical.entity.QaMessage;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDateTime;
import java.util.List;

/** 问答消息；Token 统计取数见 mapper/QaMessageMapper.xml */
@Mapper
public interface QaMessageMapper extends BaseMapper<QaMessage> {

    List<QaMessage> selectUsageRows(@Param("startTime") LocalDateTime startTime);
}
