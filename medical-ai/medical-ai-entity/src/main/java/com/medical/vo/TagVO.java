package com.medical.vo;

import lombok.Data;

/** 标签列表元素 */
@Data
public class TagVO {

    private String id;
    private String tagName;
    private String tagCode;
    private String createTime;
    private String updateTime;
}
