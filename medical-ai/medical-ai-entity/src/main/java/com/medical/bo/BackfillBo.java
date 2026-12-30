package com.medical.bo;

import lombok.Data;

/** POST /knowledge/vectorization/backfill 请求体。 */
@Data
public class BackfillBo {

    /** true 时忽略状态，对全部启用切片重新生成向量（切换 Embedding 模型后使用） */
    private boolean force = false;
    /** 本次最多处理条数，缺省取 medical.rag.vectorization.batch-size */
    private Integer limit;
}
