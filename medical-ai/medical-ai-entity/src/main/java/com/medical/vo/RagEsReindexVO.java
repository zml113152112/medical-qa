package com.medical.vo;

import lombok.Data;

/** POST /knowledge/rag/es/reindex：ES 全量重建结果。 */
@Data
public class RagEsReindexVO {

    /** 写入的合规切片数 */
    private int indexed;
    /** 耗时（毫秒） */
    private long durationMs;
    /** 完成时间 */
    private String finishTime;
}
