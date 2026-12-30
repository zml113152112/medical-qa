package com.medical.bo;

import lombok.Data;

/** GET /api/v1/knowledge/rag/search 查询参数（混合检索调试）。 */
@Data
public class RagSearchBo {

    /** 检索问题 */
    private String question;
    /** 返回条数，默认 5，服务端限制 1~20 */
    private int topK = 5;
}
