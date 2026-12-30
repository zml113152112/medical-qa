package com.medical.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;
import lombok.Data;

/**
 * 医疗知识分类实体。
 */
@TableName("medical_category")
@Data
public class MedicalCategory {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;
    private Long parentId;
    private String categoryCode;
    private String categoryName;
    private String categoryType;
    private Integer sortOrder;
    private String status;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
