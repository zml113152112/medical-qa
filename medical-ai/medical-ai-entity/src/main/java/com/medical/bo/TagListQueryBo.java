package com.medical.bo;

import lombok.Data;

/** GET /api/v1/knowledge/tag 查询参数（标签分页；关键字按名称/编码前缀匹配）。 */
@Data
public class TagListQueryBo {

    /** 标签名称 / 编码关键字，可空（前缀匹配） */
    private String keyword;

    /** 页码，默认 1 */
    private Integer pageNum = 1;

    /** 每页条数，默认 20，服务端上限 200 */
    private Integer pageSize = 20;
}
