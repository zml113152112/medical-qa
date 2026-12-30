package com.medical.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.medical.entity.MedicalCategory;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface MedicalCategoryMapper extends BaseMapper<MedicalCategory> {
}
