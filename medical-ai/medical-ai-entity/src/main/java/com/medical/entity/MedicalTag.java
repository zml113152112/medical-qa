package com.medical.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;
import lombok.Data;

/**
 * 医疗知识标签。V2 补 update_time（需求 5.4 要求 2），由触发器自动维护。
 */
@TableName("medical_tag")
@Data
public class MedicalTag {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;
    private String tagName;
    private String tagCode;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
