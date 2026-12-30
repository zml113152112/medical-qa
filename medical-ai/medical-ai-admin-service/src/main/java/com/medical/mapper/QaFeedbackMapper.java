package com.medical.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.medical.entity.QaFeedback;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/** 用户反馈；最近反馈查询见 mapper/QaFeedbackMapper.xml */
@Mapper
public interface QaFeedbackMapper extends BaseMapper<QaFeedback> {

    List<QaFeedback> selectRecent(@Param("limit") int limit);
}
