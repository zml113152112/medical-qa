package com.medical.vo;

import lombok.Data;

/** 热门标签（按文档标签关联次数降序） */
@Data
public class TagHotVO {

    private String tagId;
    private String tagName;
    private String tagCode;
    private long refCount;
}
